package me.kall.lighto.table;

import com.mojang.blaze3d.platform.NativeImage;
import org.jetbrains.annotations.NotNull;

import java.awt.Color;

/**
 * Weighted colour statistics of one block texture.
 *
 * <p>Pixels are weighted by {@code saturation² × value × alpha}, which favours the coloured parts
 * of a texture over dark outlines and grey highlights. Shared by the editor's suggestion and by the
 * table derived at reload time, so both always agree.
 */
public final class TextureColors {
    public static final float MIN_SATURATION = 0.12F;
    private static final int MIN_ALPHA = 16;

    private TextureColors() {}

    /**
     * @param visible    whether any pixel had enough alpha to be sampled
     * @param weight     sum of the pixel weights
     * @param saturation weighted mean saturation
     * @param brightness alpha-weighted mean value, used to pick the glowing texture of a model
     * @param red        weighted red sum
     * @param green      weighted green sum
     * @param blue       weighted blue sum
     */
    public record Stats(boolean visible, double weight, double saturation, double brightness,
                        double red, double green, double blue) {
        public static @NotNull Stats of(@NotNull NativeImage image) {
            int width = image.getWidth();
            int height = image.getHeight();

            float[] hsb = new float[3];
            double weightSum = 0.0D;
            double saturationSum = 0.0D;
            double red = 0.0D;
            double green = 0.0D;
            double blue = 0.0D;
            double alphaSum = 0.0D;
            double luminance = 0.0D;

            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int abgr = image.getPixelRGBA(x, y);
                    int alpha = abgr >>> 24;
                    if (alpha < MIN_ALPHA) continue;

                    int r = abgr & 0xFF;
                    int g = abgr >> 8 & 0xFF;
                    int b = abgr >> 16 & 0xFF;
                    Color.RGBtoHSB(r, g, b, hsb);

                    double coverage = alpha / 255.0D;
                    alphaSum += coverage;
                    luminance += hsb[2] * coverage;

                    double weight = hsb[1] * hsb[1] * hsb[2] * coverage;
                    if (weight <= 0.0D) continue;

                    weightSum += weight;
                    saturationSum += hsb[1] * weight;
                    red += r * weight;
                    green += g * weight;
                    blue += b * weight;
                }
            }

            return new Stats(alphaSum > 0.0D, weightSum,
                    weightSum <= 0.0D ? 0.0D : saturationSum / weightSum,
                    alphaSum <= 0.0D ? 0.0D : luminance / alphaSum,
                    red, green, blue);
        }

        public boolean usable() {
            return this.weight >= 1.0E-4D;
        }

        /**
         * @return the averaged hue, scaled so its brightest channel reaches 255
         */
        public int normalized() {
            if (!this.usable()) return 0xFFFFFF;

            double peak = Math.max(this.red, Math.max(this.green, this.blue)) / this.weight;
            if (peak <= 0.0D) return 0xFFFFFF;

            int r = clamp(this.red / this.weight * 255.0D / peak);
            int g = clamp(this.green / this.weight * 255.0D / peak);
            int b = clamp(this.blue / this.weight * 255.0D / peak);
            return r << 16 | g << 8 | b;
        }

        /**
         * @param scale multiplier applied to the saturation, so a table entry is softer than the
         *              raw texture
         * @return the averaged hue, desaturated and brightened
         */
        public int softened(float scale) {
            return soften(this.normalized(), scale);
        }
    }

    public static int soften(int rgb, float scale) {
        float[] hsb = new float[3];
        Color.RGBtoHSB(rgb >> 16 & 0xFF, rgb >> 8 & 0xFF, rgb & 0xFF, hsb);
        return Color.HSBtoRGB(hsb[0], Math.min(1.0F, hsb[1] * scale), 1.0F) & 0xFFFFFF;
    }

    private static int clamp(double value) {
        int rounded = (int) Math.round(value);
        return Math.max(0, Math.min(255, rounded));
    }
}
