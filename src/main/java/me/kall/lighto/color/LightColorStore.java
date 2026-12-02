package me.kall.lighto.color;

import com.google.gson.*;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.fml.loading.FMLPaths;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads and writes the color table JSON.
 *
 * <p>Value forms, all accepted on read:
 * <pre>
 * "minecraft:torch": "#ffffff"                              // color only
 * "minecraft:soul_torch": { "color": "#4fd8ff", "brightness": 0.8 }
 * "minecraft:lava": null                                    // remove this block from the table
 * "#minecraft:candles": "#ffb060"                           // whole tag
 * </pre>
 */
@SuppressWarnings("LoggingSimilarMessage")
public final class LightColorStore {
    private static final Logger LOGGER = LoggerFactory.getLogger("LightoColors");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** Memoised tag expansions; see {@link #tagBlocks(TagKey)}. */
    private static final Map<TagKey<Block>, List<Block>> TAG_CACHE = new ConcurrentHashMap<>();

    private static final String PACK_NAME = "lighto_custom";
    private static final int PACK_FORMAT = 15;

    private LightColorStore() {}

    public static @NotNull Path configPath() {
        return FMLPaths.CONFIGDIR.get().resolve("lighto").resolve("light_colors.json");
    }

    /**
     * Snapshot written before a preset replaces the user layer, so {@code /lighto preset reset}
     * can put the previous table back.
     *
     * @return the backup path
     */
    public static @NotNull Path backupPath() {
        return configPath().resolveSibling("light_colors.json.bak");
    }

    public static @NotNull LightColorLayer read(@NotNull Path file) {
        LightColorLayer layer = new LightColorLayer();
        if (!Files.exists(file)) return layer;

        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            JsonElement element = JsonParser.parseReader(reader);
            if (!element.isJsonObject()) {
                LOGGER.warn("Ignoring {}, it is not a JSON object", file);
                return layer;
            }

            JsonObject json = element.getAsJsonObject();
            if (json.has("replace") && json.get("replace").getAsBoolean()) layer.setReplace(true);
            readInto(json, layer);
        } catch (Exception e) {
            LOGGER.warn("Failed to read {}, falling back to the built-in table", file, e);
            return new LightColorLayer();
        }

        return layer;
    }

    /**
     * Reads a preset from an already opened stream. The stream is closed by this method.
     *
     * @param stream the JSON stream
     * @return the layer, empty when the stream is malformed
     */
    public static @NotNull LightColorLayer read(@NotNull InputStream stream) {
        LightColorLayer layer = new LightColorLayer();

        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            JsonElement element = JsonParser.parseReader(reader);
            if (!element.isJsonObject()) {
                LOGGER.warn("Ignoring preset, it is not a JSON object");
                return layer;
            }

            JsonObject json = element.getAsJsonObject();
            if (json.has("replace") && json.get("replace").getAsBoolean()) layer.setReplace(true);
            readInto(json, layer);
        } catch (Exception e) {
            LOGGER.warn("Failed to read preset", e);
        }

