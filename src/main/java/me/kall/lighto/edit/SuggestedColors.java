package me.kall.lighto.edit;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.registries.ForgeRegistries;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.*;
import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;

/**
 * Derives a suggested light color from a block's particle texture.
 *
 * <p>Pixels with enough alpha are averaged with a {@code saturation² × value} weight, which favors
 * the colored parts of a texture over dark outlines and grey highlights. The result is then
 * normalized so its brightest channel reaches 255: the engine seeds each channel with
 * {@code emission × channel / 255 × spread}, so a dark suggestion would silently shorten how far
 * the color travels.
 *
 * <p>Blocks drawn by a block entity point their particle texture at a blank sprite, so when the
 * sprite carries no visible pixel the texture named after the block is read straight from the
 * resource pack instead. When that is missing too, no suggestion is made at all rather than a
 * misleading neutral one.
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

    private record Stats(double weight, double saturation, double red, double green, double blue) {
    }

    private SuggestedColors() {
    }

    /**
     * Suggests a color for a block.
     *
     * @param block the block
     * @return the suggestion, or {@code null} when the block has no readable texture
     */
    public static @Nullable Suggestion suggest(@NotNull Block block) {
        NativeImage image = particleImage(block);
        if (image == null) return null;

        Stats stats = scan(image);
        if (stats == null) {
            NativeImage named = namedImage(block);
            if (named == null) return null;

            try {
                stats = scan(named);
            } finally {
                named.close();
            }
            if (stats == null) return null;
        }

        int rgb = normalize(stats.red() / stats.weight(), stats.green() / stats.weight(), stats.blue() / stats.weight());
        return new Suggestion(stats.saturation() < MIN_SATURATION ? WARM_WHITE : rgb, stats.saturation() >= MIN_SATURATION);
    }

    private static @Nullable Stats scan(@NotNull NativeImage image) {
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

        if (weightSum < 1.0E-4D) return null;
        return new Stats(weightSum, saturationSum / weightSum, red, green, blue);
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

    /**
     * Reads {@code assets/<namespace>/textures/block/<block path>.png} for blocks whose particle
     * sprite is a blank placeholder, such as blocks drawn by a block entity.
     *
     * @param block the block
     * @return the image, which the caller owns and must close, or {@code null} when it is missing
     */
    private static @Nullable NativeImage namedImage(@NotNull Block block) {
        ResourceLocation id = ForgeRegistries.BLOCKS.getKey(block);
        if (id == null) return null;
        ResourceLocation texture = ResourceLocation.fromNamespaceAndPath(id.getNamespace(), "textures/block/" + id.getPath() + ".png");

        ResourceManager manager = Minecraft.getInstance().getResourceManager();
        Optional<Resource> resource = manager.getResource(texture);
        if (resource.isEmpty()) return null;

        try (InputStream stream = resource.get().open()) {
            return NativeImage.read(stream);
        } catch (IOException e) {
            return null;
        }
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
