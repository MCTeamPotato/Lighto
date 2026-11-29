package me.kall.lighto.editor;

import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;

/**
 * A complete, read-only description of how one block is colored.
 *
 * <p>Both roles are described independently because a single block can be a light source and a
 * filter at the same time: stained glass filters light, and a mod may also make it emit. The record
 * never references NarutoUI, so the data layer keeps working when the editor is not installed.
 *
 * @param block            the block
 * @param emission         the vanilla light emission of its default state
 * @param emitterRgb       emitter hue, or {@code -1} when the block is not a light
 * @param spread           color spread multiplier, meaningful only when {@code emitterRgb >= 0}
 * @param emitterSource    where the emitter color comes from
 * @param emitterMasked    whether the user layer hides this block from the emitter table
 * @param emitterApiLocked whether another mod registered the emitter color through the API
 * @param filterRgb        filter hue, or {@code -1} when the block is not a filter
 * @param filterSource     where the filter color comes from
 * @param filterMasked     whether the user layer hides this block from the filter table
 * @param filterApiLocked  whether another mod registered the filter color through the API
 * @param state            overall state used by the editor badges
 */
public record LightColorRecord(Block block, int emission,
                               int emitterRgb, float spread, Source emitterSource,
                               boolean emitterMasked, boolean emitterApiLocked,
                               int filterRgb, Source filterSource,
                               boolean filterMasked, boolean filterApiLocked,
                               State state) {
    /**
     * Where a role value comes from, lowest priority first.
     */
    public enum Source {
        /** Resource packs or the built-in table. */
        BASE,
        /** An explicit entry in the user layer. */
        USER,
        /** A whole-tag entry in the user layer. */
        TAG,
        /** Registered by another mod through {@code ColorLightColors}. */
        API
    }

    /**
     * Overall editor state of a block.
     */
    public enum State {
        /** Nothing is configured and the block is not a light. */
        DEFAULT,
        /** Configured, and the value differs from the lower layers. */
        MODIFIED,
        /** Configured and not present in the lower layers. */
        ADDED,
        /** The user layer explicitly masks the block. */
        MASKED,
        /** Another mod controls at least one role, so the editor cannot change it. */
        API_LOCKED
    }

    /**
     * Returns whether the block currently has an emitter color.
     *
     * @return {@code true} when {@link #emitterRgb()} is not negative
     */
    public boolean hasEmitter() {
        return this.emitterRgb >= 0;
    }

    /**
     * Returns whether the block currently has a filter color.
     *
     * @return {@code true} when {@link #filterRgb()} is not negative
     */
    public boolean hasFilter() {
        return this.filterRgb >= 0;
    }

    /**
     * Returns whether the block emits vanilla light, so a color would have a visible effect.
     *
     * @return {@code true} when {@link #emission()} is positive
     */
    public boolean lit() {
        return this.emission > 0;
    }

    /**
     * Returns whether the editor may modify this block.
     *
     * @return {@code false} when another mod controls either role
     */
    public boolean editable() {
        return !this.emitterApiLocked && !this.filterApiLocked;
    }

    /**
     * Returns a copy with a different emitter color, keeping the spread.
     *
     * @param rgb the new hue, or {@code -1} to drop the role
     * @return the copy
     */
    public @NotNull LightColorRecord withEmitter(int rgb) {
        return new LightColorRecord(this.block, this.emission, rgb, this.spread,
                this.emitterSource, this.emitterMasked, this.emitterApiLocked,
                this.filterRgb, this.filterSource, this.filterMasked, this.filterApiLocked, this.state);
    }
}
