package me.kall.lighto.color;

public final class ColorChunk {
    static final int SIZE = 4096;

    /**
     * Bits per channel in {@link #levels}. Three 5-bit channels use 15 of the 16 bits a
     * {@code short} offers; the sign bit is never set because the maximum packed value is 32767.
     */
    public static final int CHANNEL_BITS = 5;
    public static final int CHANNEL_MAX = (1 << CHANNEL_BITS) - 1;
    public static final int PACKED_MASK = (1 << (CHANNEL_BITS * 3)) - 1;

    /**
     * One block of vanilla light is two 5-bit units. The field therefore keeps the same
     * 15-block reach as the 4-bit layout while offering twice the gradient resolution.
     */
    public static final int STEP = 2;

    final short[] levels = new short[SIZE];
    final short[] meta = new short[SIZE];

    int count;

    public int get(int x, int y, int z) {
        return this.levels[index(x, y, z)] & PACKED_MASK;
    }

    public static int pack(int red, int green, int blue) {
        return red | green << CHANNEL_BITS | blue << (CHANNEL_BITS * 2);
    }

    public static int red(int packed) {
        return packed & CHANNEL_MAX;
    }

    public static int green(int packed) {
        return packed >> CHANNEL_BITS & CHANNEL_MAX;
    }

    public static int blue(int packed) {
        return packed >> (CHANNEL_BITS * 2) & CHANNEL_MAX;
    }

    static int index(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | (x & 15);
    }
}
