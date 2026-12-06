package me.kall.lighto.light;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.jetbrains.annotations.NotNull;

/**
 * The propagated light field: one {@link ColorChunk} per section, plus the per-cell level arrays.
 */
final class LightField {
    private final LongOpenHashSet dirtySections = new LongOpenHashSet();

    private long cachedKey = Long.MIN_VALUE;
    private ColorChunk cachedChunk;

    ColorChunk chunk(long key) {
        if (key == this.cachedKey) return this.cachedChunk;

        ColorChunk chunk = ColorStorage.get(key);
        this.cachedKey = key;
        this.cachedChunk = chunk;
        return chunk;
    }

    int getPacked(long key) {
        return this.getPacked(BlockPos.getX(key), BlockPos.getY(key), BlockPos.getZ(key));
    }

    int getPacked(int x, int y, int z) {
        ColorChunk chunk = this.chunk(SectionPos.asLong(x >> 4, y >> 4, z >> 4));
        return chunk == null ? 0 : chunk.levels[ColorChunk.index(x, y, z)] & ColorChunk.PACKED_MASK;
    }

    void setPacked(int x, int y, int z, int packed) {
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
    void setPacked(@NotNull ColorChunk chunk, long sectionKey, int index, int packed) {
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

    void invalidateCache(long key) {
        if (this.cachedKey == key) {
            this.cachedKey = Long.MIN_VALUE;
            this.cachedChunk = null;
        }
    }

    void markDirty(long sectionKey) {
        this.dirtySections.add(sectionKey);
    }

    @NotNull LongSet takeChanged() {
        if (this.dirtySections.isEmpty()) return LongSets.emptySet();

        LongOpenHashSet changed = new LongOpenHashSet(this.dirtySections.size());
        for (long key : this.dirtySections) {
            ColorChunk chunk = ColorStorage.get(key);

            if (chunk == null) {
                // The section is already gone (it unloaded); there is nothing left to rebuild.
                this.invalidateCache(key);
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
                this.invalidateCache(key);
            }
        }

        this.dirtySections.clear();
        return changed;
    }

    void clear() {
        this.dirtySections.clear();
        this.cachedKey = Long.MIN_VALUE;
        this.cachedChunk = null;
    }
}
