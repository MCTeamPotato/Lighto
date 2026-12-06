package me.kall.lighto.table.io;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.kall.lighto.table.LightColorLayer;
import net.minecraftforge.fml.loading.FMLPaths;
import org.jetbrains.annotations.NotNull;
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

/**
 * File paths and read/write helpers for the color table JSON.
 */
public final class LightColorFiles {
    private static final Logger LOGGER = LoggerFactory.getLogger("LightoColors");

    private LightColorFiles() {}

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
            LightColorJson.readInto(json, layer);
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
            LightColorJson.readInto(json, layer);
        } catch (Exception e) {
            LOGGER.warn("Failed to read preset", e);
        }

        return layer;
    }

    public static void write(@NotNull Path file, @NotNull LightColorLayer layer) {
        try {
            Path parent = file.getParent();
            if (parent != null) Files.createDirectories(parent);

            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                LightColorJson.write(writer, layer);
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            LOGGER.error("Failed to save {}", file, e);
        }
    }
}
