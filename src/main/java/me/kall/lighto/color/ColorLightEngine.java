package me.kall.lighto.color;

import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongCollection;
import it.unimi.dsi.fastutil.longs.LongConsumer;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import me.kall.lighto.LightoClient;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class ColorLightEngine {
    private static final Direction[] DIRECTIONS = Direction.values();

    /**
     * Set in {@link ColorChunk#meta} for a cell whose block is a coloured filter. The hue itself
     * is not cached there: a filter is rare enough that looking it up when the light actually
     * crosses the cell costs less than widening the per-section meta array.
     */
    private static final int META_FILTER = 0x10;

    private interface VoxelVisitor {
        void visit(int x, int y, int z);
    }

    private final Level level;
    private final LongArrayFIFOQueue increases = new LongArrayFIFOQueue();
    private final LongArrayFIFOQueue decreases = new LongArrayFIFOQueue();
    private final IntArrayFIFOQueue decreaseLevels = new IntArrayFIFOQueue();
    private final LongOpenHashSet dirtySections = new LongOpenHashSet();

    /**
     * Cells whose level the last decrease wave touched. The wave cannot tell which emitter a
     * channel came from, so it zeroes a channel whenever it is dimmer than the removed source —
     * including channels another emitter still supplies. Every emitter inside the wave has to be
     * seeded again afterwards or its own colour stays lost.
     *
     * <p>A list, not a set: a chunk unload can push tens of thousands of cells through here, and
     * {@code LongOpenHashSet} pays for its peak capacity on every {@code clear()} and every
     * iteration even after the wave has shrunk. The cells of one wave are unique anyway (a wave
     * zeroes a channel once), and {@link #seed} merges instead of overwriting, so a repeat would
     * only cost a re-read, never a wrong level.
     */
    private final LongArrayList decreased = new LongArrayList();
    private final LongArrayList scratch = new LongArrayList(1);
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

    private long cachedKey = Long.MIN_VALUE;
    private ColorChunk cachedChunk;

    public ColorLightEngine(Level level) {
        this.level = level;
    }

    public Level level() {
        return this.level;
    }

    public void onSectionLoaded(int sectionX, int sectionY, int sectionZ, boolean hasEmitters) {
        if (hasEmitters) this.seedSection(sectionX, sectionY, sectionZ);

        this.enqueueNeighbourBorders(sectionX, sectionY, sectionZ);
        this.processIncrease();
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
            if (this.cachedKey == key) {
                this.cachedKey = Long.MIN_VALUE;
                this.cachedChunk = null;
            }

            this.dirtySections.add(key);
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

            this.decreased.clear();
            this.forEachFaceVoxel(nx, ny, nz, dir, (x, y, z) -> {
                int packed = this.getPacked(x, y, z);
                if (packed != 0) {
                    this.setPacked(x, y, z, 0);
                    this.decreased.add(BlockPos.asLong(x, y, z));
                    this.decreases.enqueue(BlockPos.asLong(x, y, z));
                    this.decreaseLevels.enqueue(packed);
                }
            });

            this.processDecrease();
            this.reseedEmitters(this.decreased);
            this.processIncrease();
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
            this.invalidateMeta(BlockPos.getX(key), BlockPos.getY(key), BlockPos.getZ(key));
        }

        for (long key : positions) {
            int x = BlockPos.getX(key);
            int y = BlockPos.getY(key);
            int z = BlockPos.getZ(key);

            int packed = this.getPacked(x, y, z);
            if (packed == 0) continue;

            this.setPacked(x, y, z, 0);
            this.decreases.enqueue(key);
            this.decreaseLevels.enqueue(packed);
        }

        this.decreased.clear();
        this.processDecrease();

        // The wave may have zeroed channels of emitters that are still there (fire next to the
        // removed light keeps its red but loses the green the removed source used to supply), so
        // put every emitter it touched back before the increase pass runs.
        this.reseedEmitters(this.decreased);

        for (long key : positions) {
            int x = BlockPos.getX(key);
            int y = BlockPos.getY(key);
            int z = BlockPos.getZ(key);

            for (Direction dir : DIRECTIONS) {
                int nx = x + dir.getStepX();
                int ny = y + dir.getStepY();
                int nz = z + dir.getStepZ();
                if (this.level.isLoaded(this.cursor.set(nx, ny, nz))) this.increases.enqueue(BlockPos.asLong(nx, ny, nz));
            }
        }
        this.processIncrease();

        this.reseedEmitters(positions);
        this.processIncrease();
    }

    /**
     * Seeds every cell in {@code cells} that emits coloured light.
     *
     * <p>{@link #seed} merges instead of overwriting, so this is safe to call on cells that still
     * hold a valid level.
     */
    private void reseedEmitters(@NotNull LongCollection cells) {
        for (long key : cells) {
            int x = BlockPos.getX(key);
            int y = BlockPos.getY(key);
            int z = BlockPos.getZ(key);

            BlockState state = this.level.getBlockState(this.cursor.set(x, y, z));
            int emission = state.getLightEmission(this.level, this.cursor);
            if (emission <= 0) continue;

            int rgb = ColorLightColors.get(state);
            if (rgb < 0) continue;

            this.seed(x, y, z, emission, rgb, ColorLightColors.brightness(state));
        }
    }

    private void seedSection(int sectionX, int sectionY, int sectionZ) {
        int originX = sectionX << 4;
        int originY = sectionY << 4;
        int originZ = sectionZ << 4;

        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    BlockState state = this.level.getBlockState(this.cursor.set(originX + x, originY + y, originZ + z));
                    int emission = state.getLightEmission(this.level, this.cursor);
                    if (emission <= 0) continue;

                    int rgb = ColorLightColors.get(state);
                    if (rgb < 0) continue;

                    this.seed(originX + x, originY + y, originZ + z, emission, rgb, ColorLightColors.brightness(state));
                }
            }
        }
    }

    /**
     * Converts an emitter color and spread into the three seed levels.
     *
     * <p>The spread multiplies the color as a whole and the result is clamped as a whole, at the
     * brightest channel. Scaling the channels one by one would let the dim channels keep climbing
     * after the bright one has already hit the maximum, so raising the spread turned a warm color
     * white instead of making it travel further — glowstone at 2.0 came out pure white.
     *
     * <p>Shared with the editor's falloff preview so the preview cannot drift from the engine.
     *
     * @param emission   the vanilla light emission
     * @param rgb        the hue
     * @param brightness the spread multiplier
     * @return the 15-bit seed level, {@code 0} when nothing would be seeded
     */
    public static int seedRgb(int emission, int rgb, float brightness) {
        int r = rgb >> 16 & 0xFF;
        int g = rgb >> 8 & 0xFF;
        int b = rgb & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        if (max == 0) return 0;

        // The brightest channel decides how far the color reaches; the others follow the hue.
        int top = Math.min(ColorChunk.CHANNEL_MAX, Math.round(emission * max / 255.0F * brightness * ColorChunk.STEP));
        if (top <= 0) return 0;

        return ColorChunk.pack(Math.round(top * r / (float) max), Math.round(top * g / (float) max), Math.round(top * b / (float) max));
    }

    private void seed(int x, int y, int z, int emission, int rgb, float brightness) {
        int seed = seedRgb(emission, rgb, brightness);
        int r = ColorChunk.red(seed);
        int g = ColorChunk.green(seed);
        int b = ColorChunk.blue(seed);

        int current = this.getPacked(x, y, z);
        int merged = ColorChunk.pack(
                Math.max(ColorChunk.red(current), r),
                Math.max(ColorChunk.green(current), g),
                Math.max(ColorChunk.blue(current), b));

        if (merged != current) {
            this.setPacked(x, y, z, merged);
            this.increases.enqueue(BlockPos.asLong(x, y, z));
        }
    }

    /**
     * Tints light on its way through a coloured filter.
     *
     * <p>The filter mixes its own hue into the light instead of absorbing the channels it does
     * not carry. Absorbing cannot express what stained glass is expected to do: subtracting green
     * from pure red still leaves pure red, so red light behind green glass would look untouched,
     * and white light would never take the glass's colour at all. So the light keeps its own
     * channels (weighted by how saturated it is) and the filter adds the rest at the light's
     * brightness. Red light behind green glass comes out yellow, a white torch comes out green,
     * and a filter that is nearly transparent barely changes anything.
     *
     * @param r      incoming red level, may be negative after the propagation loss
     * @param g      incoming green level
     * @param b      incoming blue level
     * @param filter the filter hue, or {@code -1} when the cell is not a filter
     * @return the tinted 15-bit level, or {@code -1} when the filter leaves the light alone
     */
    private static int tint(int r, int g, int b, int filter) {
        if (filter < 0) return -1;

        int fr = filter >> 16 & 0xFF;
        int fg = filter >> 8 & 0xFF;
        int fb = filter & 0xFF;

        int saturation = 255 - Math.min(fr, Math.min(fg, fb));
        if (saturation == 0) return -1;

        int red = Math.max(r, 0);
        int green = Math.max(g, 0);
        int blue = Math.max(b, 0);

        int max = Math.max(red, Math.max(green, blue));
        if (max == 0) return -1;

        int min = Math.min(red, Math.min(green, blue));

        // Saturated light keeps every channel it has (keep) and gains the filter's colour;
        // white light has no hue of its own, so keep is 0 and the filter takes over completely.
        int keep = max - min;
        int gain = (max + min) * saturation / 255;

        int nr = red * keep + fr * max / 255 * gain;
        int ng = green * keep + fg * max / 255 * gain;
        int nb = blue * keep + fb * max / 255 * gain;

        int top = Math.max(nr, Math.max(ng, nb));
        if (top == 0) return -1;

        // Rescaled to the level the light arrived with, not to the channel maximum: a glass wall
        // must not reset the propagation distance of the light passing through it.
        return ColorChunk.pack(nr * max / top, ng * max / top, nb * max / top);
    }

    private void processIncrease() {
        while (!this.increases.isEmpty()) {
            long key = this.increases.dequeueLong();
            int packed = this.getPacked(key);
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
                ColorChunk chunk = this.chunk(sectionKey);
                int index = ColorChunk.index(nx, ny, nz);

                int meta = this.meta(chunk, index, nx, ny, nz);
                int lightBlock = meta & 15;
                if (lightBlock == 15) continue;

                int base = Math.max(ColorChunk.STEP, lightBlock * ColorChunk.STEP);
                int r = ColorChunk.red(packed) - base;
                int g = ColorChunk.green(packed) - base;
                int b = ColorChunk.blue(packed) - base;

                if (r <= 0 && g <= 0 && b <= 0) continue;

                if ((meta & META_FILTER) != 0) {
                    BlockState state = this.level.getBlockState(this.cursor.set(nx, ny, nz));
                    int tinted = tint(r, g, b, ColorLightColors.filterColor(state.getBlock()));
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
                    if (chunk == null) this.setPacked(nx, ny, nz, merged);
                    else this.setPacked(chunk, sectionKey, index, merged);
                    this.increases.enqueue(BlockPos.asLong(nx, ny, nz));
                }
            }
        }
    }

    private void processDecrease() {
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
                ColorChunk chunk = this.chunk(sectionKey);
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
                    this.setPacked(chunk, sectionKey, index, ColorChunk.pack(r, g, b));
                    this.decreased.add(BlockPos.asLong(nx, ny, nz));
                    this.decreases.enqueue(BlockPos.asLong(nx, ny, nz));
                    this.decreaseLevels.enqueue(current);
                } else {
                    this.increases.enqueue(BlockPos.asLong(nx, ny, nz));
                }
            }
        }
    }

    private void enqueueNeighbourBorders(int sectionX, int sectionY, int sectionZ) {
        for (Direction dir : DIRECTIONS) {
            int nx = sectionX + dir.getStepX();
            int ny = sectionY + dir.getStepY();
            int nz = sectionZ + dir.getStepZ();
            if (ColorStorage.get(SectionPos.asLong(nx, ny, nz)) == null) continue;

            this.forEachFaceVoxel(nx, ny, nz, dir, (x, y, z) -> {
                if (this.getPacked(x, y, z) != 0) this.increases.enqueue(BlockPos.asLong(x, y, z));
            });
        }
    }

    private void forEachFaceVoxel(int sectionX, int sectionY, int sectionZ, Direction dir, VoxelVisitor visitor) {
        int baseX = sectionX << 4;
        int baseY = sectionY << 4;
        int baseZ = sectionZ << 4;

        for (int a = 0; a < 16; a++) {
            for (int b = 0; b < 16; b++) {
                switch (dir.getAxis()) {
                    case X -> visitor.visit(dir.getStepX() > 0 ? baseX : baseX + 15, baseY + a, baseZ + b);
                    case Y -> visitor.visit(baseX + a, dir.getStepY() > 0 ? baseY : baseY + 15, baseZ + b);
                    default -> visitor.visit(baseX + a, baseY + b, dir.getStepZ() > 0 ? baseZ : baseZ + 15);
                }
            }
        }
    }

    private int getPacked(long key) {
        return this.getPacked(BlockPos.getX(key), BlockPos.getY(key), BlockPos.getZ(key));
    }

    private int getPacked(int x, int y, int z) {
        ColorChunk chunk = this.chunk(SectionPos.asLong(x >> 4, y >> 4, z >> 4));
        return chunk == null ? 0 : chunk.levels[ColorChunk.index(x, y, z)] & ColorChunk.PACKED_MASK;
    }

    private void setPacked(int x, int y, int z, int packed) {
        long key = SectionPos.asLong(x >> 4, y >> 4, z >> 4);
        ColorChunk chunk = this.chunk(key);
        int index = ColorChunk.index(x, y, z);

        if (chunk == null) {
            if (packed == 0) return;

            chunk = ColorStorage.getOrCreate(key);
            this.cachedKey = key;
            this.cachedChunk = chunk;
        }

        this.setPacked(chunk, key, index, packed);
    }

    /**
     * Writes a level into a section the caller already resolved.
     *
     * @param chunk      the section, must not be {@code null}
     * @param sectionKey the packed section key, for the dirty set
     * @param index      the in-section index
     * @param packed     the new 12-bit level
     */
    private void setPacked(@NotNull ColorChunk chunk, long sectionKey, int index, int packed) {
        int previous = chunk.levels[index] & ColorChunk.PACKED_MASK;
        if (previous == packed) return;

        if (previous == 0) {
            chunk.count++;
        } else if (packed == 0) {
            chunk.count--;
        }

        chunk.levels[index] = (short) packed;
        this.dirtySections.add(sectionKey);
    }

    private int meta(@Nullable ColorChunk chunk, int index, int x, int y, int z) {
        if (chunk == null) return this.computeMeta(x, y, z);

        int meta = chunk.meta[index] & 0xFFFF;
        if (meta != 0) return meta;

        meta = this.computeMeta(x, y, z);
        chunk.meta[index] = (short) meta;
        return meta;
    }

    private int computeMeta(int x, int y, int z) {
        BlockState state = this.level.getBlockState(this.cursor.set(x, y, z));
        int lightBlock = state.getLightBlock(this.level, this.cursor);
        int meta = 0x8000 | lightBlock & 15;

        if (ColorLightColors.filterColor(state.getBlock()) >= 0) meta |= META_FILTER;
        return meta;
    }

    private void invalidateMeta(int x, int y, int z) {
        ColorChunk chunk = this.chunk(SectionPos.asLong(x >> 4, y >> 4, z >> 4));
        if (chunk != null) chunk.meta[ColorChunk.index(x, y, z)] = 0;
    }

    private ColorChunk chunk(long key) {
        if (key == this.cachedKey) return this.cachedChunk;

        ColorChunk chunk = ColorStorage.get(key);
        this.cachedKey = key;
        this.cachedChunk = chunk;
        return chunk;
    }

    public LongSet takeChanged() {
        if (this.dirtySections.isEmpty()) return LongSets.emptySet();

        LongOpenHashSet changed = new LongOpenHashSet(this.dirtySections.size());
        for (long key : this.dirtySections) {
            ColorChunk chunk = ColorStorage.get(key);

            if (chunk == null) {
                // The section is already gone (it unloaded); there is nothing left to rebuild.
                if (this.cachedKey == key) {
                    this.cachedKey = Long.MIN_VALUE;
                    this.cachedChunk = null;
                }
                continue;
            }

            // Reported even when the section is about to be dropped. The mesh still holds the tint
            // that was baked into its vertex colors when it was last built, so a section losing its
            // last coloured cell has to be rebuilt exactly like any other change — otherwise
            // breaking the last coloured light leaves its tint on screen until something else
            // happens to rebuild that section.
            changed.add(key);

            if (chunk.count <= 0) {
                ColorStorage.remove(key);
                if (this.cachedKey == key) {
                    this.cachedKey = Long.MIN_VALUE;
                    this.cachedChunk = null;
                }
            }
        }

        this.dirtySections.clear();
        return changed;
    }

    public void clear() {
        this.increases.clear();
        this.decreases.clear();
        this.decreaseLevels.clear();
        this.dirtySections.clear();
        this.scratch.clear();
        this.cachedKey = Long.MIN_VALUE;
        this.cachedChunk = null;
        ColorStorage.clear();
        LightoClient.resetRefresh();
    }
}
