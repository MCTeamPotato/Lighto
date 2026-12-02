package me.kall.lighto.color;

import org.jetbrains.annotations.NotNull;

/**
 * One entry of the color table: an RGB hue plus how strongly it spreads.
 *
 * <p>{@code brightness} multiplies the seed level per channel
 * ({@code emission * channel / 255 * brightness * STEP}), so it controls how far the color reaches,
 * <b>not</b> how much light the block emits. The lightmap brightness is still the vanilla one.
 */
public record LightColorEntry(int rgb, float brightness) {
    public static final int DEFAULT_RGB = 0xFFFFFF;
    public static final float DEFAULT_BRIGHTNESS = 1.0F;
    public static final float MIN_BRIGHTNESS = 0.0F;
    public static final float MAX_BRIGHTNESS = 2.0F;

    public static final LightColorEntry NEUTRAL = new LightColorEntry(DEFAULT_RGB, DEFAULT_BRIGHTNESS);

    public LightColorEntry {
        rgb &= 0xFFFFFF;
        brightness = Math.max(MIN_BRIGHTNESS, Math.min(MAX_BRIGHTNESS, brightness));
    }

    public static @NotNull LightColorEntry of(int rgb) {
        return new LightColorEntry(rgb, DEFAULT_BRIGHTNESS);
    }

    public static @NotNull LightColorEntry of(int rgb, float brightness) {
        return new LightColorEntry(rgb, brightness);
    }

    public int argb() {
        return 0xFF000000 | this.rgb;
    }

    public boolean isNeutralBrightness() {
        return Math.abs(this.brightness - DEFAULT_BRIGHTNESS) < 1.0E-4F;
    }
}
