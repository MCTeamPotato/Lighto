package me.kall.lighto.color;

import it.unimi.dsi.fastutil.objects.Object2FloatMap;
import it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The table the light engine queries. Published by {@link LightColorTable}.
 */
public final class ColorLightColors {
    public static final int NEUTRAL = 0xFFFFFF;

    private static volatile Object2IntMap<Block> emitters = new Object2IntOpenHashMap<>();
    private static volatile Object2IntMap<Block> filters = new Object2IntOpenHashMap<>();
    private static volatile Object2FloatMap<Block> brightness = new Object2FloatOpenHashMap<>();

    private static final Object2IntMap<Block> API_EMITTERS = new Object2IntOpenHashMap<>();
    private static final Object2IntMap<Block> API_FILTERS = new Object2IntOpenHashMap<>();

    private ColorLightColors() {}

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
        int color = API_EMITTERS.getOrDefault(block, -1);
        if (color != -1) return color;

        return emitters.getOrDefault(block, -1);
    }

    /**
     * Returns the filter hue of a block, including API registrations.
     *
     * @param block the block
     * @return the hue, or {@code -1} when the block is not a filter
     */
    public static int filterColor(@NotNull Block block) {
        int color = API_FILTERS.getOrDefault(block, -1);
        if (color != -1) return color;

        return filters.getOrDefault(block, -1);
    }

    /**
     * Returns whether another mod registered the emitter color of this block.
     *
     * @param block the block
     * @return {@code true} when the editor cannot override the emitter role
     */
    public static boolean isEmitterApiControlled(@NotNull Block block) {
        return API_EMITTERS.containsKey(block);
    }

    /**
     * Returns whether another mod registered the filter color of this block.
     *
     * @param block the block
     * @return {@code true} when the editor cannot override the filter role
     */
    public static boolean isFilterApiControlled(@NotNull Block block) {
        return API_FILTERS.containsKey(block);
    }

    /**
     * Multiplier applied to the seed level of every channel. Never {@code 0} for registered blocks.
     */
    public static float brightness(@NotNull BlockState state) {
        return brightness.getOrDefault(state.getBlock(), LightColorEntry.DEFAULT_BRIGHTNESS);
    }

    public static void putEmitter(@NotNull Block block, int rgb) {
        API_EMITTERS.put(block, rgb & 0xFFFFFF);
    }

    public static void putFilter(@NotNull Block block, int rgb) {
        API_FILTERS.put(block, rgb & 0xFFFFFF);
    }

    static void swap(@NotNull Object2IntMap<Block> newEmitters,
                     @NotNull Object2IntMap<Block> newFilters,
                     @NotNull Object2FloatMap<Block> newBrightness) {
        emitters = newEmitters;
        filters = newFilters;
        brightness = newBrightness;
    }

    public static @NotNull Object2IntMap<Block> emitters() {
        return emitters;
    }

    public static @NotNull Object2IntMap<Block> filters() {
        return filters;
    }

    public static @NotNull Object2FloatMap<Block> brightness() {
        return brightness;
    }

    public static @Nullable Block byId(@NotNull String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        if (location == null) return null;
        return ForgeRegistries.BLOCKS.getValue(location);
    }

    public static @NotNull String idOf(@NotNull Block block) {
        ResourceLocation key = ForgeRegistries.BLOCKS.getKey(block);
        return key == null ? "minecraft:air" : key.toString();
    }

    public static int parse(@NotNull String hex) {
        String value = hex.startsWith("#") ? hex.substring(1) : hex;
        if (value.length() > 6) value = value.substring(value.length() - 6);

        try {
            return Integer.parseInt(value, 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            return NEUTRAL;
        }
    }

    public static @NotNull String format(int rgb) {
        return String.format("#%06x", rgb & 0xFFFFFF);
    }
}
