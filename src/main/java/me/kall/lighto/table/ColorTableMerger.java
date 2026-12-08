package me.kall.lighto.table;

import it.unimi.dsi.fastutil.objects.Object2FloatMap;
import it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import me.kall.lighto.table.io.TagExpander;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;

/**
 * Merges the resource-pack layer with the user layer, and diffs two merged tables.
 */
public final class ColorTableMerger {
    private ColorTableMerger() {}

    /**
     * The flattened result of merging both layers. The editor renders from this so the list matches
     * what the light engine is currently using, without publishing a half-edited table.
     */
    public record Merged(Object2IntMap<Block> emitters,
                         Object2IntMap<Block> filters,
                         Object2FloatMap<Block> brightness) {}

    public static @NotNull Merged merge(@NotNull LightColorLayer base, @NotNull LightColorLayer user) {
        ObjectOpenHashSet<Block> removed = new ObjectOpenHashSet<>();
        Merged merged = mergeLayers(base, user, removed);

        Object2IntMap<Block> derived = LightColorTable.derived();
        if (derived.isEmpty() || user.replace()) return merged;

        // Derived colors sit below every layer, and a block the user removed stays removed.
        for (Object2IntMap.Entry<Block> entry : derived.object2IntEntrySet()) {
            Block block = entry.getKey();
            if (removed.contains(block) || merged.emitters().containsKey(block)) continue;
            merged.emitters().put(block, entry.getIntValue());
        }
        return merged;
    }

    /**
     * Merges the two layers without the derived colors, so the reload thread can tell which blocks
     * still need one.
     *
     * @param base the resource-pack layer
     * @param user the user layer
     * @return the flattened layers
     */
    public static @NotNull Merged mergeLayers(@NotNull LightColorLayer base, @NotNull LightColorLayer user) {
        return mergeLayers(base, user, new ObjectOpenHashSet<>());
    }

    private static @NotNull Merged mergeLayers(@NotNull LightColorLayer base, @NotNull LightColorLayer user, @NotNull ObjectOpenHashSet<Block> removed) {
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
            for (Block block : TagExpander.tagBlocks(tag)) {
                emitters.removeInt(block);
                brightness.removeFloat(block);
                removed.add(block);
            }
        }
        for (TagKey<Block> tag : user.removedFilterTags()) {
            for (Block block : TagExpander.tagBlocks(tag)) {
                filters.removeInt(block);
            }
        }

        // Tag entries beat the lower layer but lose against explicit entries below.
        applyTags(user, emitters, filters, brightness);

        // Explicit removals and entries are the most specific user operations.
        for (Block block : user.removedEmitters()) {
            emitters.removeInt(block);
            brightness.removeFloat(block);
            removed.add(block);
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
            for (Block block : TagExpander.tagBlocks(entry.getKey())) {
                emitters.put(block, entry.getValue().rgb());
                brightness.put(block, entry.getValue().brightness());
            }
        }
        for (var entry : layer.filterTags().entrySet()) {
            for (Block block : TagExpander.tagBlocks(entry.getKey())) {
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
}
