package me.kall.lighto.color;

import net.minecraft.core.SectionPos;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class ColorStorage {
    private static final ConcurrentHashMap<Long, ColorChunk> CHUNKS = new ConcurrentHashMap<>();

    private ColorStorage() {}

    public static ColorChunk get(long sectionKey) {
        return CHUNKS.get(sectionKey);
    }

    static ColorChunk getOrCreate(long sectionKey) {
        return CHUNKS.computeIfAbsent(sectionKey, key -> new ColorChunk());
    }

    static void put(long sectionKey, ColorChunk chunk) {
        CHUNKS.put(sectionKey, chunk);
    }

    static void remove(long sectionKey) {
        CHUNKS.remove(sectionKey);
    }

    public static int getBlock(int x, int y, int z) {
        ColorChunk chunk = CHUNKS.get(SectionPos.asLong(x >> 4, y >> 4, z >> 4));
        return chunk == null ? 0 : chunk.get(x, y, z);
    }

    public static int size() {
        return CHUNKS.size();
    }

    @Contract(pure = true)
    public static @NotNull Set<Map.Entry<Long, ColorChunk>> entries() {
        return CHUNKS.entrySet();
    }

    public static void clear() {
        CHUNKS.clear();
    }
}
