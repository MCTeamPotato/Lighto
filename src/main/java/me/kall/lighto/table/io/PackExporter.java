package me.kall.lighto.table.io;

import com.google.gson.JsonObject;
import me.kall.lighto.table.LightColorLayer;
import net.minecraftforge.fml.loading.FMLPaths;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Writes the current color table as a standalone resource pack.
 */
public final class PackExporter {
    private static final Logger LOGGER = LoggerFactory.getLogger("LightoColors");

    private static final String PACK_NAME = "lighto_custom";
    private static final int PACK_FORMAT = 15;

    private PackExporter() {}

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
                LightColorJson.write(writer, meta);
            }
            try (Writer writer = Files.newBufferedWriter(assets.resolve("light_colors.json"), StandardCharsets.UTF_8)) {
                LightColorJson.write(writer, layer);
            }

            return root;
        } catch (Exception e) {
            LOGGER.error("Failed to export the color table pack", e);
            return null;
        }
    }
}
