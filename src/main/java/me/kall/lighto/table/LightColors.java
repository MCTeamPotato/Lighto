package me.kall.lighto.table;

import it.unimi.dsi.fastutil.objects.Object2FloatMap;
import it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.NotNull;

/**
 * The table the light engine queries. Published by {@link LightColorTable}.
 *
 * <p>One volatile {@link ColorSnapshot} replaces the old three separate volatile maps, so a reader
 * can never observe an emitter from one merge and a filter from another.
 */
public final class LightColors {
    public static final int NEUTRAL = 0xFFFFFF;

    private static volatile ColorSnapshot snapshot = new ColorSnapshot(
            new Object2IntOpenHashMap<>(),
            new Object2IntOpenHashMap<>(),
            new Object2FloatOpenHashMap<>());

    /**
     * Registrations from other mods. Written only during mod initialization; copy-on-write so the
     * mesh thread can read them without locking.
     */
    private static volatile Object2IntMap<Block> apiEmitters = new Object2IntOpenHashMap<>();
    private static volatile Object2IntMap<Block> apiFilters = new Object2IntOpenHashMap<>();

    private LightColors() {}

    /**
     * @return the RGB hue of this block, or {@code -1} when it is not registered
     */
    public static int get(@NotNull BlockState state) {
        return emitterColor(state.getBlock());
    }

    /**
     * Returns the emitter hue of a block, including API registrations.
     *
     * @param block the block
     * @return the hue, or {@code -1} when the block is not an emitter
     */
    public static int emitterColor(@NotNull Block block) {
        int color = apiEmitters.getOrDefault(block, -1);
        if (color != -1) return color;

        return snapshot.emitters().getOrDefault(block, -1);
    }

    /**
     * Returns the filter hue of a block, including API registrations.
     *
     * @param block the block
     * @return the hue, or {@code -1} when the block is not a filter
     */
    public static int filterColor(@NotNull Block block) {
        int color = apiFilters.getOrDefault(block, -1);
        if (color != -1) return color;

        return snapshot.filters().getOrDefault(block, -1);
    }

    /**
     * Returns whether another mod registered the emitter color of this block.
     *
     * @param block the block
     * @return {@code true} when the editor cannot override the emitter role
     */
    public static boolean isEmitterApiControlled(@NotNull Block block) {
        return apiEmitters.containsKey(block);
    }

    /**
     * Returns whether another mod registered the filter color of this block.
     *
     * @param block the block
     * @return {@code true} when the editor cannot override the filter role
     */
    public static boolean isFilterApiControlled(@NotNull Block block) {
        return apiFilters.containsKey(block);
    }

    /**
     * Multiplier applied to the seed level of every channel. Never {@code 0} for registered blocks.
     */
    public static float brightness(@NotNull BlockState state) {
        return snapshot.brightness().getOrDefault(state.getBlock(), LightColorEntry.DEFAULT_BRIGHTNESS);
    }

    /**
     * Publishes a new merged generation in one atomic write.
     *
     * @param next the new snapshot
     */
    public static void publish(@NotNull ColorSnapshot next) {
        snapshot = next;
    }

    public static void putApiEmitter(@NotNull Block block, int rgb) {
        Object2IntOpenHashMap<Block> copy = new Object2IntOpenHashMap<>(apiEmitters);
        copy.put(block, rgb & 0xFFFFFF);
        apiEmitters = copy;
    }

    public static void putApiFilter(@NotNull Block block, int rgb) {
        Object2IntOpenHashMap<Block> copy = new Object2IntOpenHashMap<>(apiFilters);
        copy.put(block, rgb & 0xFFFFFF);
        apiFilters = copy;
    }

    public static @NotNull Object2IntMap<Block> emitters() {
        return snapshot.emitters();
    }

    public static @NotNull Object2IntMap<Block> filters() {
        return snapshot.filters();
    }

    public static @NotNull Object2FloatMap<Block> brightness() {
        return snapshot.brightness();
    }
}
