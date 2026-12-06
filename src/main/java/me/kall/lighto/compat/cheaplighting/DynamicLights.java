package me.kall.lighto.compat.cheaplighting;

import it.unimi.dsi.fastutil.longs.LongConsumer;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.kall.lighto.color.ColorChunk;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.NotNull;

/**
 * CheapLighting（LambDynamicLights 的 Forge 移植）的动态光源色度桥。
 *
 * <p>它只在渲染时把动态光源的亮度叠加到 {@code out.lm} 上，没有任何颜色概念，
 * 所以被它照亮的区域永远是白/暖白。这里把它每帧的动态光源列表复制成一份不含 mod
 * 类型的快照（位置、亮度、颜色），网格线程按距离取最强的一盏，乘进顶点色度。
 *
 * <p>快照是 volatile 发布的不可变数组，读侧完全无锁，和 {@code ColorStorage} 同一套取舍。
 * 没有装 CheapLighting 时快照永远为空，{@code sample} 直接原样返回。
 *
 * <p>色度是在建模时烘进顶点色的，所以光源消失（手上换成不发光的东西）后，旧网格里的颜色
 * 不会自己褪掉。CheapLighting 只在它自己认为需要时重建区块，时机和我们采样快照的时刻并不
 * 保证一致（实测换掉物品后旧颜色会一直留着）。因此每次快照真的变了，都把旧、新光源覆盖到的
 * section 记进 {@link #DIRTY_SECTIONS}，由客户端 tick 排进重建队列，不依赖对方的调度。
 */
public final class DynamicLights {
    public static final int NEUTRAL = 0xFFFFFF;

    /** 和 CheapLighting 的 {@code MAX_RADIUS} 保持一致。 */
    private static final double RADIUS = 7.75;
    private static final double RADIUS_SQ = RADIUS * RADIUS;

    /** 小于这个位移量当作没动，避免站着不动时每 50 ms 无意义地重建。 */
    private static final double MOVE_EPSILON = 0.1;
    private static final float LEVEL_EPSILON = 0.01F;

    private static final Object DIRTY_LOCK = new Object();
    private static final LongOpenHashSet DIRTY_SECTIONS = new LongOpenHashSet();

    private static volatile Snapshot snapshot = Snapshot.EMPTY;

    private DynamicLights() {}

    /**
     * 由 mixin 在 CheapLighting 更新完光源列表后调用。参数都是原始数组，不引用 mod 类型。
     */
    public static void publish(double[] xs, double[] ys, double[] zs, float[] levels, int[] colors, int count) {
        Snapshot previous = snapshot;
        Snapshot next = count == 0 ? Snapshot.EMPTY : new Snapshot(xs, ys, zs, levels, colors, count);
        if (equivalent(previous, next)) return;

        // 旧位置也要重建：光离开的地方得把颜色擦掉。
        markSections(previous);
        markSections(next);
        snapshot = next;
    }

    /**
     * 动态光源被整体关掉时调用：把旧光源覆盖过的 section 排进重建，颜色才会跟着消失。
     */
    public static void clear() {
        Snapshot previous = snapshot;
        if (previous.count == 0) return;

        markSections(previous);
        snapshot = Snapshot.EMPTY;
    }

    /**
     * 丢掉快照且不做任何重建排队。只用于换世界：那些 section 已经不在了。
     */
    public static void reset() {
        snapshot = Snapshot.EMPTY;
        synchronized (DIRTY_LOCK) {
            DIRTY_SECTIONS.clear();
        }
    }

    public static int count() {
        return snapshot.count;
    }

    /**
     * 取走待重建的 section，交给调用方的重建队列。
     *
     * @param sink 接收 section key
     */
    public static void drainDirty(@NotNull LongConsumer sink) {
        synchronized (DIRTY_LOCK) {
            if (DIRTY_SECTIONS.isEmpty()) return;

            for (long key : DIRTY_SECTIONS) {
                sink.accept(key);
            }
            DIRTY_SECTIONS.clear();
        }
    }

    private static void markSections(@NotNull Snapshot snapshot) {
        if (snapshot.count == 0) return;

        synchronized (DIRTY_LOCK) {
            for (int i = 0; i < snapshot.count; i++) {
                int minX = Mth.floor(snapshot.xs[i] - RADIUS) >> 4;
                int minY = Mth.floor(snapshot.ys[i] - RADIUS) >> 4;
                int minZ = Mth.floor(snapshot.zs[i] - RADIUS) >> 4;
                int maxX = Mth.floor(snapshot.xs[i] + RADIUS) >> 4;
                int maxY = Mth.floor(snapshot.ys[i] + RADIUS) >> 4;
                int maxZ = Mth.floor(snapshot.zs[i] + RADIUS) >> 4;

                for (int sectionX = minX; sectionX <= maxX; sectionX++) {
                    for (int sectionY = minY; sectionY <= maxY; sectionY++) {
                        for (int sectionZ = minZ; sectionZ <= maxZ; sectionZ++) {
                            DIRTY_SECTIONS.add(SectionPos.asLong(sectionX, sectionY, sectionZ));
                        }
                    }
                }
            }
        }
    }

    private static boolean equivalent(@NotNull Snapshot a, @NotNull Snapshot b) {
        if (a.count != b.count) return false;

        for (int i = 0; i < a.count; i++) {
            if (a.colors[i] != b.colors[i]) return false;
            if (Math.abs(a.levels[i] - b.levels[i]) > LEVEL_EPSILON) return false;
            if (Math.abs(a.xs[i] - b.xs[i]) > MOVE_EPSILON) return false;
            if (Math.abs(a.ys[i] - b.ys[i]) > MOVE_EPSILON) return false;
            if (Math.abs(a.zs[i] - b.zs[i]) > MOVE_EPSILON) return false;
        }

        return true;
    }

    /**
     * 把动态光源的色度混进静态色度。返回 0..31 的 5bit 打包值。
     */
    public static int sample(double x, double y, double z, int packed) {
        Snapshot current = snapshot;
        if (current.count == 0) {
            return packed;
        }

        float best = 0.0F;
        int bestColor = NEUTRAL;

        for (int i = 0; i < current.count; i++) {
            double dx = x - current.xs[i];
            double dy = y - current.ys[i];
            double dz = z - current.zs[i];
            double distanceSq = dx * dx + dy * dy + dz * dz;
            if (distanceSq > RADIUS_SQ) {
                continue;
            }

            float level = (float) ((1.0 - Math.sqrt(distanceSq) / RADIUS) * current.levels[i]);
            if (level > best) {
                best = level;
                bestColor = current.colors[i];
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

    private record Snapshot(double[] xs, double[] ys, double[] zs, float[] levels, int[] colors, int count) {
        private static final Snapshot EMPTY = new Snapshot(new double[0], new double[0], new double[0], new float[0], new int[0], 0);
    }
}
