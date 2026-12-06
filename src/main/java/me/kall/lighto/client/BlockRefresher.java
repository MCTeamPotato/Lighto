package me.kall.lighto.client;

import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongComparator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.kall.lighto.config.LightoSettings;
import me.kall.lighto.light.ColorLightEngine;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Recomputes the light of every loaded instance of a set of blocks instead of rescanning the whole
 * render distance.
 */
public final class BlockRefresher {
    /**
     * Positions waiting for a localized recompute. One set plus one FIFO keeps the "a newer request
     * replaces an older one" rule trivial: the first request queues the position, repeats are
     * dropped, and the recompute always reads the table that is current when it finally runs.
     */
    private static final LongOpenHashSet PENDING_REFRESH = new LongOpenHashSet();
    private static final LongArrayFIFOQueue REFRESH_QUEUE = new LongArrayFIFOQueue();
    private static final LongArrayList REFRESH_BATCH = new LongArrayList();
    private static final LongOpenHashSet SCANNED_POSITIONS = new LongOpenHashSet();

    /**
     * Guards every refresh collection above.
     *
     * <p>Modern UI dispatches touch events on its own UI thread, so a color drag reaches
     * {@link #refreshBlocks} off the render thread while {@link #drain} is dequeuing on the
     * render thread. Without the lock the fastutil sets rehash under each other and throw
     * {@code ArrayIndexOutOfBoundsException} from inside the tick handler.
     */
    private static final Object REFRESH_LOCK = new Object();

    private static final long REFRESH_SCAN_TTL_MS = 5000L;

    /**
     * Time, not position count, is what the frame actually pays. A batch is kept deliberately
     * small and grows only when the previous one was cheap, so a wall of dense lights cannot turn
     * one tick into a 100 ms freeze.
     */
    static final long REFRESH_BUDGET_NANOS = 2_000_000L;
    private static final int REFRESH_BATCH_MIN = 8;
    private static final int REFRESH_BATCH_MAX = 512;
    private static int refreshBatchSize = 32;

    private static volatile Set<Block> scannedBlocks = Set.of();
    private static long scannedAt;
    private static int scannedVersion = -1;

    /** Target set handed over by an off-thread caller; consumed by the next client tick. */
    private static volatile @Nullable Set<Block> pendingScan;
    /** Last number of positions the scan matched, reported by off-thread callers. */
    private static volatile int lastScanCount;

    /**
     * Bumped by every event that can change which blocks are loaded or where they are: block
     * updates, chunk load/unload and a world reset. The position scan is reused until this changes,
     * so dragging a color slider rescans once instead of ten times a second.
     */
    private static final AtomicInteger WORLD_VERSION = new AtomicInteger();

    private BlockRefresher() {}

    /**
     * Recomputes the light of every loaded instance of the given blocks instead of rescanning the
     * whole render distance.
     *
     * <p>Finding the positions is the expensive part (4096 cells for every section whose palette
     * contains a target), so the result is reused until the world changes, the target set changes,
     * or {@value #REFRESH_SCAN_TTL_MS} ms have passed. {@link #WORLD_VERSION} is what makes a drag on
     * the colour picker scan once instead of once per 100 ms.
     *
     * <p>The recompute itself is queued by position and spread over client ticks under a time
     * budget; pending positions always read the color table as it is when they run.
     *
     * @return the number of loaded positions that matched, or {@code 0} when no world is loaded
     */
    public static int refreshBlocks(@NotNull Collection<Block> blocks) {
        if (blocks.isEmpty()) return 0;

        ColorLightEngine engine = LightoRuntime.engine();
        Minecraft minecraft = Minecraft.getInstance();
        if (engine == null || minecraft.level == null || !LightoSettings.enabled) return 0;

        Set<Block> targets = Set.copyOf(blocks);

        // The scan walks loaded chunks, so it has to stay on the render thread. A colour drag
        // arrives on the Modern UI thread; that path only records the target set and lets the next
        // client tick do the scan and the queueing.
        if (!minecraft.isSameThread()) {
            pendingScan = targets;
            return lastScanCount;
        }

        return refreshNow(engine, minecraft, targets);
    }

    /**
     * Scans for the target blocks and queues every match for a recompute. Render thread only.
     *
     * @param engine    the light engine
     * @param minecraft the client
     * @param targets   blocks to look for
     * @return the number of loaded positions that matched
     */
    private static int refreshNow(@NotNull ColorLightEngine engine, @NotNull Minecraft minecraft, @NotNull Set<Block> targets) {
        synchronized (REFRESH_LOCK) {
            long now = Util.getMillis();

            if (scannedVersion != WORLD_VERSION.get() || !targets.equals(scannedBlocks) || now - scannedAt >= REFRESH_SCAN_TTL_MS) {
                scanPositions(engine.level(), minecraft, targets);
                scannedBlocks = targets;
                scannedVersion = WORLD_VERSION.get();
                scannedAt = Util.getMillis();
                refreshBatchSize = 32;
            }

            // Near-first means the player sees the light under their feet settle before the
            // far edge of the render distance, even when the whole batch takes several ticks.
            LongArrayList ordered = new LongArrayList(SCANNED_POSITIONS);
            if (minecraft.player != null) {
                double centerX = minecraft.player.getX();
                double centerY = minecraft.player.getY();
                double centerZ = minecraft.player.getZ();
                ordered.sort((LongComparator) (a, b) -> Double.compare(
                        distanceSq(a, centerX, centerY, centerZ),
                        distanceSq(b, centerX, centerY, centerZ)));
            }

            for (long position : ordered) {
                if (PENDING_REFRESH.add(position)) REFRESH_QUEUE.enqueue(position);
            }

            lastScanCount = SCANNED_POSITIONS.size();
            return lastScanCount;
        }
    }

