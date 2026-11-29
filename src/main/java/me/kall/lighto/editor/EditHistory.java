package me.kall.lighto.editor;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Undo/redo stack for color edits.
 *
 * <p>Deliberately plain Java: the data layer must keep working when NarutoUI is not installed, so
 * this class does not share the UI library's undo stack. A command is a pair of closures over the
 * user layer; the history only decides what to run and when.
 *
 * <p>Two grouping mechanisms exist:
 * <ul>
 *     <li>{@link #push(Command, String)} with a merge key folds a continuous interaction (dragging a
 *     slider) into one undo step;</li>
 *     <li>{@link #beginGroup()} / {@link #endGroup()} fold several distinct edits (a batch fill) into
 *     one undo step.</li>
 * </ul>
 */
public final class EditHistory {
    /**
     * One reversible edit.
     */
    public interface Command {
        /**
         * Applies the edit. Called for redo and for the first, already-applied edit of a group.
         */
        void apply();

        /**
         * Reverts the edit.
         */
        void revert();
    }

    private static final class Entry {
        private final Command command;
        private final @Nullable String mergeKey;
        private long time;

        private Entry(Command command, @Nullable String mergeKey, long time) {
            this.command = command;
            this.mergeKey = mergeKey;
            this.time = time;
        }
    }

    private final Deque<Entry> undo = new ArrayDeque<>();
    private final Deque<Entry> redo = new ArrayDeque<>();
    private final Deque<List<Command>> groups = new ArrayDeque<>();

    private int maxDepth = 200;
    private long mergeWindowMs = 400L;
    private @Nullable Runnable listener;

    /**
     * Sets the maximum number of undo steps kept.
     *
     * @param maxDepth the depth, at least one
     * @return this history, for chaining
     */
    public @NotNull EditHistory maxDepth(int maxDepth) {
        this.maxDepth = Math.max(1, maxDepth);
        this.trim();
        return this;
    }

    /**
     * Sets the time window in which two edits with the same merge key are folded together.
     *
     * @param mergeWindowMs window in milliseconds, {@code 0} disables merging
     * @return this history, for chaining
     */
    public @NotNull EditHistory mergeWindow(long mergeWindowMs) {
        this.mergeWindowMs = Math.max(0L, mergeWindowMs);
        return this;
    }

    /**
     * Registers a listener invoked whenever the stack changes.
     *
     * @param listener the listener, or {@code null}
     * @return this history, for chaining
     */
    public @NotNull EditHistory onChange(@Nullable Runnable listener) {
        this.listener = listener;
        return this;
    }

    /**
     * Records an edit that has already been applied.
     *
     * @param command  the edit
     * @param mergeKey key used to fold continuous edits, or {@code null}
     */
    public void push(@NotNull Command command, @Nullable String mergeKey) {
        if (!this.groups.isEmpty()) {
            this.groups.peek().add(command);
            return;
        }

        long now = System.currentTimeMillis();
        if (mergeKey != null && this.mergeWindowMs > 0L && !this.undo.isEmpty()) {
            Entry last = this.undo.peekLast();
            if (mergeKey.equals(last.mergeKey) && now - last.time <= this.mergeWindowMs) {
                Command merged = new Command() {
                    @Override
                    public void apply() {
                        command.apply();
                    }

                    @Override
                    public void revert() {
                        last.command.revert();
                    }
                };
                this.undo.removeLast();
                this.undo.addLast(new Entry(merged, mergeKey, now));
                this.redo.clear();
                this.notifyChanged();
                return;
            }
        }

        this.undo.addLast(new Entry(command, mergeKey, now));
        this.redo.clear();
        this.trim();
        this.notifyChanged();
    }

    /**
     * Starts a group. Edits pushed until the matching {@link #endGroup()} become one undo step.
     */
    public void beginGroup() {
        this.groups.push(new ArrayList<>());
    }

    /**
     * Closes the innermost group.
     */
    public void endGroup() {
        if (this.groups.isEmpty()) return;

        List<Command> commands = this.groups.pop();
        if (commands.isEmpty()) return;

        Command composite = composite(commands);
        if (!this.groups.isEmpty()) {
            this.groups.peek().add(composite);
            return;
        }

        this.undo.addLast(new Entry(composite, null, System.currentTimeMillis()));
        this.redo.clear();
        this.trim();
        this.notifyChanged();
    }

    /**
     * Reverts the most recent edit.
     *
     * @return {@code true} when something was undone
     */
    public boolean undo() {
        if (this.groups.isEmpty() && !this.undo.isEmpty()) {
            Entry entry = this.undo.removeLast();
            entry.command.revert();
            this.redo.addLast(entry);
            this.notifyChanged();
            return true;
        }
        return false;
    }

    /**
     * Re-applies the most recently undone edit.
     *
     * @return {@code true} when something was redone
     */
    public boolean redo() {
        if (this.groups.isEmpty() && !this.redo.isEmpty()) {
            Entry entry = this.redo.removeLast();
            entry.command.apply();
            this.undo.addLast(entry);
            this.notifyChanged();
            return true;
        }
        return false;
    }

    public boolean canUndo() {
        return this.groups.isEmpty() && !this.undo.isEmpty();
    }

    public boolean canRedo() {
        return this.groups.isEmpty() && !this.redo.isEmpty();
    }

    public int depth() {
        return this.undo.size();
    }

    /**
     * Drops every edit and every open group.
     */
    public void clear() {
        this.undo.clear();
        this.redo.clear();
        this.groups.clear();
        this.notifyChanged();
    }

    private void trim() {
        while (this.undo.size() > this.maxDepth) {
            this.undo.removeFirst();
        }
    }

    private void notifyChanged() {
        if (this.listener != null) this.listener.run();
    }

    private static @NotNull Command composite(@NotNull List<Command> commands) {
        List<Command> copy = List.copyOf(commands);
        return new Command() {
            @Override
            public void apply() {
                for (Command command : copy) command.apply();
            }

            @Override
            public void revert() {
                for (int index = copy.size() - 1; index >= 0; index--) copy.get(index).revert();
            }
        };
    }
}
