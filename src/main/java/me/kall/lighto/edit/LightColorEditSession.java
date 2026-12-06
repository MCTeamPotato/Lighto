package me.kall.lighto.edit;

import me.kall.lighto.table.ColorTableMerger;
import me.kall.lighto.table.io.LightColorFiles;
import me.kall.lighto.table.BlockIds;
import me.kall.lighto.table.LightColors;
import me.kall.lighto.table.LightColorEntry;
import me.kall.lighto.table.LightColorLayer;
import me.kall.lighto.table.LightColorTable;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

/**
 * A live editing session over the user color layer.
 *
 * <p>Every edit is applied to the layer and published immediately: there is no draft copy and no
 * apply step. Affected blocks are recomputed through {@link #setRefreshHook}, so a color
 * change only touches the light it actually affects. Edits are saved one second after the last
 * change, and the save is flushed when the session closes or the world unloads.
 *
 * <p>The session is UI-agnostic. It never references NarutoUI, and both the command line and the
 * screens drive the same instance.
 */
public final class LightColorEditSession implements AutoCloseable {
    private static final long SAVE_DELAY_MS = 1000L;
    private static volatile @Nullable LightColorEditSession active;
    private static volatile Consumer<Collection<Block>> refreshHook = blocks -> {};

    private final LightColorLayer initial;
    private final EditHistory history = new EditHistory();
    private LightColorLayer user;
    private ColorTableMerger.Merged lastPublished;

    private long saveAt;
    private boolean deferred;
    private final List<Runnable> listeners = new ArrayList<>();

    private LightColorEditSession() {
        this.initial = LightColorTable.user().copy();
        this.user = this.initial.copy();
        this.lastPublished = ColorTableMerger.merge(LightColorTable.base(), this.user);
    }

    /**
     * Returns the active session, creating one when needed.
     *
     * @return the session
     */
    public static synchronized @NotNull LightColorEditSession open() {
        if (active == null) active = new LightColorEditSession();
        LightColorTable.setLiveUserSource(() -> {
            LightColorEditSession session = active;
            return session == null ? null : session.layer().copy();
        });
        return active;
    }

    /**
     * Returns the active session without creating one.
     *
     * @return the session, or {@code null}
     */
    public static synchronized @Nullable LightColorEditSession active() {
        return active;
    }

    /**
     * Registers the callback that recomputes the light of the blocks an edit changed.
     *
     * @param hook the hook, or {@code null} to restore the no-op
     */
    public static void setRefreshHook(@Nullable Consumer<Collection<Block>> hook) {
        refreshHook = hook == null ? blocks -> {} : hook;
    }

    /**
     * Flushes and drops the active session. Called when the world unloads.
     */
    public static synchronized void closeActive() {
        LightColorEditSession session = active;
        active = null;
        LightColorTable.setLiveUserSource(null);
        if (session != null) session.close();
    }

    /**
     * Flushes a pending autosave of the active session. Called every client tick.
     */
    public static void tickActive() {
        LightColorEditSession session = active;
        if (session != null) session.tick();
    }

    /**
     * Registers a listener invoked after every edit, undo, redo and discard.
     *
     * @param listener the listener
     * @return this session, for chaining
     */
    public synchronized @NotNull LightColorEditSession onChange(@NotNull Runnable listener) {
        this.listeners.add(listener);
        return this;
    }

    /**
     * Removes a previously registered listener.
     *
     * @param listener the listener
     */
    public synchronized void removeOnChange(@NotNull Runnable listener) {
        this.listeners.remove(listener);
    }

    public @NotNull EditHistory history() {
        return this.history;
    }

    /**
     * Returns the live user layer. Callers must not mutate it directly.
     *
     * @return the layer
     */
    public @NotNull LightColorLayer layer() {
        return this.user;
    }

