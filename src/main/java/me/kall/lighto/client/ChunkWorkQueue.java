package me.kall.lighto.client;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.kall.lighto.config.LightoSettings;
import me.kall.lighto.light.ColorLightEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraftforge.event.level.ChunkEvent;
import org.jetbrains.annotations.NotNull;

/**
 * Runs queued world work — chunk scans and unload repairs — under a per-tick time budget.
 */
public final class ChunkWorkQueue {
    /** Columns waiting to be scanned, and the chunk each queued key belongs to. */
    private static final LongArrayFIFOQueue SCAN_QUEUE = new LongArrayFIFOQueue();
    private static final LongOpenHashSet QUEUED_SCANS = new LongOpenHashSet();
    private static final Long2ObjectOpenHashMap<LevelChunk> PENDING_SCANS = new Long2ObjectOpenHashMap<>();

    /** Sections left over by a column that unloaded; their neighbors still hold its light. */
    private static final LongArrayFIFOQueue REPAIR_QUEUE = new LongArrayFIFOQueue();

    private static final long WORLD_BUDGET_NANOS = 4_000_000L;

    private ChunkWorkQueue() {}

    public static int pendingScans() {
        return SCAN_QUEUE.size();
    }

    public static int pendingRepairs() {
        return REPAIR_QUEUE.size();
    }

    static void onChunkLoad(@NotNull ChunkEvent.Load event) {
        if (!LightoSettings.enabled) return;

        ColorLightEngine engine = LightoRuntime.engine();
        if (engine == null || event.getLevel() != engine.level() || !(event.getChunk() instanceof LevelChunk chunk)) return;

        BlockRefresher.bumpWorldVersion();

        long key = chunk.getPos().toLong();
        PENDING_SCANS.put(key, chunk);
        if (QUEUED_SCANS.add(key)) SCAN_QUEUE.enqueue(key);
    }

    static void onChunkUnload(@NotNull ChunkEvent.Unload event) {
        ColorLightEngine engine = LightoRuntime.engine();
        if (engine == null || event.getLevel() != engine.level()) return;

        BlockRefresher.bumpWorldVersion();
        Level level = engine.level();
        ChunkPos pos = event.getChunk().getPos();

        // The column's own data has to go right away: a section that is gone must not tint
        // anything. The waves that clean the sections around it walk whole lit volumes, so they
        // are only queued here and drained on the tick.
        long key = pos.toLong();
        PENDING_SCANS.remove(key);
        QUEUED_SCANS.remove(key);

        engine.onColumnUnloaded(pos.x, level.getMinSection(), level.getMaxSection(), pos.z, REPAIR_QUEUE::enqueue);
    }

    static void scanChunk(@NotNull ColorLightEngine engine, @NotNull LevelChunk chunk) {
        Level level = engine.level();
        LevelChunkSection[] sections = chunk.getSections();
        ChunkPos pos = chunk.getPos();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection section = sections[i];
            if (section == null || section.hasOnlyAir()) continue;

            int sectionY = level.getSectionYFromSectionIndex(i);
            cursor.set(pos.getMinBlockX(), sectionY << 4, pos.getMinBlockZ());
            boolean hasEmitters = section.maybeHas(state -> state.getLightEmission(level, cursor) > 0);
            engine.onSectionLoaded(pos.x, sectionY, pos.z, hasEmitters);
        }
    }

    /**
     * Runs queued world work — chunk scans and unload repairs — for at most {@link #WORLD_BUDGET_NANOS}.
     *
     * <p>Both jobs walk the light volume of whole sections, and a lava sea makes that volume big:
     * a single chunk crossing could cost 10-20 ms and showed up as a frame spike every time the
     * player moved. Spread over ticks the same work costs a fraction of a frame each. Columns that
     * are loading are served first, because they are the ones in front of the player; the repair
     * of what a column left behind only touches the sections that stay loaded.
     */
    static void drain() {
        ColorLightEngine engine = LightoRuntime.engine();
        if (engine == null) return;

        long deadline = System.nanoTime() + WORLD_BUDGET_NANOS;

        do {
            long key;

            if (!SCAN_QUEUE.isEmpty()) {
                key = SCAN_QUEUE.dequeueLong();
                if (!QUEUED_SCANS.remove(key)) continue;

                LevelChunk chunk = PENDING_SCANS.remove(key);
                if (chunk == null) continue;

                scanChunk(engine, chunk);
            } else if (!REPAIR_QUEUE.isEmpty()) {
                key = REPAIR_QUEUE.dequeueLong();
                engine.repairSection(SectionPos.x(key), SectionPos.y(key), SectionPos.z(key));
            } else {
                return;
            }

            MeshRebuilder.markChanged(engine.takeChanged());
        } while (System.nanoTime() < deadline);
    }

    static void resetWorldQueue() {
        SCAN_QUEUE.clear();
        QUEUED_SCANS.clear();
        PENDING_SCANS.clear();
        REPAIR_QUEUE.clear();
    }
}
