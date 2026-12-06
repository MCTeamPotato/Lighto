package me.kall.lighto.light;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongCollection;
import it.unimi.dsi.fastutil.longs.LongConsumer;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;

/**
 * The coloured light field of one client level.
 *
 * <p>The engine only orchestrates: {@link LightField} owns the section data, {@link CellMeta} the
 * per-cell metadata, {@link Propagator} the waves, {@link Seeder} the emitters and
 * {@link SectionBorders} the face iteration.
 */
public final class ColorLightEngine {
    private static final Direction[] DIRECTIONS = Direction.values();

    private final Level level;
    private final LightField field = new LightField();
    private final CellMeta cellMeta;
    private final Propagator propagator;
    private final Seeder seeder;
    private final LongArrayList scratch = new LongArrayList(1);
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final SectionBorders.VoxelVisitor propagateVisitor;
    private final SectionBorders.VoxelVisitor repairVisitor;

    public ColorLightEngine(Level level) {
        this.level = level;
        this.cellMeta = new CellMeta(level, this.field);
        this.propagator = new Propagator(level, this.field, this.cellMeta);
        this.seeder = new Seeder(level, this.field, this.propagator);
        this.propagateVisitor = (x, y, z) -> {
            if (this.field.getPacked(x, y, z) != 0) this.propagator.enqueueIncrease(BlockPos.asLong(x, y, z));
        };
        this.repairVisitor = (x, y, z) -> {
            int packed = this.field.getPacked(x, y, z);
            if (packed == 0) return;

            this.field.setPacked(x, y, z, 0);
            this.propagator.decreased().add(BlockPos.asLong(x, y, z));
            this.propagator.enqueueDecrease(BlockPos.asLong(x, y, z), packed);
        };
    }

    public Level level() {
        return this.level;
    }

    public void onSectionLoaded(int sectionX, int sectionY, int sectionZ, boolean hasEmitters) {
        if (hasEmitters) this.seeder.seedSection(sectionX, sectionY, sectionZ);

        this.enqueueNeighbourBorders(sectionX, sectionY, sectionZ);
        this.propagator.processIncrease();
    }

    /**
     * Unloads every section of one chunk column and hands the sections that need a cleanup to the
     * caller.
     *
     * <p>The column leaves the storage right away — a section that is gone must not tint anything
     * — and its sections are dropped together, so a wave between two of them would only rewrite
     * cells that are about to be thrown away while still crawling through the whole lit volume of
     * the column. With the whole column gone those faces are no-ops, and a wave that does matter
     * stops at the border where the section that stays loaded begins.
     *
     * @param sectionX the chunk's section x
     * @param minY     the lowest section index of the level
     * @param maxY     the highest section index of the level, exclusive
     * @param sectionZ the chunk's section z
     * @param repairs  receives the key of every dropped section that has neighbours to clean;
     *                 the caller decides when the waves run
     */
    public void onColumnUnloaded(int sectionX, int minY, int maxY, int sectionZ, @NotNull LongConsumer repairs) {
        for (int sectionY = minY; sectionY < maxY; sectionY++) {
            long key = SectionPos.asLong(sectionX, sectionY, sectionZ);
            if (ColorStorage.get(key) == null) continue;

            ColorStorage.remove(key);
            this.field.invalidateCache(key);
            this.field.markDirty(key);
            repairs.accept(key);
        }
    }

    /**
     * Cleans up after one section that has already left the storage: zeroes what it had pushed
     * into the sections around it, then grows the light back from the emitters still there.
     *
     * @param sectionX the dropped section's x
     * @param sectionY the dropped section's y
     * @param sectionZ the dropped section's z
     */
    public void repairSection(int sectionX, int sectionY, int sectionZ) {
        for (Direction dir : DIRECTIONS) {
            int nx = sectionX + dir.getStepX();
            int ny = sectionY + dir.getStepY();
            int nz = sectionZ + dir.getStepZ();
            if (ColorStorage.get(SectionPos.asLong(nx, ny, nz)) == null) continue;

            this.propagator.decreased().clear();
            SectionBorders.forEachFaceVoxel(nx, ny, nz, dir, this.repairVisitor);

            this.propagator.processDecrease();
            this.seeder.reseedEmitters(this.propagator.decreased());
            this.propagator.processIncrease();
        }
    }

    public void onBlockChanged(int x, int y, int z) {
        this.scratch.clear();
        this.scratch.add(BlockPos.asLong(x, y, z));
        this.recolorAll(this.scratch);
    }

    /**
     * Recomputes the chroma of a batch of cells whose color or filter entry changed.
     *
     * <p>All target cells are invalidated and cleared first, then the decrease wave runs once, then
     * every emitter the wave touched is seeded again (the wave cannot tell which source a channel
     * came from, so it also strips channels that other lights still supply), then every neighbour is
     * fed back in and the targets that emit are re-seeded, all in a single increase pass. Batching
     * matters: doing it cell by cell would leave intermediate states whenever two changed blocks
     * touch.
     */
    public void recolorAll(@NotNull LongCollection positions) {
        if (positions.isEmpty()) return;

        for (long key : positions) {
            this.cellMeta.invalidate(BlockPos.getX(key), BlockPos.getY(key), BlockPos.getZ(key));
        }

        for (long key : positions) {
            int x = BlockPos.getX(key);
            int y = BlockPos.getY(key);
            int z = BlockPos.getZ(key);

            int packed = this.field.getPacked(x, y, z);
            if (packed == 0) continue;

            this.field.setPacked(x, y, z, 0);
            this.propagator.enqueueDecrease(key, packed);
        }

        this.propagator.decreased().clear();
        this.propagator.processDecrease();

        // The wave may have zeroed channels of emitters that are still there (fire next to the
        // removed light keeps its red but loses the green the removed source used to supply), so
        // put every emitter it touched back before the increase pass runs.
        this.seeder.reseedEmitters(this.propagator.decreased());

        for (long key : positions) {
            int x = BlockPos.getX(key);
            int y = BlockPos.getY(key);
            int z = BlockPos.getZ(key);

            for (Direction dir : DIRECTIONS) {
                int nx = x + dir.getStepX();
                int ny = y + dir.getStepY();
                int nz = z + dir.getStepZ();
                if (this.level.isLoaded(this.cursor.set(nx, ny, nz))) this.propagator.enqueueIncrease(BlockPos.asLong(nx, ny, nz));
            }
        }
        this.propagator.processIncrease();

        this.seeder.reseedEmitters(positions);
        this.propagator.processIncrease();
    }

    private void enqueueNeighbourBorders(int sectionX, int sectionY, int sectionZ) {
        for (Direction dir : DIRECTIONS) {
            int nx = sectionX + dir.getStepX();
            int ny = sectionY + dir.getStepY();
            int nz = sectionZ + dir.getStepZ();
            if (ColorStorage.get(SectionPos.asLong(nx, ny, nz)) == null) continue;

            SectionBorders.forEachFaceVoxel(nx, ny, nz, dir, this.propagateVisitor);
        }
    }

    public LongSet takeChanged() {
        return this.field.takeChanged();
    }

    public void clear() {
        this.propagator.clear();
        this.field.clear();
        this.scratch.clear();
        ColorStorage.clear();
    }
}
