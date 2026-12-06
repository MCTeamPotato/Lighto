package me.kall.lighto.table;

import me.kall.lighto.table.io.LightColorFiles;
import net.minecraftforge.fml.loading.FMLPaths;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Named color-table presets.
 *
 * <p>Built-ins live in the mod jar under {@code assets/lighto/presets/}; a same-named file in
 * {@code config/lighto/presets/} wins, so a pack author can override a preset without rebuilding.
 * Presets only carry colors and filters. They never touch brightness, strength or sky influence.
 */
public final class LightColorPresets {
    private static final List<String> BUILT_INS = List.of("natural", "fantasy", "noir");

    private LightColorPresets() {}

    public static @NotNull Path directory() {
        return FMLPaths.CONFIGDIR.get().resolve("lighto").resolve("presets");
    }

    /**
     * @return the built-in names plus any {@code .json} files found in the preset directory
     */
    public static @NotNull List<String> list() {
        Path directory = directory();
        if (!Files.isDirectory(directory)) return BUILT_INS;

        List<String> names = new ArrayList<>(BUILT_INS);

        try (var files = Files.list(directory)) {
            files.map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".json"))
                    .map(name -> name.substring(0, name.length() - 5))
                    .filter(name -> name.matches("[a-z0-9_-]+"))
                    .filter(name -> !names.contains(name))
                    .sorted()
                    .forEach(names::add);
        } catch (IOException ignored) {
        }

        return names;
    }

    /**
     * Reads a preset by name. A config-directory file overrides the built-in resource.
     *
     * @param name the preset name, lower-case letters, digits, {@code _} and {@code -}
     * @return the layer, or {@code null} when no preset with that name exists
     */
    public static @Nullable LightColorLayer read(@NotNull String name) {
        if (!name.matches("[a-z0-9_-]+")) return null;

        Path custom = directory().resolve(name + ".json");
        if (Files.isRegularFile(custom)) return LightColorFiles.read(custom);

        InputStream stream = LightColorPresets.class.getResourceAsStream("/assets/lighto/presets/" + name + ".json");
        if (stream == null) return null;

        try (InputStream in = stream) {
            return LightColorFiles.read(in);
        } catch (IOException e) {
            return null;
        }
    }
}
