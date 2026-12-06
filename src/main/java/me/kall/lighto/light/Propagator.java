package me.kall.lighto.light;

import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import me.kall.lighto.table.ColorLightColors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The increase/decrease light waves.
 */
final class Propagator {
    private static final Direction[] DIRECTIONS = Direction.values();

    private final Level level;
    private final LightField field;
    private final CellMeta cellMeta;

    private final LongArrayFIFOQueue increases = new LongArrayFIFOQueue();
    private final LongArrayFIFOQueue decreases = new LongArrayFIFOQueue();
    private final IntArrayFIFOQueue decreaseLevels = new IntArrayFIFOQueue();

    /**
     * Cells whose level the last decrease wave touched. The wave cannot tell which emitter a
     * channel came from, so it zeroes a channel whenever it is dimmer than the removed source —
     * including channels another emitter still supplies. Every emitter inside the wave has to be
     * seeded again afterwards or its own colour stays lost.
     *
     * <p>A list, not a set: a chunk unload can push tens of thousands of cells through here, and
     * {@code LongOpenHashSet} pays for its peak capacity on every {@code clear()} and every
     * iteration even after the wave has shrunk. The cells of one wave are unique anyway (a wave
     * zeroes a channel once), and {@link Seeder#seed} merges instead of overwriting, so a repeat
     * would only cost a re-read, never a wrong level.
     */
    private final LongArrayList decreased = new LongArrayList();

    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

    Propagator(Level level, LightField field, CellMeta cellMeta) {
        this.level = level;
        this.field = field;
        this.cellMeta = cellMeta;
    }

    void enqueueIncrease(long key) {
        this.increases.enqueue(key);
    }

    void enqueueDecrease(long key, int packed) {
        this.decreases.enqueue(key);
        this.decreaseLevels.enqueue(packed);
    }

    LongArrayList decreased() {
        return this.decreased;
    }

    void processIncrease() {
        while (!this.increases.isEmpty()) {
            long key = this.increases.dequeueLong();
            int packed = this.field.getPacked(key);
            if (packed == 0) continue;

            int x = BlockPos.getX(key);
            int y = BlockPos.getY(key);
            int z = BlockPos.getZ(key);

            for (Direction dir : DIRECTIONS) {
                int nx = x + dir.getStepX();
                int ny = y + dir.getStepY();
                int nz = z + dir.getStepZ();

                if (!this.level.isLoaded(this.cursor.set(nx, ny, nz))) continue;

                // One section lookup serves both the meta cache and the level read; doing them
                // separately doubled the hash traffic on the hottest loop in the mod.
                long sectionKey = SectionPos.asLong(nx >> 4, ny >> 4, nz >> 4);
                ColorChunk chunk = this.field.chunk(sectionKey);
                int index = ColorChunk.index(nx, ny, nz);

                int meta = this.cellMeta.meta(chunk, index, nx, ny, nz);
                int lightBlock = meta & 15;
                if (lightBlock == 15) continue;

                int base = Math.max(ColorChunk.STEP, lightBlock * ColorChunk.STEP);
                int r = ColorChunk.red(packed) - base;
                int g = ColorChunk.green(packed) - base;
                int b = ColorChunk.blue(packed) - base;

                if (r <= 0 && g <= 0 && b <= 0) continue;

                if ((meta & CellMeta.META_FILTER) != 0) {
                    BlockState state = this.level.getBlockState(this.cursor.set(nx, ny, nz));
                    int tinted = FilterTint.tint(r, g, b, ColorLightColors.filterColor(state.getBlock()));
                    if (tinted >= 0) {
                        r = ColorChunk.red(tinted);
                        g = ColorChunk.green(tinted);
                        b = ColorChunk.blue(tinted);
                    }
                }

                int current = chunk == null ? 0 : chunk.levels[index] & ColorChunk.PACKED_MASK;
                int merged = ColorChunk.pack(
                        Math.max(ColorChunk.red(current), Math.max(r, 0)),
                        Math.max(ColorChunk.green(current), Math.max(g, 0)),
                        Math.max(ColorChunk.blue(current), Math.max(b, 0)));

                if (merged != current) {
                    if (chunk == null) this.field.setPacked(nx, ny, nz, merged);
                    else this.field.setPacked(chunk, sectionKey, index, merged);
                    this.increases.enqueue(BlockPos.asLong(nx, ny, nz));
                }
            }
        }
    }

    void processDecrease() {
        while (!this.decreases.isEmpty()) {
            long key = this.decreases.dequeueLong();
            int old = this.decreaseLevels.dequeueInt();

            int x = BlockPos.getX(key);
            int y = BlockPos.getY(key);
            int z = BlockPos.getZ(key);

            for (Direction dir : DIRECTIONS) {
                int nx = x + dir.getStepX();
                int ny = y + dir.getStepY();
                int nz = z + dir.getStepZ();

                long sectionKey = SectionPos.asLong(nx >> 4, ny >> 4, nz >> 4);
                ColorChunk chunk = this.field.chunk(sectionKey);
                if (chunk == null) continue;

                int index = ColorChunk.index(nx, ny, nz);
                int current = chunk.levels[index] & ColorChunk.PACKED_MASK;
                if (current == 0) continue;

                int r = ColorChunk.red(current);
                int g = ColorChunk.green(current);
                int b = ColorChunk.blue(current);
                boolean removed = false;

                if (r != 0 && r < ColorChunk.red(old)) {
                    r = 0;
                    removed = true;
                }
                if (g != 0 && g < ColorChunk.green(old)) {
                    g = 0;
                    removed = true;
                }
                if (b != 0 && b < ColorChunk.blue(old)) {
                    b = 0;
                    removed = true;
                }

                if (removed) {
                    this.field.setPacked(chunk, sectionKey, index, ColorChunk.pack(r, g, b));
                    this.decreased.add(BlockPos.asLong(nx, ny, nz));
                    this.decreases.enqueue(BlockPos.asLong(nx, ny, nz));
                    this.decreaseLevels.enqueue(current);
                } else {
                    this.increases.enqueue(BlockPos.asLong(nx, ny, nz));
                }
            }
        }
    }

    void clear() {
        this.increases.clear();
        this.decreases.clear();
        this.decreaseLevels.clear();
    }
}
