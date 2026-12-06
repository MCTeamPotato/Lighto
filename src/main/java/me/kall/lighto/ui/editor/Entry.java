package me.kall.lighto.ui.editor;

import me.kall.lighto.edit.LightColorRecord;
import net.minecraft.world.level.block.Block;

/**
 * One list row. The record is mutable so a color edit can refresh a single visible row without
 * rebuilding the list.
 */
final class Entry {
    final Block block;
    LightColorRecord record;

    Entry(Block block, LightColorRecord record) {
        this.block = block;
        this.record = record;
    }
}