    /**
     * Sets the emitter color of a block, keeping its spread.
     *
     * @param block the block
     * @param rgb   the new hue
     */
    public void setEmitterColor(@NotNull Block block, int rgb) {
        this.mutate(() -> {
            float spread = this.user.emitters().containsKey(block)
                    ? this.user.emitters().get(block).brightness()
                    : LightColorEntry.DEFAULT_BRIGHTNESS;
            this.user.putEmitter(block, LightColorEntry.of(rgb, spread));
        }, "emitter:" + BlockIds.idOf(block));
    }

    /**
     * Sets the spread multiplier of a light, creating a user entry when the color still comes from
     * the lower layers.
     *
     * @param block  the block
     * @param spread multiplier in {@code 0..2}
     */
    public void setSpread(@NotNull Block block, float spread) {
        LightColorEntry existing = this.user.emitters().get(block);
        int rgb = existing != null ? existing.rgb() : LightColors.emitterColor(block);
        if (rgb < 0) return;

        this.mutate(() -> this.user.putEmitter(block, LightColorEntry.of(rgb, spread)),
                "spread:" + BlockIds.idOf(block));
    }

    /**
     * Sets the filter color of a block.
     *
     * @param block the block
     * @param rgb   the new hue
     */
    public void setFilterColor(@NotNull Block block, int rgb) {
        this.mutate(() -> {
            float spread = this.user.filters().containsKey(block)
                    ? this.user.filters().get(block).brightness()
                    : LightColorEntry.DEFAULT_BRIGHTNESS;
            this.user.putFilter(block, LightColorEntry.of(rgb, spread));
        }, "filter:" + BlockIds.idOf(block));
    }

    /**
     * Adds or replaces a filter entry.
     *
     * @param block the block
     * @param rgb   the hue
     */
    public void enableFilter(@NotNull Block block, int rgb) {
        this.setFilterColor(block, rgb);
    }

    /**
     * Removes the user filter entry, revealing the lower layers.
     *
     * @param block the block
     */
    public void disableFilter(@NotNull Block block) {
        this.mutate(() -> this.user.clearFilter(block), "filter:" + BlockIds.idOf(block));
    }

    /**
     * Masks the filter role: light passing through the block is no longer tinted, even when a
     * resource pack defines a filter for it.
     *
     * @param block the block
     */
    public void maskFilter(@NotNull Block block) {
        this.mutate(() -> this.user.removeFilter(block), null);
    }

    /**
     * Adds a block to the table.
     *
     * @param block    the block
     * @param emitter  {@code true} for the emitter role, {@code false} for the filter role
     * @param rgb      the hue
     */
    public void addBlock(@NotNull Block block, boolean emitter, int rgb) {
        this.mutate(() -> {
            if (emitter) this.user.putEmitter(block, LightColorEntry.of(rgb));
            else this.user.putFilter(block, LightColorEntry.of(rgb));
        }, null);
    }

    /**
     * Drops every user entry of a block, so the resource packs and built-in table show through.
     *
     * <p>Unlike {@link #mask(Block)}, this does not block lower layers: it is "restore default".
     *
     * @param block the block
     */
    public void resetToDefault(@NotNull Block block) {
        this.mutate(() -> {
            this.user.clearEmitter(block);
            this.user.clearFilter(block);
        }, null);
    }

    /**
     * Masks a block: the user layer writes {@code null} for both roles, so neither the resource
     * packs nor the built-in table can color it any more.
     *
     * <p>Unlike {@link #resetToDefault(Block)}, this is "never color this block", not "use defaults".
     *
     * @param block the block
     */
    public void mask(@NotNull Block block) {
        this.mutate(() -> {
            this.user.removeEmitter(block);
            this.user.removeFilter(block);
        }, null);
    }

    /**
     * Drops every user entry.
     */
    public void resetAll() {
        this.mutate(() -> this.user.clear(), null);
    }

