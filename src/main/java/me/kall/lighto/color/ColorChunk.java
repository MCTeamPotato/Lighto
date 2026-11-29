package me.kall.lighto.color;

public final class ColorChunk {
    static final int SIZE = 4096;

    final short[] levels = new short[SIZE];
    final short[] meta = new short[SIZE];

    int count;

    public int get(int x, int y, int z) {
        return this.levels[index(x, y, z)] & 0xFFF;
    }

    static int index(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | (x & 15);
    }
}
