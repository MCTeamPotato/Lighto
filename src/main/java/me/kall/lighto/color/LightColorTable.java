package me.kall.lighto.color;

import it.unimi.dsi.fastutil.objects.Object2FloatMap;
import it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import me.kall.lighto.editor.LightColorRecord;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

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
    private static final LightColorLayer EMPTY = new LightColorLayer();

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

    /**
     * Describes one block using the currently published layers.
     *
     * @param block the block
     * @return the record
     */
    public static @NotNull LightColorRecord describe(@NotNull Block block) {
        LightColorLayer baseLayer = base;
        LightColorLayer userLayer = user;
        Merged merged = merge(baseLayer, userLayer);
        Merged baseOnly = merge(baseLayer, EMPTY);
        return build(block, merged, baseOnly, changedBlocks(baseOnly, merged), userLayer);
    }

    /**
     * Describes every registered block that is interesting to the editor: lights, filters, masked
     * blocks and blocks with an explicit user entry. Blocks that are plain and unconfigured are
     * skipped so a screen with a few hundred rows stays cheap.
     *
     * @return the records, in registry order
     */
    public static @NotNull List<LightColorRecord> describeAll() {
        LightColorLayer baseLayer = base;
        LightColorLayer userLayer = user;
        Merged merged = merge(baseLayer, userLayer);
        Merged baseOnly = merge(baseLayer, EMPTY);
        ObjectSet<Block> changed = changedBlocks(baseOnly, merged);

        List<LightColorRecord> records = new ArrayList<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            LightColorRecord record = build(block, merged, baseOnly, changed, userLayer);
            if (record.emission() > 0 || record.hasEmitter() || record.hasFilter()
                    || record.emitterMasked() || record.filterMasked()
                    || userLayer.emitters().containsKey(block) || userLayer.filters().containsKey(block)) {
                records.add(record);
            }
        }
        return records;
    }

    private static @NotNull LightColorRecord build(@NotNull Block block,
                                                   @NotNull Merged merged,
                                                   @NotNull Merged baseOnly,
                                                   @NotNull ObjectSet<Block> changed,
                                                   @NotNull LightColorLayer userLayer) {
        boolean apiEmitter = ColorLightColors.isEmitterApiControlled(block);
        boolean apiFilter = ColorLightColors.isFilterApiControlled(block);

        int emitterRgb = ColorLightColors.emitterColor(block);
        int filterRgb = ColorLightColors.filterColor(block);
        float spread = merged.brightness().containsKey(block)
                ? merged.brightness().getFloat(block)
                : LightColorEntry.DEFAULT_BRIGHTNESS;

        boolean emitterMasked = userLayer.removedEmitters().contains(block);
        boolean filterMasked = userLayer.removedFilters().contains(block);

        LightColorRecord.Source emitterSource = emitterRgb < 0
                ? LightColorRecord.Source.BASE
                : apiEmitter ? LightColorRecord.Source.API : sourceOf(userLayer, true, block);
        LightColorRecord.Source filterSource = filterRgb < 0
                ? LightColorRecord.Source.BASE
                : apiFilter ? LightColorRecord.Source.API : sourceOf(userLayer, false, block);

        LightColorRecord.State state;
        if (apiEmitter || apiFilter) {
            state = LightColorRecord.State.API_LOCKED;
        } else if (emitterRgb < 0 && filterRgb < 0) {
            state = emitterMasked || filterMasked ? LightColorRecord.State.MASKED : LightColorRecord.State.DEFAULT;
        } else if (!baseOnly.emitters().containsKey(block) && !baseOnly.filters().containsKey(block)) {
            state = LightColorRecord.State.ADDED;
        } else if (changed.contains(block)) {
            state = LightColorRecord.State.MODIFIED;
        } else {
            state = LightColorRecord.State.DEFAULT;
        }

        return new LightColorRecord(block, block.defaultBlockState().getLightEmission(),
                emitterRgb, spread, emitterSource, emitterMasked, apiEmitter,
                filterRgb, filterSource, filterMasked, apiFilter, state);
    }

    private static @NotNull LightColorRecord.Source sourceOf(@NotNull LightColorLayer userLayer,
                                                             boolean emitter,
                                                             @NotNull Block block) {
        if (emitter ? userLayer.emitters().containsKey(block) : userLayer.filters().containsKey(block)) {
            return LightColorRecord.Source.USER;
        }

        var tags = emitter ? userLayer.emitterTags() : userLayer.filterTags();
        for (TagKey<Block> tag : tags.keySet()) {
            if (LightColorStore.tagBlocks(tag).contains(block)) return LightColorRecord.Source.TAG;
        }
        return LightColorRecord.Source.BASE;
    }

    private static void publish() {
        Merged merged = merge(base, user);
        ColorLightColors.swap(merged.emitters(), merged.filters(), merged.brightness());
    }
}
