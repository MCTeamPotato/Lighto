package me.kall.lighto.compat.cheaplighting;

import me.kall.lighto.light.ColorChunk;
import org.jetbrains.annotations.NotNull;

/**
 * Mixes the strongest nearby dynamic light into a static chroma value.
 */
final class DynamicLightMath {
    static final int NEUTRAL = 0xFFFFFF;

    /** 和 CheapLighting 的 {@code MAX_RADIUS} 保持一致。 */
    static final double RADIUS = 7.75;
    static final double RADIUS_SQ = RADIUS * RADIUS;

    private DynamicLightMath() {}

    /**
     * 把动态光源的色度混进静态色度。返回 0..31 的 5bit 打包值。
     */
    static int sample(@NotNull DynamicLightSnapshot.Snapshot current, double x, double y, double z, int packed) {
        if (current.count() == 0) {
            return packed;
        }

        float best = 0.0F;
        int bestColor = NEUTRAL;

        for (int i = 0; i < current.count(); i++) {
            double dx = x - current.xs()[i];
            double dy = y - current.ys()[i];
            double dz = z - current.zs()[i];
            double distanceSq = dx * dx + dy * dy + dz * dz;
            if (distanceSq > RADIUS_SQ) {
                continue;
            }

            float level = (float) ((1.0 - Math.sqrt(distanceSq) / RADIUS) * current.levels()[i]);
            if (level > best) {
                best = level;
                bestColor = current.colors()[i];
            }
        }

        if (best <= 0.01F) {
            return packed;
        }

        // CheapLighting 的 level 是 0..15；按和静态场相同的 STEP 映射，保持传播距离一致。
        int dynamicLevel = Math.min(ColorChunk.CHANNEL_MAX, Math.round(best * ColorChunk.STEP));

        int staticR = ColorChunk.red(packed);
        int staticG = ColorChunk.green(packed);
        int staticB = ColorChunk.blue(packed);
        int staticMax = Math.max(staticR, Math.max(staticG, staticB));

        int dynamicR = (bestColor >> 16 & 0xFF) * dynamicLevel / 255;
        int dynamicG = (bestColor >> 8 & 0xFF) * dynamicLevel / 255;
        int dynamicB = (bestColor & 0xFF) * dynamicLevel / 255;

        if (staticMax == 0) {
            return ColorChunk.pack(dynamicR, dynamicG, dynamicB);
        }

        // 两边都非零时按强度加权，避免色相被任意一方直接吃掉
        float staticWeight = staticMax / (float) ColorChunk.CHANNEL_MAX;
        float dynamicWeight = dynamicLevel / (float) ColorChunk.CHANNEL_MAX;
        float inverse = 1.0F / (staticWeight + dynamicWeight);

        int r = Math.round((staticR * staticWeight + dynamicR * dynamicWeight) * inverse);
        int g = Math.round((staticG * staticWeight + dynamicG * dynamicWeight) * inverse);
        int b = Math.round((staticB * staticWeight + dynamicB * dynamicWeight) * inverse);

        return ColorChunk.pack(r, g, b);
    }
}
