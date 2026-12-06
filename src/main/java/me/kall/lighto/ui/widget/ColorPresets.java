package me.kall.lighto.ui.widget;

/**
 * The preset swatches shared by the quick panel and the full editor.
 */
public final class ColorPresets {
    private static final int[] PRESETS = {
            0xFFFFFF, 0xFFE0B0, 0xFFB060, 0xFF6B4A,
            0x9FE8FF, 0x7FE0C0, 0xB48CFF, 0xFF7FA8
    };

    private ColorPresets() {}

    public static int[] presets() {
        return PRESETS.clone();
    }
}
