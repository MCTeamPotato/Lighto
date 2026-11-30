package me.kall.lighto.editor;

import com.google.gson.*;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import me.kall.lighto.color.ColorLightColors;
import net.minecraftforge.fml.loading.FMLPaths;
import org.jetbrains.annotations.NotNull;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Small, non-critical editor state that must survive a restart: the recently used colors.
 *
 * <p>Stored in {@code config/lighto/editor_state.json}. Every failure is swallowed: a broken or
 * unreadable state file must never stop the editor from opening.
 */
public final class EditorState {
    private static final int MAX_RECENT = 16;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private static final IntList RECENT = new IntArrayList();

    private static boolean loaded;

    private EditorState() {}

    /**
     * Returns the recently used colors, most recent first.
     *
     * @return an immutable copy
     */
    public static synchronized @NotNull IntList recentColors() {
        ensureLoaded();
        return new IntArrayList(RECENT);
    }

    /**
     * Records a color as recently used and saves the file.
     *
     * @param argb the ARGB color; alpha is ignored
     */
    public static synchronized void addRecent(int argb) {
        ensureLoaded();

        int rgb = argb & 0xFFFFFF;
        RECENT.removeInt(rgb);
        RECENT.add(0, rgb);
        while (RECENT.size() > MAX_RECENT) {
            RECENT.removeInt(RECENT.size() - 1);
        }
        save();
    }

    private static @NotNull Path path() {
        return FMLPaths.CONFIGDIR.get().resolve("lighto").resolve("editor_state.json");
    }

    private static void ensureLoaded() {
        if (loaded) return;
        loaded = true;

        Path path = path();
        if (!Files.exists(path)) return;

        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            JsonElement element = JsonParser.parseReader(reader);
            if (!element.isJsonObject()) return;

            JsonElement array = element.getAsJsonObject().get("recent");
            if (array == null || !array.isJsonArray()) return;

            JsonArray colors = array.getAsJsonArray();
            for (JsonElement color : colors) {
                if (!color.isJsonPrimitive()) continue;
                int rgb = ColorLightColors.parse(color.getAsString());
                if (!RECENT.contains(rgb)) RECENT.add(rgb);
                if (RECENT.size() >= MAX_RECENT) break;
            }
        } catch (Exception ignored) {}
    }

    private static void save() {
        try {
            Path path = path();
            Path parent = path.getParent();
            if (parent != null) Files.createDirectories(parent);

            JsonArray colors = new JsonArray();
            for (int rgb : RECENT) colors.add(ColorLightColors.format(rgb));

            JsonObject root = new JsonObject();
            root.add("recent", colors);

            Path temp = path.resolveSibling(path.getFileName() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                GSON.toJson(root, writer);
            }
            Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ignored) {}
    }
}