        return layer;
    }

    /**
     * Applies one JSON document onto a layer. Shared by the resource reload and the config file.
     */
    public static void readInto(@NotNull JsonObject json, @NotNull LightColorLayer layer) {
        readMap(json, "colors", layer, true);
        readMap(json, "filters", layer, false);
    }

    private static void readMap(@NotNull JsonObject json, String key, @NotNull LightColorLayer layer, boolean emitter) {
        if (!json.has(key) || !json.get(key).isJsonObject()) return;

        for (Map.Entry<String, JsonElement> entry : json.getAsJsonObject(key).entrySet()) {
            String id = entry.getKey();
            JsonElement value = entry.getValue();

            if (id.startsWith("#")) {
                TagKey<Block> tag = LightColorLayer.tagKey(id);
                if (tag == null) {
                    LOGGER.warn("Skipping '{}': malformed tag id", id);
                    continue;
                }

                if (value.isJsonNull()) {
                    if (emitter) layer.removeEmitterTag(tag);
                    else layer.removeFilterTag(tag);
                    continue;
                }

                LightColorEntry parsed = parseEntry(value);
                if (parsed == null) {
                    LOGGER.warn("Skipping '{}': expected '#rrggbb' or {\"color\": ..., \"brightness\": ...}", id);
                    continue;
                }

                if (emitter) layer.putEmitterTag(tag, parsed);
                else layer.putFilterTag(tag, parsed);
                continue;
            }

            Block block = ColorLightColors.byId(id);
            if (block == null) {
                LOGGER.warn("Skipping '{}': unknown block", id);
                continue;
            }

            if (value.isJsonNull()) {
                if (emitter) layer.removeEmitter(block);
                else layer.removeFilter(block);
                continue;
            }

            LightColorEntry parsed = parseEntry(value);
            if (parsed == null) {
                LOGGER.warn("Skipping '{}': expected '#rrggbb' or {\"color\": ..., \"brightness\": ...}", id);
                continue;
            }

            if (emitter) layer.putEmitter(block, parsed);
            else layer.putFilter(block, parsed);
        }
    }

    /**
     * Expands a block tag through the current registry tag bindings.
     *
     * <p>Results are memoised: {@link LightColorTable#merge} expands the same tags on every publish,
     * which happens on every editor keystroke. An unbound tag is deliberately not cached, so a
     * {@code #tag} entry written before the client received the tag packet still resolves later.
     * Call {@link #invalidateTags()} whenever the registry tags are rebound.
     *
     * @param tag the tag
     * @return the tagged blocks, or an empty list when the tag is not bound yet
     */
    @SuppressWarnings("deprecation")
    public static @NotNull List<Block> tagBlocks(@NotNull TagKey<Block> tag) {
        List<Block> cached = TAG_CACHE.get(tag);
        if (cached != null) return cached;

        Optional<HolderSet.Named<Block>> named = BuiltInRegistries.BLOCK.getTag(tag);
        if (named.isEmpty()) return List.of();

        List<Block> blocks = new ArrayList<>();
        for (Holder<Block> holder : named.get()) {
            blocks.add(holder.value());
        }

        List<Block> result = List.copyOf(blocks);
        TAG_CACHE.put(tag, result);
        return result;
    }

    /**
     * Drops the memoised tag expansions. Must be called after the client binds new block tags
     * (login, datapack reload) and on every resource reload.
     */
    public static void invalidateTags() {
        TAG_CACHE.clear();
    }

    private static @Nullable LightColorEntry parseEntry(@NotNull JsonElement value) {
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            return LightColorEntry.of(ColorLightColors.parse(value.getAsString()));
        }

        if (value.isJsonObject()) {
            JsonObject object = value.getAsJsonObject();
            if (!object.has("color")) return null;

            int rgb = ColorLightColors.parse(object.get("color").getAsString());
            float brightness = LightColorEntry.DEFAULT_BRIGHTNESS;
            if (object.has("brightness") && object.get("brightness").isJsonPrimitive()) {
                try {
                    brightness = object.get("brightness").getAsFloat();
                } catch (NumberFormatException ignored) {
                }
            }
            return LightColorEntry.of(rgb, brightness);
        }

        return null;
    }

    public static void write(@NotNull Path file, @NotNull LightColorLayer layer) {
        try {
            Path parent = file.getParent();
            if (parent != null) Files.createDirectories(parent);

            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                GSON.toJson(toJson(layer), writer);
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            LOGGER.error("Failed to save {}", file, e);
        }
    }

    public static @NotNull JsonObject toJson(@NotNull LightColorLayer layer) {
        JsonObject root = new JsonObject();
        if (layer.replace()) root.addProperty("replace", true);

        root.add("colors", mapToJson(layer, true));
        root.add("filters", mapToJson(layer, false));
        return root;
    }

    private static @NotNull JsonObject mapToJson(@NotNull LightColorLayer layer, boolean emitter) {
        Map<String, JsonElement> sorted = new TreeMap<>();

        Map<Block, LightColorEntry> entries = new TreeMap<>(Comparator.comparing(LightColorStore::idOf));
        if (emitter) entries.putAll(layer.emitters());
        else entries.putAll(layer.filters());

        for (Map.Entry<Block, LightColorEntry> entry : entries.entrySet()) {
            sorted.put(idOf(entry.getKey()), valueToJson(entry.getValue()));
        }
        for (Block block : emitter ? layer.removedEmitters() : layer.removedFilters()) {
            sorted.put(idOf(block), com.google.gson.JsonNull.INSTANCE);
        }

        var tags = emitter ? layer.emitterTags() : layer.filterTags();
        for (Map.Entry<TagKey<Block>, LightColorEntry> entry : tags.entrySet()) {
            sorted.put("#" + entry.getKey().location(), valueToJson(entry.getValue()));
        }
        for (TagKey<Block> tag : emitter ? layer.removedEmitterTags() : layer.removedFilterTags()) {
            sorted.put("#" + tag.location(), com.google.gson.JsonNull.INSTANCE);
        }

        JsonObject object = new JsonObject();
        for (Map.Entry<String, JsonElement> entry : sorted.entrySet()) {
            object.add(entry.getKey(), entry.getValue());
        }
        return object;
    }

    private static @NotNull JsonElement valueToJson(@NotNull LightColorEntry value) {
        if (value.isNeutralBrightness()) {
            return new com.google.gson.JsonPrimitive(ColorLightColors.format(value.rgb()));
        }

        JsonObject object = new JsonObject();
        object.addProperty("color", ColorLightColors.format(value.rgb()));
        object.addProperty("brightness", value.brightness());
        return object;
    }

    private static @NotNull String idOf(@NotNull Block block) {
        return ColorLightColors.idOf(block);
    }

    /**
     * Writes the current table as a standalone resource pack so it can be shared or shipped.
     *
     * @return the pack root, or {@code null} when writing failed
     */
    public static @Nullable Path exportPack(@NotNull LightColorLayer layer) {
        Path root = FMLPaths.GAMEDIR.get().resolve("resourcepacks").resolve(PACK_NAME);

        try {
            Path assets = root.resolve("assets").resolve("lighto").resolve("lighto");
            Files.createDirectories(assets);

            JsonObject meta = new JsonObject();
            JsonObject pack = new JsonObject();
            pack.addProperty("pack_format", PACK_FORMAT);
            pack.addProperty("description", "Lighto color table exported from the in-game editor");
            meta.add("pack", pack);

            try (Writer writer = Files.newBufferedWriter(root.resolve("pack.mcmeta"), StandardCharsets.UTF_8)) {
                GSON.toJson(meta, writer);
            }
            try (Writer writer = Files.newBufferedWriter(assets.resolve("light_colors.json"), StandardCharsets.UTF_8)) {
                GSON.toJson(toJson(layer), writer);
            }

            return root;
        } catch (Exception e) {
            LOGGER.error("Failed to export the color table pack", e);
            return null;
        }
    }
}
