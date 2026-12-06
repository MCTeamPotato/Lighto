package me.kall.lighto.edit;

import me.kall.lighto.table.ColorTableMerger;
import me.kall.lighto.table.io.TagExpander;
import me.kall.lighto.table.LightColors;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import me.kall.lighto.table.LightColorEntry;
import me.kall.lighto.table.LightColorLayer;
import me.kall.lighto.table.LightColorTable;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.registries.ForgeRegistries;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds {@link LightColorRecord}s from the currently published color table.
 *
 * <p>This lives in the edit layer so the table package does not depend on editor types.
 */
public final class LightColorRecordFactory {
    private LightColorRecordFactory() {}

    /**
     * Describes one block using the currently published layers.
     *
     * @param block the block
     * @return the record
     */
    public static @NotNull LightColorRecord describe(@NotNull Block block) {
        LightColorLayer baseLayer = LightColorTable.base();
        LightColorLayer userLayer = LightColorTable.user();
        ColorTableMerger.Merged merged = ColorTableMerger.merge(baseLayer, userLayer);
        ColorTableMerger.Merged baseOnly = ColorTableMerger.merge(baseLayer, new LightColorLayer());
        return build(block, merged, baseOnly, ColorTableMerger.changedBlocks(baseOnly, merged), userLayer);
    }

    /**
     * Describes every registered block that is interesting to the editor: lights, filters, masked
     * blocks and blocks with an explicit user entry. Blocks that are plain and unconfigured are
     * skipped so a screen with a few hundred rows stays cheap.
     *
     * @return the records, in registry order
     */
    public static @NotNull List<LightColorRecord> describeAll() {
        LightColorLayer baseLayer = LightColorTable.base();
        LightColorLayer userLayer = LightColorTable.user();
        ColorTableMerger.Merged merged = ColorTableMerger.merge(baseLayer, userLayer);
        ColorTableMerger.Merged baseOnly = ColorTableMerger.merge(baseLayer, new LightColorLayer());
        ObjectSet<Block> changed = ColorTableMerger.changedBlocks(baseOnly, merged);

        List<LightColorRecord> records = new ArrayList<>();
        for (Block block : ForgeRegistries.BLOCKS.getValues()) {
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
                                                   @NotNull ColorTableMerger.Merged merged,
                                                   @NotNull ColorTableMerger.Merged baseOnly,
                                                   @NotNull ObjectSet<Block> changed,
                                                   @NotNull LightColorLayer userLayer) {
        boolean apiEmitter = LightColors.isEmitterApiControlled(block);
        boolean apiFilter = LightColors.isFilterApiControlled(block);

        int emitterRgb = LightColors.emitterColor(block);
        int filterRgb = LightColors.filterColor(block);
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
            if (TagExpander.tagBlocks(tag).contains(block)) return LightColorRecord.Source.TAG;
        }
        return LightColorRecord.Source.BASE;
    }
}
