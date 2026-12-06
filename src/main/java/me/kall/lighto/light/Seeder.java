package me.kall.lighto.light;

import it.unimi.dsi.fastutil.longs.LongCollection;
import me.kall.lighto.table.ColorLightColors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.NotNull;

/**
 * Seeds the light field from the emitters in a section.
 */
public final class Seeder {
    private final Level level;
    private final LightField field;
    private final Propagator propagator;
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

    Seeder(Level level, LightField field, Propagator propagator) {
        this.level = level;
        this.field = field;
        this.propagator = propagator;
    }

    /**
     * Converts an emitter color and spread into the three seed levels.
     *
     * <p>The spread multiplies the color as a whole and the result is clamped as a whole, at the
     * brightest channel. Scaling the channels one by one would let the dim channels keep climbing
     * after the bright one has already hit the maximum, so raising the spread turned a warm color
     * white instead of making it travel further — glowstone at 2.0 came out pure white.
     *
     * <p>Shared with the editor's falloff preview so the preview cannot drift from the engine.
     *
     * @param emission   the vanilla light emission
     * @param rgb        the hue
     * @param brightness the spread multiplier
     * @return the 15-bit seed level, {@code 0} when nothing would be seeded
     */
    public static int seedRgb(int emission, int rgb, float brightness) {
        int r = rgb >> 16 & 0xFF;
        int g = rgb >> 8 & 0xFF;
        int b = rgb & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        if (max == 0) return 0;

        // The brightest channel decides how far the color reaches; the others follow the hue.
        int top = Math.min(ColorChunk.CHANNEL_MAX, Math.round(emission * max / 255.0F * brightness * ColorChunk.STEP));
        if (top <= 0) return 0;

        return ColorChunk.pack(Math.round(top * r / (float) max), Math.round(top * g / (float) max), Math.round(top * b / (float) max));
    }

    void seed(int x, int y, int z, int emission, int rgb, float brightness) {
        int seed = seedRgb(emission, rgb, brightness);
        int r = ColorChunk.red(seed);
        int g = ColorChunk.green(seed);
        int b = ColorChunk.blue(seed);

        int current = this.field.getPacked(x, y, z);
        int merged = ColorChunk.pack(Math.max(ColorChunk.red(current), r), Math.max(ColorChunk.green(current), g), Math.max(ColorChunk.blue(current), b));

        if (merged != current) {
            this.field.setPacked(x, y, z, merged);
            this.propagator.enqueueIncrease(BlockPos.asLong(x, y, z));
        }
    }

    void seedSection(int sectionX, int sectionY, int sectionZ) {
        int originX = sectionX << 4;
        int originY = sectionY << 4;
        int originZ = sectionZ << 4;

        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    BlockState state = this.level.getBlockState(this.cursor.set(originX + x, originY + y, originZ + z));
                    int emission = state.getLightEmission(this.level, this.cursor);
                    if (emission <= 0) continue;

                    int rgb = ColorLightColors.get(state);
                    if (rgb < 0) continue;

                    this.seed(originX + x, originY + y, originZ + z, emission, rgb, ColorLightColors.brightness(state));
                }
            }
        }
    }

    /**
     * Seeds every cell in {@code cells} that emits coloured light.
     *
     * <p>{@link #seed} merges instead of overwriting, so this is safe to call on cells that still
     * hold a valid level.
     */
    void reseedEmitters(@NotNull LongCollection cells) {
        for (long key : cells) {
            int x = BlockPos.getX(key);
            int y = BlockPos.getY(key);
            int z = BlockPos.getZ(key);

            BlockState state = this.level.getBlockState(this.cursor.set(x, y, z));
            int emission = state.getLightEmission(this.level, this.cursor);
            if (emission <= 0) continue;

            int rgb = ColorLightColors.get(state);
            if (rgb < 0) continue;

            this.seed(x, y, z, emission, rgb, ColorLightColors.brightness(state));
        }
    }
}
