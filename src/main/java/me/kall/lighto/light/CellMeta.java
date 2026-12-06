package me.kall.lighto.light;

import me.kall.lighto.table.ColorLightColors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * Per-cell metadata: light-blocking level and whether the cell is a coloured filter.
 */
final class CellMeta {
    /**
     * Set in {@link ColorChunk#meta} for a cell whose block is a coloured filter. The hue itself
     * is not cached there: a filter is rare enough that looking it up when the light actually
     * crosses the cell costs less than widening the per-section meta array.
     */
    static final int META_FILTER = 0x10;

    private final Level level;
    private final LightField field;
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

    CellMeta(Level level, LightField field) {
        this.level = level;
        this.field = field;
    }

    int meta(@Nullable ColorChunk chunk, int index, int x, int y, int z) {
        if (chunk == null) return this.computeMeta(x, y, z);

        int meta = chunk.meta[index] & 0xFFFF;
        if (meta != 0) return meta;

        meta = this.computeMeta(x, y, z);
        chunk.meta[index] = (short) meta;
        return meta;
    }

    int computeMeta(int x, int y, int z) {
        BlockState state = this.level.getBlockState(this.cursor.set(x, y, z));
        int lightBlock = state.getLightBlock(this.level, this.cursor);
        int meta = 0x8000 | lightBlock & 15;

        if (ColorLightColors.filterColor(state.getBlock()) >= 0) meta |= META_FILTER;
        return meta;
    }

    void invalidate(int x, int y, int z) {
        ColorChunk chunk = this.field.chunk(SectionPos.asLong(x >> 4, y >> 4, z >> 4));
        if (chunk != null) chunk.meta[ColorChunk.index(x, y, z)] = 0;
    }
}
