package me.kall.lighto.client;

import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import me.kall.lighto.config.LightoSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;
import org.jetbrains.annotations.NotNull;

/**
 * Queues and rate-limits section mesh rebuilds.
 */
public final class MeshRebuilder {
    private static final LongArrayFIFOQueue REBUILDS = new LongArrayFIFOQueue();
    private static final LongOpenHashSet PENDING = new LongOpenHashSet();

    private static final LongOpenHashSet PENDING_CHROMA = new LongOpenHashSet();
    private static final LongOpenHashSet PENDING_PREV = new LongOpenHashSet();

    private MeshRebuilder() {}

    public static int rebuildQueueSize() {
        return REBUILDS.size();
    }

    /**
     * Records the sections whose chroma the engine just changed.
     *
     * @param sections the changed sections
     */
    static void markChanged(@NotNull LongSet sections) {
        for (long key : sections) {
            PENDING_CHROMA.add(key);
        }
    }

    /**
     * Schedules a rebuild of the given section.
     *
     * <p>Embeddium overwrites {@code LevelRenderer#setSectionDirty(int, int, int, boolean)} to
     * forward into {@code SodiumWorldRenderer#scheduleRebuildForChunk}, and the three-argument
     * {@code setSectionDirty} is just a delegate to it, so the vanilla call reaches Sodium's
     * rebuild queue on its own.
     *
     * @param sectionKey the packed section position
     */
    static void invalidate(long sectionKey) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return;

        minecraft.levelRenderer.setSectionDirty(SectionPos.x(sectionKey), SectionPos.y(sectionKey), SectionPos.z(sectionKey));
    }

    /**
     * Queues a rebuild for a section whose baked chroma depends on a dynamic light that just
     * changed.
     *
     * <p>Terrain chroma is multiplied into the vertex color when the mesh is built, so a torch
     * that leaves the hand keeps tinting its old area until those sections are built again.
     * CheapLighting schedules its own rebuilds, but not reliably in step with the snapshot we
     * sample (an unequipped torch left the old tint behind in testing), so the invalidation is
     * driven from our side instead.
     *
     * @param sectionKey the packed section position
     */
    static void enqueueDynamic(long sectionKey) {
        if (PENDING.add(sectionKey)) REBUILDS.enqueue(sectionKey);
    }

    public static void onLightUpdate(long sectionKey) {
        PENDING_CHROMA.remove(sectionKey);
        PENDING_PREV.remove(sectionKey);
    }

    /**
     * Promotes last tick's changes, rotates this tick's chroma updates into place, and rebuilds at
     * most {@link LightoSettings#rebuildsPerTick} sections.
     */
    static void tick() {
        for (long key : PENDING_PREV) {
            if (PENDING.add(key)) REBUILDS.enqueue(key);
        }

        PENDING_PREV.clear();
        PENDING_PREV.addAll(PENDING_CHROMA);
        PENDING_CHROMA.clear();

        int budget = LightoSettings.rebuildsPerTick;
        while (budget-- > 0 && !REBUILDS.isEmpty()) {
            long key = REBUILDS.dequeueLong();
            PENDING.remove(key);
            invalidate(key);
        }
    }

    static void flushPending() {
        for (long key : PENDING_PREV) {
            if (PENDING.add(key)) {
                REBUILDS.enqueue(key);
            }
        }

        for (long key : PENDING_CHROMA) {
            if (PENDING.add(key)) {
                REBUILDS.enqueue(key);
            }
        }

        PENDING_PREV.clear();
        PENDING_CHROMA.clear();
    }

    static void reset() {
        REBUILDS.clear();
        PENDING.clear();
        PENDING_CHROMA.clear();
        PENDING_PREV.clear();
    }
}
