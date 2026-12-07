package me.kall.lighto.table.io;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import me.kall.lighto.table.BlockIds;
import me.kall.lighto.table.ColorFormat;
import me.kall.lighto.table.LightColorEntry;
import me.kall.lighto.table.LightColorLayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Writer;
import java.util.Comparator;
import java.util.Map;
import java.util.TreeMap;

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
public final class LightColorJson {
    private static final Logger LOGGER = LoggerFactory.getLogger("LightoColors");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private LightColorJson() {}

    /**
     * Applies one JSON document onto a layer. Shared by the resource reload and the config file.
     */
    public static void readInto(@NotNull JsonObject json, @NotNull LightColorLayer layer) {
        readMap(json, "colors", layer, true);
        readMap(json, "filters", layer, false);
    }

    private static void readMap(@NotNull JsonObject json, String key, @NotNull LightColorLayer layer, boolean emitter) {
        if (!json.has(key) || !json.get(key).isJsonObject()) return;

        int unknown = 0;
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

            Block block = BlockIds.byId(id);
            if (block == null) {
                // Tables for optional mods are shipped with the mod, so a missing block is normal.
                unknown++;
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

        if (unknown > 0) LOGGER.debug("Ignored {} '{}' entries whose blocks are not loaded", unknown, key);
    }

    private static @Nullable LightColorEntry parseEntry(@NotNull JsonElement value) {
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            return LightColorEntry.of(ColorFormat.parse(value.getAsString()));
        }

        if (value.isJsonObject()) {
            JsonObject object = value.getAsJsonObject();
            if (!object.has("color")) return null;

            int rgb = ColorFormat.parse(object.get("color").getAsString());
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

    public static @NotNull JsonObject toJson(@NotNull LightColorLayer layer) {
        JsonObject root = new JsonObject();
        if (layer.replace()) root.addProperty("replace", true);

        root.add("colors", mapToJson(layer, true));
        root.add("filters", mapToJson(layer, false));
        return root;
    }

    static void write(@NotNull Writer writer, @NotNull LightColorLayer layer) {
        GSON.toJson(toJson(layer), writer);
    }

    static void write(@NotNull Writer writer, @NotNull JsonObject json) {
        GSON.toJson(json, writer);
    }

    private static @NotNull JsonObject mapToJson(@NotNull LightColorLayer layer, boolean emitter) {
        Map<String, JsonElement> sorted = new TreeMap<>();

        Map<Block, LightColorEntry> entries = new TreeMap<>(Comparator.comparing(BlockIds::idOf));
        if (emitter) entries.putAll(layer.emitters());
        else entries.putAll(layer.filters());

        for (Map.Entry<Block, LightColorEntry> entry : entries.entrySet()) {
            sorted.put(BlockIds.idOf(entry.getKey()), valueToJson(entry.getValue()));
        }
        for (Block block : emitter ? layer.removedEmitters() : layer.removedFilters()) {
            sorted.put(BlockIds.idOf(block), com.google.gson.JsonNull.INSTANCE);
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
            return new com.google.gson.JsonPrimitive(ColorFormat.format(value.rgb()));
        }

        JsonObject object = new JsonObject();
        object.addProperty("color", ColorFormat.format(value.rgb()));
        object.addProperty("brightness", value.brightness());
        return object;
    }
}
