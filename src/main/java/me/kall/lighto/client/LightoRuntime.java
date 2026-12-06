package me.kall.lighto.client;

import me.kall.lighto.compat.cheaplighting.DynamicLights;
import me.kall.lighto.config.LightoSettings;
import me.kall.lighto.edit.LightColorEditSession;
import me.kall.lighto.light.ColorChunk;
import me.kall.lighto.light.ColorLightEngine;
import me.kall.lighto.light.ColorStorage;
import me.kall.lighto.table.ColorLightColors;
import me.kall.lighto.table.LightColorStore;
import me.kall.lighto.table.LightColorTable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.event.TagsUpdatedEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * Client-side runtime: owns the light engine and turns Forge events into engine work.
 */
public final class LightoRuntime {
    @Nullable private static ColorLightEngine engine;

    private LightoRuntime() {}

    static @Nullable ColorLightEngine engine() {
        return engine;
    }

    public static int activeSections() {
        return ColorStorage.size();
    }

    /**
     * @return how many dynamic light sources Lighto currently mirrors from CheapLighting
     */
    public static int dynamicLights() {
        return DynamicLights.count();
    }

    static void onLevelLoad(LevelEvent.@NotNull Load event) {
        if (!(event.getLevel() instanceof Level level) || !level.isClientSide) {
            return;
        }

        engine = new ColorLightEngine(level);
        ColorStorage.clear();
        MeshRebuilder.reset();
        DynamicLights.reset();
        BlockRefresher.resetRefresh();
        ChunkWorkQueue.resetWorldQueue();
        LightColorEditSession.closeActive();
    }

    static void onLevelUnload(LevelEvent.Unload event) {
        if (engine != null && event.getLevel() == engine.level()) {
            LightColorEditSession.closeActive();
            engine.clear();
            BlockRefresher.resetRefresh();
            engine = null;
            MeshRebuilder.reset();
            DynamicLights.reset();
            ChunkWorkQueue.resetWorldQueue();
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
    static void onEnabledChanged(boolean enabled) {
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
            MeshRebuilder.invalidate(entry.getKey());
        }

        // Dynamic light tint is baked in the same way, and the snapshot is the only record of
        // where it landed: clear() queues exactly those sections instead of dropping them.
        DynamicLights.clear();
        DynamicLights.drainDirty(MeshRebuilder::invalidate);

        MeshRebuilder.reset();
        ChunkWorkQueue.resetWorldQueue();
        current.clear();
        BlockRefresher.resetRefresh();
    }

    /**
     * Re-publishes the color table once the client has received the block tags from the server.
     * Tag entries are expanded at merge time, so without this every {@code #tag} entry would stay
     * invisible until the next manual reload.
     */
    static void onTagsUpdated(@NotNull TagsUpdatedEvent event) {
        LightColorStore.invalidateTags();
        LightColorTable.republish();
        if (LightoSettings.enabled && engine != null && ColorStorage.size() > 0) rescan();
    }

    static void onClientTick(@NotNull TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;

        while (LightoKeys.QUICK_COLOR.consumeClick()) QuickColor.onKey();
        if (engine == null) return;

        LightColorEditSession.tickActive();
        if (!LightoSettings.enabled) return;

        ChunkWorkQueue.drain();
        DynamicLights.drainDirty(MeshRebuilder::enqueueDynamic);
        BlockRefresher.drain();

        MeshRebuilder.tick();
    }

    public static void onBlockChanged(BlockPos pos, BlockState oldState, BlockState newState) {
        if (!LightoSettings.enabled) return;

        ColorLightEngine engine = LightoRuntime.engine;
        if (engine == null || oldState == newState) return;

        BlockRefresher.bumpIfScanned(oldState, newState);

        Level level = engine.level();
        BlockPos immutable = pos.immutable();

        boolean lightChanged = oldState.getLightEmission(level, immutable) != newState.getLightEmission(level, immutable) || oldState.getLightBlock(level, immutable) != newState.getLightBlock(level, immutable);
        boolean colorChanged = ColorLightColors.get(oldState) != ColorLightColors.get(newState)
                || ColorLightColors.brightness(oldState) != ColorLightColors.brightness(newState)
                || ColorLightColors.filterColor(oldState.getBlock()) != ColorLightColors.filterColor(newState.getBlock());

        if (!lightChanged && !colorChanged) return;

        engine.onBlockChanged(immutable.getX(), immutable.getY(), immutable.getZ());
        MeshRebuilder.markChanged(engine.takeChanged());
    }

    static void onColorsReloaded() {
        rescan();
    }

    public static int rescan() {
        ColorLightEngine engine = LightoRuntime.engine;
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;

        if (engine == null || level == null || !LightoSettings.enabled) return 0;

        engine.clear();
        BlockRefresher.resetRefresh();
        MeshRebuilder.reset();
        ChunkWorkQueue.resetWorldQueue();

        int radius = Math.min(minecraft.options.renderDistance().get(), 32);
        int centerX = minecraft.player == null ? 0 : minecraft.player.chunkPosition().x;
        int centerZ = minecraft.player == null ? 0 : minecraft.player.chunkPosition().z;
        int count = 0;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                LevelChunk chunk = level.getChunkSource().getChunk(centerX + dx, centerZ + dz, false);
                if (chunk == null) continue;

                ChunkWorkQueue.scanChunk(engine, chunk);
                count++;
            }
        }

        MeshRebuilder.markChanged(engine.takeChanged());
        MeshRebuilder.flushPending();
        return count;
    }
}
