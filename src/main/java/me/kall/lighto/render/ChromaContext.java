package me.kall.lighto.render;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.world.level.BlockAndTintGetter;

public final class ChromaContext {
    private static final ThreadLocal<int[]> QUAD = ThreadLocal.withInitial(() -> new int[]{Chroma.NEUTRAL});
    private static final ThreadLocal<IntArrayList> ENTITY = ThreadLocal.withInitial(IntArrayList::new);
    private static final ThreadLocal<FluidSample> FLUID = ThreadLocal.withInitial(FluidSample::new);

    private ChromaContext() {}

    public static void pushQuad(int tint) {
        QUAD.get()[0] = tint;
    }

    public static void clearQuad() {
        QUAD.get()[0] = Chroma.NEUTRAL;
    }

    public static int quadTint() {
        return QUAD.get()[0];
    }

    public static void pushEntity(int tint) {
        ENTITY.get().add(tint);
    }

    public static void popEntity() {
        IntArrayList stack = ENTITY.get();
        if (!stack.isEmpty()) {
            stack.removeInt(stack.size() - 1);
        }
    }

    public static int entityTint() {
        IntArrayList stack = ENTITY.get();
        return stack.isEmpty() ? Chroma.NEUTRAL : stack.getInt(stack.size() - 1);
    }

    /**
     * Starts one vanilla fluid block. The state is thread-local because chunk meshes are built on
     * worker threads and one {@code LiquidBlockRenderer} instance is shared by all of them.
     *
     * @param world the world slice or client level the fluid is being read from
     */
    public static void beginFluid(BlockAndTintGetter world) {
        FluidSample sample = FLUID.get();
        sample.world = world;
        sample.x = 0.0D;
        sample.y = 0.0D;
        sample.z = 0.0D;
        sample.tint = -1;
    }

    public static void fluidVertex(double x, double y, double z) {
        FluidSample sample = FLUID.get();
        sample.x = x;
        sample.y = y;
        sample.z = z;
    }

    public static int fluidTint() {
        FluidSample sample = FLUID.get();
        if (sample.tint == -1) {
            sample.tint = sample.world == null ? Chroma.NEUTRAL : ChromaSampler.at(sample.world, sample.x, sample.y, sample.z);
        }
        return sample.tint;
    }

    private static final class FluidSample {
        private BlockAndTintGetter world;
        private double x;
        private double y;
        private double z;
        private int tint = -1;
    }
}
