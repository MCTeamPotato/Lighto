package me.kall.lighto.table;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import org.jetbrains.annotations.NotNull;

/**
 * The entries of one key type in one layer, plus the keys that were explicitly removed.
 *
 * <p>Removal is tracked separately from absence so a higher layer can mask a lower one.
 */
final class EntryMap<K> {
    private final Object2ObjectMap<K, LightColorEntry> entries = new Object2ObjectOpenHashMap<>();
    private final ObjectOpenHashSet<K> removed = new ObjectOpenHashSet<>();

    @NotNull Object2ObjectMap<K, LightColorEntry> entries() {
        return this.entries;
    }

    @NotNull ObjectSet<K> removed() {
        return this.removed;
    }

    void put(@NotNull K key, @NotNull LightColorEntry entry) {
        this.removed.remove(key);
        this.entries.put(key, entry);
    }

    void remove(@NotNull K key) {
        this.entries.remove(key);
        this.removed.add(key);
    }

    void clearEntry(@NotNull K key) {
        this.entries.remove(key);
        this.removed.remove(key);
    }

    void clear() {
        this.entries.clear();
        this.removed.clear();
    }

    boolean isEmpty() {
        return this.entries.isEmpty() && this.removed.isEmpty();
    }

    void copyTo(@NotNull EntryMap<K> target) {
        target.entries.putAll(this.entries);
        target.removed.addAll(this.removed);
    }
}
