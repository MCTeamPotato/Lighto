package me.kall.lighto.compat.cheaplighting;

import it.unimi.dsi.fastutil.longs.LongConsumer;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.kall.lighto.render.DynamicChroma;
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
    public static final int NEUTRAL = DynamicLightMath.NEUTRAL;

    private static final Object DIRTY_LOCK = new Object();
    private static final LongOpenHashSet DIRTY_SECTIONS = new LongOpenHashSet();

    private static volatile DynamicLightSnapshot.Snapshot snapshot = DynamicLightSnapshot.Snapshot.EMPTY;

    private static final DynamicChroma.Source SOURCE = new DynamicChroma.Source() {
        @Override
        public int sample(double x, double y, double z, int packed) {
            return DynamicLights.sample(x, y, z, packed);
        }

        @Override
        public void drainDirty(LongConsumer sink) {
            DynamicLights.drainDirty(sink);
        }

        @Override
        public void clear() {
            DynamicLights.clear();
        }

        @Override
        public void reset() {
            DynamicLights.reset();
        }

        @Override
        public int count() {
            return DynamicLights.count();
        }
    };

    private DynamicLights() {}

    public static DynamicChroma.Source source() {
        return SOURCE;
    }

    /**
     * 由 mixin 在 CheapLighting 更新完光源列表后调用。参数都是原始数组，不引用 mod 类型。
     */
    public static void publish(double[] xs, double[] ys, double[] zs, float[] levels, int[] colors, int count) {
        DynamicLightSnapshot.Snapshot previous = snapshot;
        DynamicLightSnapshot.Snapshot next = count == 0
                ? DynamicLightSnapshot.Snapshot.EMPTY
                : new DynamicLightSnapshot.Snapshot(xs, ys, zs, levels, colors, count);
        if (DynamicLightSnapshot.equivalent(previous, next)) return;

        // 旧位置也要重建：光离开的地方得把颜色擦掉。
        markSections(previous);
        markSections(next);
        snapshot = next;
    }

    /**
     * 动态光源被整体关掉时调用：把旧光源覆盖过的 section 排进重建，颜色才会跟着消失。
     */
    public static void clear() {
        DynamicLightSnapshot.Snapshot previous = snapshot;
        if (previous.count() == 0) return;

        markSections(previous);
        snapshot = DynamicLightSnapshot.Snapshot.EMPTY;
    }

    /**
     * 丢掉快照且不做任何重建排队。只用于换世界：那些 section 已经不在了。
     */
    public static void reset() {
        snapshot = DynamicLightSnapshot.Snapshot.EMPTY;
        synchronized (DIRTY_LOCK) {
            DIRTY_SECTIONS.clear();
        }
    }

    public static int count() {
        return snapshot.count();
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

    private static void markSections(@NotNull DynamicLightSnapshot.Snapshot snapshot) {
        if (snapshot.count() == 0) return;

        synchronized (DIRTY_LOCK) {
            for (int i = 0; i < snapshot.count(); i++) {
                int minX = Mth.floor(snapshot.xs()[i] - DynamicLightMath.RADIUS) >> 4;
                int minY = Mth.floor(snapshot.ys()[i] - DynamicLightMath.RADIUS) >> 4;
                int minZ = Mth.floor(snapshot.zs()[i] - DynamicLightMath.RADIUS) >> 4;
                int maxX = Mth.floor(snapshot.xs()[i] + DynamicLightMath.RADIUS) >> 4;
                int maxY = Mth.floor(snapshot.ys()[i] + DynamicLightMath.RADIUS) >> 4;
                int maxZ = Mth.floor(snapshot.zs()[i] + DynamicLightMath.RADIUS) >> 4;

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

    /**
     * 把动态光源的色度混进静态色度。返回 0..31 的 5bit 打包值。
     */
    public static int sample(double x, double y, double z, int packed) {
        return DynamicLightMath.sample(snapshot, x, y, z, packed);
    }
}
