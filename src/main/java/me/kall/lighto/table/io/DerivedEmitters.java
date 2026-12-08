package me.kall.lighto.table.io;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import me.kall.lighto.table.TextureColors;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.registries.ForgeRegistries;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.util.*;

/**
 * Builds a color table from the textures of the mods that are installed.
 *
 * <p>This is the in-game counterpart of {@code scripts/gen_mod_light_colors.py}: for every block
 * that emits light and has no color yet, the blockstate is followed to its model, the model's
 * textures are resolved (variables included) and the texture that best represents the glow is
 * averaged by {@link TextureColors}. Blocks whose texture is missing or colourless are left out and
 * keep the neutral white light.
 *
 * <p>Runs on the reload thread, so it only touches the resource manager and the registry.
 */
public final class DerivedEmitters {
    private static final Logger LOGGER = LoggerFactory.getLogger("LightoColors");
    private static final float SATURATION_SCALE = 0.8F;
    private static final int MAX_MODEL_DEPTH = 32;
    private static final int MAX_VARIABLE_DEPTH = 32;
    private static final String[] PREFERRED_KEYS = {"particle", "all", "texture", "side"};

    private final ResourceManager manager;
    private final Map<ResourceLocation, TextureColors.Stats> stats = new Object2ObjectOpenHashMap<>();
    private final Map<ResourceLocation, Optional<ResourceLocation>> textures = new Object2ObjectOpenHashMap<>();

    private DerivedEmitters(ResourceManager manager) {
        this.manager = manager;
    }

    /**
     * @param manager the resource manager, available on the reload thread
     * @param known   blocks that already have a color from a table
     * @return the derived emitters keyed by block
     */
    @SuppressWarnings("deprecation")
    public static @NotNull Object2IntMap<Block> derive(@NotNull ResourceManager manager, @NotNull ObjectSet<Block> known) {
        DerivedEmitters deriver = new DerivedEmitters(manager);
        Object2IntOpenHashMap<Block> emitters = new Object2IntOpenHashMap<>();
        emitters.defaultReturnValue(-1);

        long started = System.nanoTime();
        int scanned = 0;
        for (Block block : ForgeRegistries.BLOCKS.getValues()) {
            if (block.defaultBlockState().getLightEmission() <= 0) continue;
            if (known.contains(block)) continue;

            scanned++;
            Integer rgb = deriver.color(block);
            if (rgb != null) emitters.put(block, rgb.intValue());
        }

        LOGGER.info("Derived colors for {} of {} emitters in {} ms", emitters.size(), scanned, (System.nanoTime() - started) / 1_000_000L);
        return emitters;
    }

    private @Nullable Integer color(@NotNull Block block) {
        ResourceLocation id = ForgeRegistries.BLOCKS.getKey(block);
        if (id == null) return null;

        ResourceLocation texture = this.texture(id);
        if (texture == null) return null;

        TextureColors.Stats stats = this.stats(texture);
        if (stats == null || !stats.usable() || stats.saturation() < TextureColors.MIN_SATURATION) return null;
        return stats.softened(SATURATION_SCALE);
    }

    private @Nullable ResourceLocation texture(@NotNull ResourceLocation blockId) {
        return this.textures.computeIfAbsent(blockId, this::resolveTexture).orElse(null);
    }

    private @NotNull Optional<ResourceLocation> resolveTexture(@NotNull ResourceLocation blockId) {
        ResourceLocation model = this.modelId(blockId);
        if (model != null) {
            Map<String, String> textures = this.modelTextures(model);
            for (String key : PREFERRED_KEYS) {
                ResourceLocation candidate = textureLocation(textures.get(key));
                if (candidate != null && this.visible(candidate)) return Optional.of(candidate);
            }

            // No declared particle texture: the brightest one is the closest guess for the glow.
            ResourceLocation brightest = null;
            double best = -1.0D;
            for (String value : new LinkedHashSet<>(textures.values())) {
                ResourceLocation candidate = textureLocation(value);
                if (candidate == null) continue;

                TextureColors.Stats stats = this.stats(candidate);
                if (stats == null || !stats.visible()) continue;
                if (stats.brightness() > best) {
                    best = stats.brightness();
                    brightest = candidate;
                }
            }
            if (brightest != null) return Optional.of(brightest);
        }

        ResourceLocation named = textureLocation(blockId.getNamespace() + ":block/" + blockId.getPath());
        if (named != null && this.visible(named)) return Optional.of(named);
        return Optional.empty();
    }