    private static double distanceSq(long position, double x, double y, double z) {
        double dx = BlockPos.getX(position) + 0.5 - x;
        double dy = BlockPos.getY(position) + 0.5 - y;
        double dz = BlockPos.getZ(position) + 0.5 - z;
        return dx * dx + dy * dy + dz * dz;
    }

    /**
     * Runs every queued refresh immediately. Only meant for debugging commands; normal gameplay
     * lets the client tick spend its budget.
     */
    public static void flushRefresh() {
        drain(Long.MAX_VALUE);
    }

    /**
     * Drops every queued recompute and the cached scan. Called whenever the world or the light
     * storage is reset, so nothing from an old level can survive into a new one.
     */
    static void resetRefresh() {
        synchronized (REFRESH_LOCK) {
            PENDING_REFRESH.clear();
            REFRESH_QUEUE.clear();
            REFRESH_BATCH.clear();
            SCANNED_POSITIONS.clear();
            scannedBlocks = Set.of();
            scannedAt = 0L;
            scannedVersion = -1;
            pendingScan = null;
            lastScanCount = 0;
            refreshBatchSize = 32;
            WORLD_VERSION.incrementAndGet();
        }
    }

    static void drain() {
        drain(REFRESH_BUDGET_NANOS);
    }

    private static void drain(long budgetNanos) {
        ColorLightEngine engine = LightoRuntime.engine();
        if (engine == null) return;

        Set<Block> request = pendingScan;
        if (request != null) {
            pendingScan = null;
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level != null) refreshNow(engine, minecraft, request);
        }

        long start = System.nanoTime();

        while (true) {
            int batchSize;

            synchronized (REFRESH_LOCK) {
                if (REFRESH_QUEUE.isEmpty()) return;

                REFRESH_BATCH.clear();
                int limit = Math.min(refreshBatchSize, REFRESH_QUEUE.size());
                while (limit-- > 0 && !REFRESH_QUEUE.isEmpty()) {
                    long position = REFRESH_QUEUE.dequeueLong();
                    PENDING_REFRESH.remove(position);
                    REFRESH_BATCH.add(position);
                }
                batchSize = REFRESH_BATCH.size();
            }

            if (batchSize == 0) return;

            long batchStart = System.nanoTime();
            engine.recolorAll(REFRESH_BATCH);
            MeshRebuilder.markChanged(engine.takeChanged());
            long elapsed = System.nanoTime() - batchStart;

            // A batch that overshot halves the next one; a cheap batch lets the queue catch up.
            if (elapsed > 2_000_000L) {
                refreshBatchSize = Math.max(REFRESH_BATCH_MIN, refreshBatchSize / 2);
            } else if (elapsed < 500_000L) {
                refreshBatchSize = Math.min(REFRESH_BATCH_MAX, refreshBatchSize * 2);
            }

            if (budgetNanos != Long.MAX_VALUE && System.nanoTime() - start >= budgetNanos) return;
        }
    }

    private static void scanPositions(@NotNull Level level, @NotNull Minecraft minecraft, @NotNull Set<Block> targets) {
        SCANNED_POSITIONS.clear();

        int radius = Math.min(minecraft.options.renderDistance().get(), 32);
        int centerX = minecraft.player == null ? 0 : minecraft.player.chunkPosition().x;
        int centerZ = minecraft.player == null ? 0 : minecraft.player.chunkPosition().z;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                LevelChunk chunk = level.getChunkSource().getChunk(centerX + dx, centerZ + dz, false);
                if (chunk == null) continue;

                LevelChunkSection[] sections = chunk.getSections();
                int baseX = chunk.getPos().getMinBlockX();
                int baseZ = chunk.getPos().getMinBlockZ();

                for (int index = 0; index < sections.length; index++) {
                    LevelChunkSection section = sections[index];
                    if (section == null || section.hasOnlyAir()) continue;
                    if (!section.maybeHas(state -> targets.contains(state.getBlock()))) continue;

                    int baseY = level.getSectionYFromSectionIndex(index) << 4;

                    for (int y = 0; y < 16; y++) {
                        for (int z = 0; z < 16; z++) {
                            for (int x = 0; x < 16; x++) {
                                if (!targets.contains(section.getBlockState(x, y, z).getBlock())) continue;
                                SCANNED_POSITIONS.add(BlockPos.asLong(baseX + x, baseY + y, baseZ + z));
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Marks the cached position scan stale after a chunk load or unload.
     */
    static void bumpWorldVersion() {
        WORLD_VERSION.incrementAndGet();
    }

    /**
     * Marks the cached position scan stale when a changed block is one the last scan looked for.
     * A busy world (crops, redstone) must not force a rescan while the player drags a colour.
     *
     * @param oldState the old state
     * @param newState the new state
     */
    static void bumpIfScanned(@NotNull BlockState oldState, @NotNull BlockState newState) {
        Set<Block> blocks = scannedBlocks;
        if (!blocks.isEmpty() && (blocks.contains(oldState.getBlock()) || blocks.contains(newState.getBlock()))) {
            WORLD_VERSION.incrementAndGet();
        }
    }
}
