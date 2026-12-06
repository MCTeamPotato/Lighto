package me.kall.lighto.table;

import org.jetbrains.annotations.NotNull;

/**
 * RGB text helpers shared by the config, the command and the editor.
 */
public final class ColorFormat {
    public static final int NEUTRAL = 0xFFFFFF;

    private ColorFormat() {}

    public static int parse(@NotNull String hex) {
        String value = hex.startsWith("#") ? hex.substring(1) : hex;
        if (value.length() > 6) value = value.substring(value.length() - 6);

        try {
            return Integer.parseInt(value, 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            return NEUTRAL;
        }
    }

    public static @NotNull String format(int rgb) {
        return String.format("#%06x", rgb & 0xFFFFFF);
    }
}
