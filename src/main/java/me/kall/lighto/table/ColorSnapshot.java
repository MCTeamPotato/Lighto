package me.kall.lighto.table;

import it.unimi.dsi.fastutil.objects.Object2FloatMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.minecraft.world.level.block.Block;

/**
 * One published generation of the merged color table.
 *
 * <p>The maps are read-only after construction; the publisher hands over fresh maps.
 */
public record ColorSnapshot(Object2IntMap<Block> emitters,
                            Object2IntMap<Block> filters,
                            Object2FloatMap<Block> brightness) {
}
