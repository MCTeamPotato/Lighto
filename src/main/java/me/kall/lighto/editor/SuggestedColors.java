package me.kall.lighto.editor;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.Color;

/**
 * Derives a suggested light color from a block's particle texture.
 *
 * <p>Pixels with enough alpha are averaged with a {@code saturation² × value} weight, which favors
 * the colored parts of a texture over dark outlines and grey highlights. The result is then
 * normalized so its brightest channel reaches 255: the engine seeds each channel with
 * {@code emission × channel / 255 × spread}, so a dark suggestion would silently shorten how far
 * the color travels.
 *
 * <p>When the weighted saturation is too low the texture has no usable hue, and a warm white is
 * returned with {@code confident == false}; callers should not apply those in bulk.
 */
public final class SuggestedColors {
    private static final int MIN_ALPHA = 16;
    private static final float MIN_SATURATION = 0.12F;
    private static final int WARM_WHITE = 0xFFE8C8;

    /**
     * A suggested color.
     *
     * @param rgb       the suggested hue
     * @param confident whether the texture had a clear hue
     */
    public record Suggestion(int rgb, boolean confident) {
    }

    private SuggestedColors() {
    }

    /**
     * Suggests a color for a block.
     *
     * @param block the block
     * @return the suggestion, or {@code null} when the block has no readable particle texture
     */
    public static @Nullable Suggestion suggest(@NotNull Block block) {
        NativeImage image = particleImage(block);
        if (image == null) return null;

        int width = image.getWidth();
        int height = image.getHeight();
        if (width <= 0 || height <= 0) return null;

        float[] hsb = new float[3];
        double weightSum = 0.0D;
        double saturationSum = 0.0D;
        double red = 0.0D;
        double green = 0.0D;
        double blue = 0.0D;

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int abgr = image.getPixelRGBA(x, y);
                int alpha = abgr >>> 24;
                if (alpha < MIN_ALPHA) continue;

                int r = abgr & 0xFF;
                int g = abgr >> 8 & 0xFF;
                int b = abgr >> 16 & 0xFF;
                Color.RGBtoHSB(r, g, b, hsb);

                double weight = hsb[1] * hsb[1] * hsb[2] * (alpha / 255.0D);
                if (weight <= 0.0D) continue;

                weightSum += weight;
                saturationSum += hsb[1] * weight;
                red += r * weight;
                green += g * weight;
                blue += b * weight;
            }
        }

        if (weightSum < 1.0E-4D) return new Suggestion(WARM_WHITE, false);

        int rgb = normalize(red / weightSum, green / weightSum, blue / weightSum);
        float saturation = (float) (saturationSum / weightSum);
        return new Suggestion(saturation < MIN_SATURATION ? WARM_WHITE : rgb, saturation >= MIN_SATURATION);
    }

    /**
     * Returns the block's particle sprite, which already follows models, block states and resource
     * packs.
     *
     * @param block the block
     * @return the sprite, or {@code null} when it cannot be resolved
     */
    public static @Nullable TextureAtlasSprite particleSprite(@NotNull Block block) {
        Minecraft minecraft = Minecraft.getInstance();
        try {
            return minecraft.getBlockRenderer().getBlockModelShaper().getParticleIcon(block.defaultBlockState());
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Returns the block's particle icon image, which is the first frame of an animated texture.
     *
     * <p>For an animated sprite the returned image is the whole vertical strip, so callers that
     * want to draw it must crop to {@code sprite.contents().width()} by {@code height()}.
     *
     * @param block the block
     * @return the image, or {@code null} when the sprite is missing
     */
    public static @Nullable NativeImage particleImage(@NotNull Block block) {
        TextureAtlasSprite sprite = particleSprite(block);
        return sprite == null ? null : sprite.contents().getOriginalImage();
    }

    private static int normalize(double red, double green, double blue) {
        double max = Math.max(red, Math.max(green, blue));
        if (max <= 0.0D) return WARM_WHITE;

        int r = (int) Math.round(red * 255.0D / max);
        int g = (int) Math.round(green * 255.0D / max);
        int b = (int) Math.round(blue * 255.0D / max);
        return r << 16 | g << 8 | b;
    }
}
