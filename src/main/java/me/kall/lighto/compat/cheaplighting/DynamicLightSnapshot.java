package me.kall.lighto.compat.cheaplighting;

import org.jetbrains.annotations.NotNull;

/**
 * One immutable frame of CheapLighting's source list, and the equality test that decides whether
 * the world needs rebuilding.
 */
final class DynamicLightSnapshot {
    private static final double MOVE_EPSILON = 0.1;
    private static final float LEVEL_EPSILON = 0.01F;

    private DynamicLightSnapshot() {}

    record Snapshot(double[] xs, double[] ys, double[] zs, float[] levels, int[] colors, int count) {
        static final Snapshot EMPTY = new Snapshot(new double[0], new double[0], new double[0], new float[0], new int[0], 0);
    }

    static boolean equivalent(@NotNull Snapshot a, @NotNull Snapshot b) {
        if (a.count() != b.count()) return false;

        for (int i = 0; i < a.count(); i++) {
            if (a.colors()[i] != b.colors()[i]) return false;
            if (Math.abs(a.levels()[i] - b.levels()[i]) > LEVEL_EPSILON) return false;
            if (Math.abs(a.xs()[i] - b.xs()[i]) > MOVE_EPSILON) return false;
            if (Math.abs(a.ys()[i] - b.ys()[i]) > MOVE_EPSILON) return false;
            if (Math.abs(a.zs()[i] - b.zs()[i]) > MOVE_EPSILON) return false;
        }

        return true;
    }
}
