package me.kall.lighto.table;

import it.unimi.dsi.fastutil.objects.*;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Merges the resource-pack layer with the user layer (config file / editor) and publishes the
 * result into {@link ColorLightColors}.
 *
 * <p>Precedence, lowest to highest: built-in and resource packs, then the user table, then
 * {@link ColorLightColors#putEmitter}. {@code null} values in the user layer remove a block from
 * the lower layers; {@code "replace": true} discards the lower layers entirely.
 */
public final class LightColorTable {
    private static volatile LightColorLayer base = new LightColorLayer();
    private static volatile LightColorLayer user = new LightColorLayer();
    private static volatile @Nullable Supplier<LightColorLayer> liveUserSource;
    private static final List<Runnable> RELOADED_LISTENERS = new ArrayList<>();

    private LightColorTable() {}

    public static @NotNull LightColorLayer base() {
        return base;
    }

    public static @NotNull LightColorLayer user() {
        return user;
    }

    public static void setBase(@NotNull LightColorLayer layer) {
        base = layer;
        publish();
    }

    public static void setUser(@NotNull LightColorLayer layer) {
        user = layer;
        publish();
    }

    public static void setLayers(@NotNull LightColorLayer baseLayer, @NotNull LightColorLayer userLayer) {
        base = baseLayer;
        user = userLayer;
        publish();
    }

    /**
     * Re-reads {@code config/lighto/light_colors.json} and publishes the result.
     */
    public static void reloadUser() {
        setUser(LightColorStore.read(LightColorStore.configPath()));
    }

    public static void saveUser() {
        LightColorStore.write(LightColorStore.configPath(), user);
    }

    /**
     * Registers the source of the live editor's user layer, so a resource reload keeps unflushed
     * edits alive. Pass {@code null} to clear it.
     *
     * @param source the source, or {@code null}
     */
    public static void setLiveUserSource(@Nullable Supplier<LightColorLayer> source) {
        liveUserSource = source;
    }

    /**
     * @return the live editor's user layer, or {@code null} when no editor session is open
     */
    public static @Nullable LightColorLayer liveUserLayer() {
        Supplier<LightColorLayer> source = liveUserSource;
        return source == null ? null : source.get();
    }

    /**
     * Registers a callback invoked after a resource reload published a new table.
     *
     * @param listener the listener
     */
    public static void addReloadedListener(@NotNull Runnable listener) {
        RELOADED_LISTENERS.add(listener);
    }

    /**
     * Notifies every reloaded listener. Called by {@link LightColorReloadListener} after publishing.
     */
    public static void notifyReloaded() {
        for (Runnable listener : List.copyOf(RELOADED_LISTENERS)) {
            listener.run();
        }
    }

    /**
     * The flattened result of merging both layers. The editor renders from this so the list matches
     * what the light engine is currently using, without publishing a half-edited table.
     */
    public record Merged(Object2IntMap<Block> emitters,
                         Object2IntMap<Block> filters,
                         Object2FloatMap<Block> brightness) {}

    public static @NotNull Merged merge(@NotNull LightColorLayer base, @NotNull LightColorLayer user) {
        Object2IntOpenHashMap<Block> emitters = new Object2IntOpenHashMap<>();
        Object2FloatOpenHashMap<Block> brightness = new Object2FloatOpenHashMap<>();
        Object2IntOpenHashMap<Block> filters = new Object2IntOpenHashMap<>();

        emitters.defaultReturnValue(-1);
        brightness.defaultReturnValue(LightColorEntry.DEFAULT_BRIGHTNESS);
        filters.defaultReturnValue(-1);

        if (!user.replace()) {
            applyTags(base, emitters, filters, brightness);
            applyBlocks(base, emitters, filters, brightness);
        }

        // Whole-tag removals are the least specific user operation.
        for (TagKey<Block> tag : user.removedEmitterTags()) {
            for (Block block : LightColorStore.tagBlocks(tag)) {
                emitters.removeInt(block);
                brightness.removeFloat(block);
            }
        }
        for (TagKey<Block> tag : user.removedFilterTags()) {
            for (Block block : LightColorStore.tagBlocks(tag)) {
                filters.removeInt(block);
            }
        }

        // Tag entries beat the lower layer but lose against explicit entries below.
        applyTags(user, emitters, filters, brightness);

        // Explicit removals and entries are the most specific user operations.
        for (Block block : user.removedEmitters()) {
            emitters.removeInt(block);
            brightness.removeFloat(block);
        }
        for (Block block : user.removedFilters()) {
            filters.removeInt(block);
        }
        applyBlocks(user, emitters, filters, brightness);

        return new Merged(emitters, filters, brightness);
    }

    private static void applyTags(@NotNull LightColorLayer layer,
                                  @NotNull Object2IntOpenHashMap<Block> emitters,
                                  @NotNull Object2IntOpenHashMap<Block> filters,
                                  @NotNull Object2FloatOpenHashMap<Block> brightness) {
        for (var entry : layer.emitterTags().entrySet()) {
            for (Block block : LightColorStore.tagBlocks(entry.getKey())) {
                emitters.put(block, entry.getValue().rgb());
                brightness.put(block, entry.getValue().brightness());
            }
        }
        for (var entry : layer.filterTags().entrySet()) {
            for (Block block : LightColorStore.tagBlocks(entry.getKey())) {
                filters.put(block, entry.getValue().rgb());
            }
        }
    }

    private static void applyBlocks(@NotNull LightColorLayer layer,
                                    @NotNull Object2IntOpenHashMap<Block> emitters,
                                    @NotNull Object2IntOpenHashMap<Block> filters,
                                    @NotNull Object2FloatOpenHashMap<Block> brightness) {
        for (var entry : layer.emitters().entrySet()) {
            emitters.put(entry.getKey(), entry.getValue().rgb());
            brightness.put(entry.getKey(), entry.getValue().brightness());
        }
        for (var entry : layer.filters().entrySet()) {
            filters.put(entry.getKey(), entry.getValue().rgb());
        }
    }

    /**
     * Re-publishes the merged table without changing either layer. Needed after the client receives
     * block tags, because tag entries are expanded at merge time.
     */
    public static void republish() {
        publish();
    }

    /**
     * Every block whose emitter color, spread or filter color differs between two merged tables,
     * including blocks added to and removed from either role.
     *
     * <p>Used by the live editor to turn a table edit into a small set of block types that need
     * their light recomputed, instead of rescanning the whole render distance.
     */
    public static @NotNull ObjectSet<Block> changedBlocks(@NotNull Merged before, @NotNull Merged after) {
        ObjectOpenHashSet<Block> changed = new ObjectOpenHashSet<>();

        for (Block block : before.emitters().keySet()) {
            if (different(before, after, block)) changed.add(block);
        }
        for (Block block : after.emitters().keySet()) {
            if (different(before, after, block)) changed.add(block);
        }
        for (Block block : before.filters().keySet()) {
            if (different(before, after, block)) changed.add(block);
        }
        for (Block block : after.filters().keySet()) {
            if (different(before, after, block)) changed.add(block);
        }

        return changed;
    }

    private static boolean different(@NotNull Merged before, @NotNull Merged after, @NotNull Block block) {
        if (emitterRgb(before, block) != emitterRgb(after, block)) return true;
        if (filterRgb(before, block) != filterRgb(after, block)) return true;
        return Float.compare(brightness(before, block), brightness(after, block)) != 0;
    }

    private static int emitterRgb(@NotNull Merged merged, @NotNull Block block) {
        return merged.emitters().containsKey(block) ? merged.emitters().getInt(block) : -1;
    }

    private static int filterRgb(@NotNull Merged merged, @NotNull Block block) {
        return merged.filters().containsKey(block) ? merged.filters().getInt(block) : -1;
    }

    private static float brightness(@NotNull Merged merged, @NotNull Block block) {
        return merged.brightness().containsKey(block)
                ? merged.brightness().getFloat(block)
                : LightColorEntry.DEFAULT_BRIGHTNESS;
    }

    private static void publish() {
        Merged merged = merge(base, user);
        ColorLightColors.swap(merged.emitters(), merged.filters(), merged.brightness());
    }
}