    /**
     * Runs several edits as one undo step and one light refresh.
     *
     * @param work the edits
     */
    public synchronized void batch(@NotNull Runnable work) {
        this.history.beginGroup();
        this.deferred = true;
        try {
            work.run();
        } finally {
            this.deferred = false;
            this.history.endGroup();
            this.publish();
            this.markDirty();
            this.notifyChanged();
        }
    }

    /**
     * Replaces the whole user layer. Used by the legacy editor so its apply button writes through
     * the session instead of racing the autosave with its own file write.
     *
     * @param layer      the new user layer
     * @param recordUndo whether the replacement can be undone
     */
    public synchronized void replaceUser(@NotNull LightColorLayer layer, boolean recordUndo) {
        LightColorLayer before = this.user.copy();
        LightColorLayer after = layer.copy();
        this.user = after.copy();

        if (recordUndo) {
            this.history.push(new EditHistory.Command() {
                @Override
                public void apply() {
                    LightColorEditSession.this.user = after.copy();
                }

                @Override
                public void revert() {
                    LightColorEditSession.this.user = before.copy();
                }
            }, null);
        }

        this.publish();
        this.markDirty();
        this.notifyChanged();
    }

    /**
     * Restores the layer to the snapshot taken when the session opened.
     *
     * <p>Discard is not part of the undo history: it clears the history and saves immediately, so
     * there is nothing left to undo afterwards.
     */
    public synchronized void discard() {
        this.user = this.initial.copy();
        this.history.clear();
        this.publish();
        this.saveNow();
        this.notifyChanged();
    }

    /**
     * Reverts the last edit and keeps it for redo.
     *
     * @return {@code true} when something was undone
     */
    public synchronized boolean undo() {
        if (!this.history.undo()) return false;
        this.publish();
        this.markDirty();
        this.notifyChanged();
        return true;
    }

    /**
     * Re-applies the last undone edit.
     *
     * @return {@code true} when something was redone
     */
    public synchronized boolean redo() {
        if (!this.history.redo()) return false;
        this.publish();
        this.markDirty();
        this.notifyChanged();
        return true;
    }

    public boolean canUndo() {
        return this.history.canUndo();
    }

    public boolean canRedo() {
        return this.history.canRedo();
    }

    /**
     * Saves immediately.
     */
    public synchronized void flush() {
        this.saveNow();
    }

    @Override
    public synchronized void close() {
        this.saveNow();
        this.history.clear();
        this.listeners.clear();
        synchronized (LightColorEditSession.class) {
            if (active == this) {
                active = null;
                LightColorTable.setLiveUserSource(null);
            }
        }
    }

    private synchronized void mutate(@NotNull Runnable change, @Nullable String mergeKey) {
        LightColorLayer before = this.user.copy();
        change.run();
        LightColorLayer after = this.user.copy();

        this.history.push(new EditHistory.Command() {
            @Override
            public void apply() {
                LightColorEditSession.this.user = after.copy();
            }

            @Override
            public void revert() {
                LightColorEditSession.this.user = before.copy();
            }
        }, mergeKey);

        if (!this.deferred) {
            this.publish();
            this.markDirty();
            this.notifyChanged();
        }
    }

    private synchronized void publish() {
        ColorTableMerger.Merged before = this.lastPublished;
        LightColorTable.setUser(this.user);
        ColorTableMerger.Merged after = ColorTableMerger.merge(LightColorTable.base(), this.user);
        this.lastPublished = after;
        refreshHook.accept(ColorTableMerger.changedBlocks(before, after));
    }

    private synchronized void tick() {
        if (this.saveAt > 0L && System.currentTimeMillis() >= this.saveAt) {
            this.saveNow();
        }
    }

    private void markDirty() {
        this.saveAt = System.currentTimeMillis() + SAVE_DELAY_MS;
    }

    private void saveNow() {
        this.saveAt = 0L;
        LightColorFiles.write(LightColorFiles.configPath(), this.user);
    }

    private void notifyChanged() {
        for (Runnable listener : List.copyOf(this.listeners)) {
            listener.run();
        }
    }
}
