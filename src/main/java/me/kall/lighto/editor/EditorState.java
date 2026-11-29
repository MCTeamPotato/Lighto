package me.kall.lighto.editor;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.kall.lighto.color.ColorLightColors;
import net.minecraftforge.fml.loading.FMLPaths;
import org.jetbrains.annotations.NotNull;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Small, non-critical editor state that must survive a restart: the recently used colors.
 *
 * <p>Stored in {@code config/lighto/editor_state.json}. Every failure is swallowed: a broken or
 * unreadable state file must never stop the editor from opening.
 */
public final class EditorState {
    private static final int MAX_RECENT = 16;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private static List<Integer> recent = new ArrayList<>();
    private static boolean loaded;

    private EditorState() {
    }

    /**
     * Returns the recently used colors, most recent first.
     *
     * @return an immutable copy
     */
    public static synchronized @NotNull List<Integer> recentColors() {
        ensureLoaded();
        return List.copyOf(recent);
    }

    /**
     * Records a color as recently used and saves the file.
     *
     * @param argb the ARGB color; alpha is ignored
     */
    public static synchronized void addRecent(int argb) {
        ensureLoaded();

        int rgb = argb & 0xFFFFFF;
        recent.remove(Integer.valueOf(rgb));
        recent.add(0, rgb);
        while (recent.size() > MAX_RECENT) {
            recent.remove(recent.size() - 1);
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
                if (!recent.contains(rgb)) recent.add(rgb);
                if (recent.size() >= MAX_RECENT) break;
            }
        } catch (Exception ignored) {
        }
    }

    private static void save() {
        try {
            Path path = path();
            Path parent = path.getParent();
            if (parent != null) Files.createDirectories(parent);

            JsonArray colors = new JsonArray();
            for (int rgb : recent) colors.add(ColorLightColors.format(rgb));

            JsonObject root = new JsonObject();
            root.add("recent", colors);

            Path temp = path.resolveSibling(path.getFileName() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                GSON.toJson(root, writer);
            }
            Files.move(temp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ignored) {
        }
    }
}
