package me.kall.lighto;

import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongComparator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import me.kall.lighto.color.ColorChunk;
import me.kall.lighto.color.ColorLightColors;
import me.kall.lighto.color.ColorLightEngine;
import me.kall.lighto.color.ColorStorage;
import me.kall.lighto.color.LightColorStore;
import me.kall.lighto.color.LightColorTable;
import me.kall.lighto.compat.cheaplighting.DynamicLights;
import me.kall.lighto.editor.LightColorEditSession;
import me.kall.lighto.editor.LightoQuickPanel;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.TagsUpdatedEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;


@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = Lighto.MOD_ID)
public final class LightoClient {
    @Nullable private static ColorLightEngine engine;

    private static final LongArrayFIFOQueue REBUILDS = new LongArrayFIFOQueue();
    private static final LongOpenHashSet PENDING = new LongOpenHashSet();

    private static final LongOpenHashSet PENDING_CHROMA = new LongOpenHashSet();
    private static final LongOpenHashSet PENDING_PREV = new LongOpenHashSet();

    /** Columns waiting to be scanned, and the chunk each queued key belongs to. */
    private static final LongArrayFIFOQueue SCAN_QUEUE = new LongArrayFIFOQueue();
    private static final LongOpenHashSet QUEUED_SCANS = new LongOpenHashSet();
    private static final Long2ObjectOpenHashMap<LevelChunk> PENDING_SCANS = new Long2ObjectOpenHashMap<>();

    /** Sections left over by a column that unloaded; their neighbors still hold its light. */
    private static final LongArrayFIFOQueue REPAIR_QUEUE = new LongArrayFIFOQueue();