    private @Nullable ResourceLocation modelId(@NotNull ResourceLocation blockId) {
        JsonObject state = this.json(blockId.getNamespace(), "blockstates/" + blockId.getPath() + ".json");
        if (state == null) return null;

        JsonObject variants = object(state.get("variants"));
        if (variants != null && variants.size() > 0) {
            JsonElement entry = variants.get("");
            if (entry == null) entry = variants.entrySet().iterator().next().getValue();
            if (entry.isJsonArray() && !entry.getAsJsonArray().isEmpty()) entry = entry.getAsJsonArray().get(0);
            if (entry.isJsonObject()) {
                JsonElement model = entry.getAsJsonObject().get("model");
                if (model != null && model.isJsonPrimitive()) return parseId(model.getAsString(), "minecraft");
            }
        }

        JsonArray parts = array(state.get("multipart"));
        if (parts != null) {
            for (JsonElement part : parts) {
                if (!part.isJsonObject()) continue;

                JsonElement apply = part.getAsJsonObject().get("apply");
                if (apply != null && apply.isJsonArray() && !apply.getAsJsonArray().isEmpty()) apply = apply.getAsJsonArray().get(0);
                if (apply == null || !apply.isJsonObject()) continue;

                JsonElement model = apply.getAsJsonObject().get("model");
                if (model != null && model.isJsonPrimitive()) return parseId(model.getAsString(), "minecraft");
            }
        }
        return null;
    }

    /**
     * @return every texture the model chain declares, child entries resolved first
     */
    private @NotNull Map<String, String> modelTextures(@NotNull ResourceLocation modelId) {
        List<Map<String, String>> layers = new ArrayList<>();
        ResourceLocation current = modelId;

        for (int depth = 0; current != null && depth < MAX_MODEL_DEPTH; depth++) {
            JsonObject data = this.json(current.getNamespace(), "models/" + current.getPath() + ".json");
            if (data == null) break;

            JsonObject textures = object(data.get("textures"));
            if (textures != null) {
                Map<String, String> layer = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> entry : textures.entrySet()) {
                    if (entry.getValue().isJsonPrimitive()) layer.put(entry.getKey(), entry.getValue().getAsString());
                }
                layers.add(layer);
            }

            JsonElement parent = data.get("parent");
            current = parent != null && parent.isJsonPrimitive() ? parseId(parent.getAsString(), "minecraft") : null;
        }

        Map<String, String> resolved = new LinkedHashMap<>();
        for (Map<String, String> layer : layers) {
            for (Map.Entry<String, String> entry : layer.entrySet()) {
                if (resolved.containsKey(entry.getKey())) continue;
                resolved.put(entry.getKey(), resolveVariable(entry.getValue(), layers));
            }
        }
        return resolved;
    }

    private static @Nullable String resolveVariable(@Nullable String value, @NotNull List<Map<String, String>> layers) {
        int depth = 0;
        while (value != null && value.startsWith("#")) {
            if (depth++ > MAX_VARIABLE_DEPTH) return null;

            String found = null;
            for (Map<String, String> layer : layers) {
                found = layer.get(value.substring(1));
                if (found != null) break;
            }
            value = found;
        }
        return value;
    }

    private static @Nullable ResourceLocation textureLocation(@Nullable String reference) {
        if (reference == null || reference.startsWith("#")) return null;

        ResourceLocation id = parseId(reference, "minecraft");
        if (id == null || !id.getPath().startsWith("block/")) return null;
        return ResourceLocation.fromNamespaceAndPath(id.getNamespace(), "textures/" + id.getPath() + ".png");
    }

    private static @Nullable ResourceLocation parseId(@Nullable String id, @NotNull String defaultNamespace) {
        if (id == null || id.isEmpty()) return null;

        int split = id.indexOf(':');
        String namespace = split < 0 ? defaultNamespace : id.substring(0, split);
        String path = split < 0 ? id : id.substring(split + 1);
        if (path.isEmpty()) return null;

        try {
            return ResourceLocation.fromNamespaceAndPath(namespace, path);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private boolean visible(@NotNull ResourceLocation texture) {
        TextureColors.Stats stats = this.stats(texture);
        return stats != null && stats.visible();
    }

    private @Nullable TextureColors.Stats stats(@NotNull ResourceLocation texture) {
        if (this.stats.containsKey(texture)) return this.stats.get(texture);

        TextureColors.Stats result = null;
        Optional<Resource> resource = this.manager.getResource(texture);
        if (resource.isPresent()) {
            try (InputStream stream = resource.get().open()) {
                NativeImage image = NativeImage.read(stream);
                try {
                    result = TextureColors.Stats.of(image);
                } finally {
                    image.close();
                }
            } catch (IOException | RuntimeException ignored) {
            }
        }

        this.stats.put(texture, result);
        return result;
    }

    private @Nullable JsonObject json(@NotNull String namespace, @NotNull String path) {
        Optional<Resource> resource = this.manager.getResource(ResourceLocation.fromNamespaceAndPath(namespace, path));
        if (resource.isEmpty()) return null;

        try (Reader reader = resource.get().openAsReader()) {
            JsonElement element = JsonParser.parseReader(reader);
            return element.isJsonObject() ? element.getAsJsonObject() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static @Nullable JsonObject object(@Nullable JsonElement element) {
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static @Nullable JsonArray array(@Nullable JsonElement element) {
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : null;
    }
}
