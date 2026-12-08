package me.kall.lighto.table;

import me.kall.lighto.table.io.LightColorFiles;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Holds the resource-pack layer and the user layer, and publishes their merge into {@link LightColors}.
 *
 * <p>Precedence, lowest to highest: built-in and resource packs, then the user table, then
 * {@link me.kall.lighto.api.LightoApi#putEmitter}. {@code null} values in the user layer remove a block from
 * the lower layers; {@code "replace": true} discards the lower layers entirely.
 */
public final class LightColorTable {
    private static volatile LightColorLayer base = new LightColorLayer();
    private static volatile LightColorLayer user = new LightColorLayer();
    private static volatile Object2IntMap<Block> derived = emptyDerived();
    private static volatile @Nullable Supplier<LightColorLayer> liveUserSource;
    private static final List<Runnable> RELOADED_LISTENERS = new ArrayList<>();

    private LightColorTable() {}

    public static @NotNull LightColorLayer base() {
        return base;
    }

    public static @NotNull LightColorLayer user() {
        return user;
    }

    /**
     * @return the colors derived from the installed mods' textures, below every table layer
     */
    public static @NotNull Object2IntMap<Block> derived() {
        return derived;
    }

    public static void setBase(@NotNull LightColorLayer layer) {
        base = layer;
        publish();
    }

    public static void setUser(@NotNull LightColorLayer layer) {
        user = layer;
        publish();
    }

    public static void setLayers(@NotNull LightColorLayer baseLayer, @NotNull LightColorLayer userLayer) {
        setLayers(baseLayer, userLayer, derived);
    }

    public static void setLayers(@NotNull LightColorLayer baseLayer, @NotNull LightColorLayer userLayer, @NotNull Object2IntMap<Block> derivedColors) {
        base = baseLayer;
        user = userLayer;
        derived = derivedColors;
        publish();
    }

    /**
     * Re-reads {@code config/lighto/light_colors.json} and publishes the result.
     */
    public static void reloadUser() {
        setUser(LightColorFiles.read(LightColorFiles.configPath()));
    }

    public static void saveUser() {
        LightColorFiles.write(LightColorFiles.configPath(), user);
    }

    /**
     * Registers the source of the live editor's user layer, so a resource reload keeps unflushed
     * edits alive. Pass {@code null} to clear it.
     *
     * @param source the source, or {@code null}
     */
    public static void setLiveUserSource(@Nullable Supplier<LightColorLayer> source) {
        liveUserSource = source;
    }

    /**
     * @return the live editor's user layer, or {@code null} when no editor session is open
     */
    public static @Nullable LightColorLayer liveUserLayer() {
        Supplier<LightColorLayer> source = liveUserSource;
        return source == null ? null : source.get();
    }

    /**
     * Registers a callback invoked after a resource reload published a new table.
     *
     * @param listener the listener
     */
    public static void addReloadedListener(@NotNull Runnable listener) {
        RELOADED_LISTENERS.add(listener);
    }

    /**
     * Notifies every reloaded listener. Called by {@link LightColorReloadListener} after publishing.
     */
    public static void notifyReloaded() {
        for (Runnable listener : List.copyOf(RELOADED_LISTENERS)) {
            listener.run();
        }
    }

    /**
     * Re-publishes the merged table without changing either layer. Needed after the client receives
     * block tags, because tag entries are expanded at merge time.
     */
    public static void republish() {
        publish();
    }

    private static void publish() {
        ColorTableMerger.Merged merged = ColorTableMerger.merge(base, user);
        LightColors.publish(new ColorSnapshot(merged.emitters(), merged.filters(), merged.brightness()));
    }

    private static @NotNull Object2IntMap<Block> emptyDerived() {
        Object2IntOpenHashMap<Block> map = new Object2IntOpenHashMap<>();
        map.defaultReturnValue(-1);
        return map;
    }
}