    private static final long WORLD_BUDGET_NANOS = 4_000_000L;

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
     * {@link #refreshBlocks} off the render thread while {@link #drainRefresh} is dequeuing on the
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
    private static final long REFRESH_BUDGET_NANOS = 2_000_000L;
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

    private LightoClient() {}

    @Nullable
    public static ColorLightEngine engine() {
        return engine;
    }

    public static int activeSections() {
        return ColorStorage.size();
    }

    public static int rebuildQueueSize() {
        return REBUILDS.size();
    }

    public static int pendingScans() {
        return SCAN_QUEUE.size();
    }

    public static int pendingRepairs() {
        return REPAIR_QUEUE.size();
    }

    /**
     * @return how many dynamic light sources Lighto currently mirrors from CheapLighting
     */
    public static int dynamicLights() {
        return DynamicLights.count();
    }

    @SubscribeEvent
    public static void registerCommands(@NotNull RegisterClientCommandsEvent event) {
        LightoCommand.register(event.getDispatcher());
    }

    @SubscribeEvent
    public static void onLevelLoad(LevelEvent.@NotNull Load event) {
        if (!(event.getLevel() instanceof Level level) || !level.isClientSide) {
            return;
        }

        engine = new ColorLightEngine(level);
        ColorStorage.clear();
        REBUILDS.clear();
        PENDING.clear();
        PENDING_CHROMA.clear();
        PENDING_PREV.clear();
        DynamicLights.reset();
        resetRefresh();
        resetWorldQueue();
        LightColorEditSession.closeActive();
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (engine != null && event.getLevel() == engine.level()) {
            LightColorEditSession.closeActive();
            engine.clear();
            engine = null;
            REBUILDS.clear();
            PENDING.clear();
            PENDING_CHROMA.clear();
            PENDING_PREV.clear();
            DynamicLights.reset();
            resetWorldQueue();
        }
    }

    /**
     * Applies an enable/disable transition.
     *
     * <p>Terrain chroma is baked into the vertex colors when a mesh is built, so every section
     * that still holds a tint has to be built again when the feature is turned off — clearing the
     * storage alone would leave the old colors on screen until something else touched those
     * sections. Turning it back on collects the data from the chunks that are loaded right now,
     * because nothing was gathered while it was off.
     *
     * @param enabled the new state, already written to {@link LightoSettings#enabled}
     */
    public static void onEnabledChanged(boolean enabled) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && !minecraft.isSameThread()) {
            minecraft.execute(() -> applyEnabled(enabled));
            return;
        }
        applyEnabled(enabled);
    }

    private static void applyEnabled(boolean enabled) {
        ColorLightEngine current = engine;
        if (current == null) {
            ColorStorage.clear();
            return;
        }

        if (enabled) {
            rescan();
            return;
        }

        for (Map.Entry<Long, ColorChunk> entry : ColorStorage.entries()) {
            invalidate(entry.getKey());
        }

        // Dynamic light tint is baked in the same way, and the snapshot is the only record of
        // where it landed: clear() queues exactly those sections instead of dropping them.
        DynamicLights.clear();
        DynamicLights.drainDirty(LightoClient::invalidate);

        REBUILDS.clear();
        PENDING.clear();
        PENDING_CHROMA.clear();
        PENDING_PREV.clear();
        resetWorldQueue();
        current.clear();
    }

    /**
     * Re-publishes the color table once the client has received the block tags from the server.
     * Tag entries are expanded at merge time, so without this every {@code #tag} entry would stay
     * invisible until the next manual reload.
     */
    @SubscribeEvent
    public static void onTagsUpdated(TagsUpdatedEvent event) {
        LightColorStore.invalidateTags();
        LightColorTable.republish();
        if (LightoSettings.enabled && engine != null && ColorStorage.size() > 0) rescan();
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!LightoSettings.enabled) return;

        ColorLightEngine engine = LightoClient.engine;
        if (engine == null || event.getLevel() != engine.level() || !(event.getChunk() instanceof LevelChunk chunk)) return;

        WORLD_VERSION.incrementAndGet();

        long key = chunk.getPos().toLong();
        PENDING_SCANS.put(key, chunk);
        if (QUEUED_SCANS.add(key)) SCAN_QUEUE.enqueue(key);
    }

    private static void scanChunk(@NotNull ColorLightEngine engine, @NotNull LevelChunk chunk) {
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

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        ColorLightEngine engine = LightoClient.engine;
        if (engine == null || event.getLevel() != engine.level()) return;

        WORLD_VERSION.incrementAndGet();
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

    /**
     * Runs queued world work — chunk scans and unload repairs — for at most {@link #WORLD_BUDGET_NANOS}.
     *
     * <p>Both jobs walk the light volume of whole sections, and a lava sea makes that volume big:
     * a single chunk crossing could cost 10-20 ms and showed up as a frame spike every time the
     * player moved. Spread over ticks the same work costs a fraction of a frame each. Columns that
     * are loading are served first, because they are the ones in front of the player; the repair
     * of what a column left behind only touches the sections that stay loaded.
     */
    private static void drainWorldQueue() {
        ColorLightEngine engine = LightoClient.engine;
        if (engine == null) return;

        long deadline = System.nanoTime() + LightoClient.WORLD_BUDGET_NANOS;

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

            markChanged(engine.takeChanged());
        } while (System.nanoTime() < deadline);
    }

    private static void resetWorldQueue() {
        SCAN_QUEUE.clear();
        QUEUED_SCANS.clear();
        PENDING_SCANS.clear();
        REPAIR_QUEUE.clear();
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.@NotNull ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;

        while (LightoKeys.QUICK_COLOR.consumeClick()) onQuickKey();
        if (engine == null) return;

        LightColorEditSession.tickActive();
        if (!LightoSettings.enabled) return;

        drainWorldQueue();
        DynamicLights.drainDirty(LightoClient::enqueueDynamic);
        drainRefresh(REFRESH_BUDGET_NANOS);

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

    public static void onLightUpdate(long sectionKey) {
        PENDING_CHROMA.remove(sectionKey);
        PENDING_PREV.remove(sectionKey);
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
    private static void enqueueDynamic(long sectionKey) {
        if (PENDING.add(sectionKey)) REBUILDS.enqueue(sectionKey);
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
    private static void invalidate(long sectionKey) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return;

        minecraft.levelRenderer.setSectionDirty(SectionPos.x(sectionKey), SectionPos.y(sectionKey), SectionPos.z(sectionKey));
    }

    public static void onBlockChanged(BlockPos pos, BlockState oldState, BlockState newState) {
        if (!LightoSettings.enabled) return;

        ColorLightEngine engine = LightoClient.engine;
        if (engine == null || oldState == newState) return;

        // Only a changed block that is one of the blocks the last scan looked for can move a
        // scanned position, so a busy world (crops, redstone) does not force a rescan while the
        // player is dragging a colour.
        if (!scannedBlocks.isEmpty() && (scannedBlocks.contains(oldState.getBlock()) || scannedBlocks.contains(newState.getBlock()))) {
            WORLD_VERSION.incrementAndGet();
        }

        Level level = engine.level();
        BlockPos immutable = pos.immutable();

        boolean lightChanged = oldState.getLightEmission(level, immutable) != newState.getLightEmission(level, immutable) || oldState.getLightBlock(level, immutable) != newState.getLightBlock(level, immutable);
        boolean colorChanged = ColorLightColors.get(oldState) != ColorLightColors.get(newState)
                || ColorLightColors.brightness(oldState) != ColorLightColors.brightness(newState)
                || ColorLightColors.filterColor(oldState.getBlock()) != ColorLightColors.filterColor(newState.getBlock());

        if (!lightChanged && !colorChanged) return;

        engine.onBlockChanged(immutable.getX(), immutable.getY(), immutable.getZ());
        markChanged(engine.takeChanged());
    }

    public static void onColorsReloaded() {
        rescan();
    }

    /**
     * Returns the block the quick panel should edit: the targeted block first, then the block held
     * in the main hand.
     *
     * @return the block, or {@code null} when neither exists
     */
    public static @Nullable Block quickTarget() {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.level != null && minecraft.hitResult instanceof BlockHitResult hit) {
            BlockState state = minecraft.level.getBlockState(hit.getBlockPos());
            if (!state.isAir()) return state.getBlock();
        }

        if (minecraft.player != null) {
            ItemStack held = minecraft.player.getMainHandItem();
            if (held.getItem() instanceof BlockItem item) return item.getBlock();
        }
        return null;
    }

    /**
     * Opens the quick color panel. Only called after the caller checked that NarutoUI is loaded.
     *
     * @param parent the previous screen, or {@code null}
     * @param block  the block to edit
     */
    public static void openQuickPanel(@Nullable Screen parent, @NotNull Block block) {
        LightoQuickPanel.open(parent, block);
    }

    private static void onQuickKey() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.screen != null) return;

        Block block = quickTarget();
        if (block == null) {
            minecraft.player.displayClientMessage(Component.translatable("lighto.quick.no_target"), true);
            return;
        }
        if (!ModList.get().isLoaded("narutoui")) {
            minecraft.player.displayClientMessage(Component.translatable("lighto.quick.needs_narutoui"), false);
            return;
        }
        openQuickPanel(null, block);
    }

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

        ColorLightEngine engine = LightoClient.engine;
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
        drainRefresh(Long.MAX_VALUE);
    }

    /**
     * Drops every queued recompute and the cached scan. Called whenever the world or the light
     * storage is reset, so nothing from an old level can survive into a new one.
     */
    public static void resetRefresh() {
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

    private static void drainRefresh(long budgetNanos) {
        ColorLightEngine engine = LightoClient.engine;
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
            markChanged(engine.takeChanged());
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

    public static int rescan() {
        ColorLightEngine engine = LightoClient.engine;
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;

        if (engine == null || level == null || !LightoSettings.enabled) return 0;

        engine.clear();
        REBUILDS.clear();
        PENDING.clear();
        refreshBatchSize = 32;
        resetWorldQueue();

        int radius = Math.min(minecraft.options.renderDistance().get(), 32);
        int centerX = minecraft.player == null ? 0 : minecraft.player.chunkPosition().x;
        int centerZ = minecraft.player == null ? 0 : minecraft.player.chunkPosition().z;
        int count = 0;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                LevelChunk chunk = level.getChunkSource().getChunk(centerX + dx, centerZ + dz, false);
                if (chunk == null) continue;

                scanChunk(engine, chunk);
                count++;
            }
        }

        markChanged(engine.takeChanged());
        flushPending();
        return count;
    }

    private static void markChanged(@NotNull LongSet sections) {
        for (long key : sections) {
            PENDING_CHROMA.add(key);
        }
    }

    private static void flushPending() {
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
}
