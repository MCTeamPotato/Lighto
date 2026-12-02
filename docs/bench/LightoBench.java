import java.util.Arrays;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Standalone benchmark for Lighto's client-side hot paths.
 *
 * <p>It replicates the real data shapes (a {@code ConcurrentHashMap} keyed by a packed section
 * long, {@code short[4096]} cells, the 6-neighbour increase/decrease waves, the 2x2x1 corner
 * average) without Minecraft on the classpath, so block-state lookups are excluded and every
 * number below is a lower bound for the in-game cost.
 *
 * <p>Note: this harness still models the 4-bit layout. Production switched to 5-bit in 2026-12;
 * the relative numbers remain representative, but the packed constants here are not the shipping
 * ones. Update the masks before using it as an equivalence test for the 5-bit engine.
 *
 * <p>Build and run with the same runtime the game uses:
 * <pre>
 * javac --release 17 -d out LightoBench.java
 * java -Xmx1g -XX:+UseG1GC -cp out LightoBench
 * </pre>
 */
public final class LightoBench {
    static final int SIZE = 4096;      // one 16^3 section
    static final int R = 24;           // 48^3 probe volume = 3x3x3 sections

    // ------------------------------------------------------------------ storage

    static final class Sec {
        final short[] levels = new short[SIZE];
        final short[] meta = new short[SIZE];
    }

    static final ConcurrentHashMap<Long, Sec> MAP = new ConcurrentHashMap<>();
    static final Sec[] DIRECT = new Sec[64];        // direct-mapped 4x4x4 section cache
    static long cacheKey = Long.MIN_VALUE;
    static Sec cacheSec;

    static Sec sec(long key) {
        if (key == cacheKey) return cacheSec;
        Sec s = MAP.get(key);
        cacheKey = key;
        cacheSec = s;
        return s;
    }

    static Sec secDirect(int sx, int sy, int sz) {
        return DIRECT[((sx + 2) & 3) * 16 + ((sy + 2) & 3) * 4 + ((sz + 2) & 3)];
    }

    static long key(int sx, int sy, int sz) {
        return ((long) (sx & 0x3FFFFF) << 42) | ((long) (sy & 0xFFFFF) << 20) | (sz & 0xFFFFF);
    }

    static int index(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | (x & 15);
    }

    static int getPacked(int x, int y, int z) {
        Sec s = sec(key(x >> 4, y >> 4, z >> 4));
        return s == null ? 0 : s.levels[index(x, y, z)] & 0xFFF;
    }

    static void setPacked(int x, int y, int z, int packed) {
        long k = key(x >> 4, y >> 4, z >> 4);
        Sec s = sec(k);
        if (s == null) {
            if (packed == 0) return;
            s = new Sec();
            MAP.put(k, s);
            cacheKey = k;
            cacheSec = s;
        }
        s.levels[index(x, y, z)] = (short) packed;
    }

    static int metaOf(int x, int y, int z) {
        Sec s = sec(key(x >> 4, y >> 4, z >> 4));
        return s == null ? 0x8000 : s.meta[index(x, y, z)] | 0x8000;
    }

    // ------------------------------------------------------------- propagation

    static final long[] QUEUE = new long[1 << 20];
    static final int[] QUEUE_LEVEL = new int[1 << 20];
    static int head, tail;

    static void enqueue(long v) {
        QUEUE[tail++] = v;
    }

    static void enqueue(long v, int level) {
        QUEUE[tail] = v;
        QUEUE_LEVEL[tail] = level;
        tail++;
    }

    static long asLong(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (y & 0xFFF) << 26) | (z & 0x3FFFFFF);
    }

    static int x(long v) { return (int) (v >> 38); }
    static int y(long v) { return (int) (v << 26 >> 52); }
    static int z(long v) { return (int) (v << 38 >> 38); }

    static final int[] DX = {1, -1, 0, 0, 0, 0};
    static final int[] DY = {0, 0, 1, -1, 0, 0};
    static final int[] DZ = {0, 0, 0, 0, 1, -1};

    static boolean useDirect;
    static boolean skipMeta;

    static int packedAt(int x, int y, int z) {
        if (!useDirect) return getPacked(x, y, z);
        Sec s = secDirect(x >> 4, y >> 4, z >> 4);
        return s == null ? 0 : s.levels[index(x, y, z)] & 0xFFF;
    }

    static int metaAt(int x, int y, int z) {
        if (skipMeta) return 0x8000;
        if (!useDirect) return metaOf(x, y, z);
        Sec s = secDirect(x >> 4, y >> 4, z >> 4);
        return s == null ? 0x8000 : s.meta[index(x, y, z)] | 0x8000;
    }

    static long increase() {
        long visits = 0;
        while (head < tail) {
            long k = QUEUE[head++];
            int packed = packedAt(x(k), y(k), z(k));
            if (packed == 0) continue;
            int bx = x(k), by = y(k), bz = z(k);

            for (int d = 0; d < 6; d++) {
                int nx = bx + DX[d], ny = by + DY[d], nz = bz + DZ[d];
                if (nx < -R || ny < -R || nz < -R || nx >= R || ny >= R || nz >= R) continue;
                visits++;

                int m = metaAt(nx, ny, nz);
                int lightBlock = m & 15;
                if (lightBlock == 15) continue;

                int base = Math.max(1, lightBlock);
                int r = (packed & 15) - base - (m >> 4 & 3);
                int g = (packed >> 4 & 15) - base - (m >> 6 & 3);
                int b = (packed >> 8 & 15) - base - (m >> 8 & 3);
                if (r <= 0 && g <= 0 && b <= 0) continue;

                int cur = packedAt(nx, ny, nz);
                int merged = Math.max(cur & 15, Math.max(r, 0))
                        | Math.max(cur >> 4 & 15, Math.max(g, 0)) << 4
                        | Math.max(cur >> 8 & 15, Math.max(b, 0)) << 8;
                if (merged != cur) {
                    setPacked(nx, ny, nz, merged);
                    enqueue(asLong(nx, ny, nz));
                }
            }
        }
        return visits;
    }

    /**
     * Same wave as {@link #increase()}, but the section is resolved once per neighbour visit
     * instead of once for meta and once for the level. This is what the shipping engine does after
     * the 2026-11 refactor; the two numbers bound the gain.
     */
    static long increaseFused() {
        long visits = 0;
        while (head < tail) {
            long k = QUEUE[head++];
            int packed = packedAt(x(k), y(k), z(k));
            if (packed == 0) continue;
            int bx = x(k), by = y(k), bz = z(k);

            for (int d = 0; d < 6; d++) {
                int nx = bx + DX[d], ny = by + DY[d], nz = bz + DZ[d];
                if (nx < -R || ny < -R || nz < -R || nx >= R || ny >= R || nz >= R) continue;
                visits++;

                Sec s = sec(key(nx >> 4, ny >> 4, nz >> 4));
                int idx = index(nx, ny, nz);
                int m = s == null ? 0x8000 : s.meta[idx] | 0x8000;
                int lightBlock = m & 15;
                if (lightBlock == 15) continue;

                int base = Math.max(1, lightBlock);
                int r = (packed & 15) - base - (m >> 4 & 3);
                int g = (packed >> 4 & 15) - base - (m >> 6 & 3);
                int b = (packed >> 8 & 15) - base - (m >> 8 & 3);
                if (r <= 0 && g <= 0 && b <= 0) continue;

                int cur = s == null ? 0 : s.levels[idx] & 0xFFF;
                int merged = Math.max(cur & 15, Math.max(r, 0))
                        | Math.max(cur >> 4 & 15, Math.max(g, 0)) << 4
                        | Math.max(cur >> 8 & 15, Math.max(b, 0)) << 8;
                if (merged != cur) {
                    setPacked(nx, ny, nz, merged);
                    enqueue(asLong(nx, ny, nz));
                }
            }
        }
        return visits;
    }

    /**
     * Same wave as {@link #decrease()}, with the section resolved once per neighbour instead of
     * once for the read and once for the write.
     */
    static long decreaseFused() {
        long visits = 0;
        while (head < tail) {
            long k = QUEUE[head];
            int old = QUEUE_LEVEL[head];
            head++;

            int bx = x(k), by = y(k), bz = z(k);
            for (int d = 0; d < 6; d++) {
                int nx = bx + DX[d], ny = by + DY[d], nz = bz + DZ[d];
                if (nx < -R || ny < -R || nz < -R || nx >= R || ny >= R || nz >= R) continue;
                visits++;

                long sectionKey = key(nx >> 4, ny >> 4, nz >> 4);
                Sec s = sec(sectionKey);
                if (s == null) continue;

                int idx = index(nx, ny, nz);
                int cur = s.levels[idx] & 0xFFF;
                if (cur == 0) continue;

                int r = cur & 15, g = cur >> 4 & 15, b = cur >> 8 & 15;
                boolean removed = false;
                if (r != 0 && r < (old & 15)) { r = 0; removed = true; }
                if (g != 0 && g < (old >> 4 & 15)) { g = 0; removed = true; }
                if (b != 0 && b < (old >> 8 & 15)) { b = 0; removed = true; }
                if (removed) {
                    s.levels[idx] = (short) (r | g << 4 | b << 8);
                    enqueue(asLong(nx, ny, nz), cur);
                }
            }
        }
        return visits;
    }

    static long decrease() {
        long visits = 0;
        while (head < tail) {
            long k = QUEUE[head];
            int old = QUEUE_LEVEL[head];
            head++;

            int bx = x(k), by = y(k), bz = z(k);
            for (int d = 0; d < 6; d++) {
                int nx = bx + DX[d], ny = by + DY[d], nz = bz + DZ[d];
                if (nx < -R || ny < -R || nz < -R || nx >= R || ny >= R || nz >= R) continue;
                visits++;

                int cur = packedAt(nx, ny, nz);
                if (cur == 0) continue;

                int r = cur & 15, g = cur >> 4 & 15, b = cur >> 8 & 15;
                boolean removed = false;
                if (r != 0 && r < (old & 15)) { r = 0; removed = true; }
                if (g != 0 && g < (old >> 4 & 15)) { g = 0; removed = true; }
                if (b != 0 && b < (old >> 8 & 15)) { b = 0; removed = true; }
                if (removed) {
                    setPacked(nx, ny, nz, r | g << 4 | b << 8);
                    enqueue(asLong(nx, ny, nz), cur);
                }
            }
        }
        return visits;
    }

    // ------------------------------------------------------- render-side costs

    static final int[] NORMALIZED = new int[4096];

    static {
        for (int packed = 0; packed < 4096; packed++) {
            int r = packed & 15, g = packed >> 4 & 15, b = packed >> 8 & 15;
            int max = Math.max(r, Math.max(g, b));
            NORMALIZED[packed] = max == 0 ? 0xFFFFFF
                    : (r * 255 / max) << 16 | (g * 255 / max) << 8 | b * 255 / max;
        }
    }

    static int normalize(int packed) { return NORMALIZED[packed & 0xFFF]; }

    static float weight(int blockLight, int skyLight) {
        float block = blockLight / 240.0F;
        float sky = skyLight / 240.0F;
        float total = block + sky;
        if (total <= 1.0E-4F) return 0.0F;
        return (block / total) * Math.min(1.0F, Math.max(0.0F, block / 0.25F));
    }

    static int blend(int rgb, float w) {
        if (w <= 0.0F) return 0xFFFFFF;
        if (w >= 1.0F) return rgb;
        int r = (int) (255 + (((rgb >> 16) & 0xFF) - 255) * w);
        int g = (int) (255 + (((rgb >> 8) & 0xFF) - 255) * w);
        int b = (int) (255 + ((rgb & 0xFF) - 255) * w);
        return r << 16 | g << 8 | b;
    }

    // ---------------------------------------------------------------- helpers

    static long sink;
    static long resetNs;

    static void reset() {
        for (Sec s : MAP.values()) Arrays.fill(s.levels, (short) 0);
    }

    static void header(String name, double value, String unit, String note) {
        System.out.printf("%-40s %10.2f %-6s %s%n", name, value, unit, note);
    }

    static void timeReset(int rounds) {
        long t0 = System.nanoTime();
        for (int i = 0; i < rounds; i++) reset();
        resetNs = System.nanoTime() - t0;
    }

    // -------------------------------------------------------------- equivalence

    static void snapshot(int[] out) {
        int p = 0;
        for (Sec s : MAP.values()) {
            for (int i = 0; i < SIZE; i++) out[p++] = s.levels[i] & 0xFFF;
        }
    }

    static void restore(int[] in) {
        int p = 0;
        for (Sec s : MAP.values()) {
            for (int i = 0; i < SIZE; i++) s.levels[i] = (short) in[p++];
        }
    }

    static void zeroLevels() {
        for (Sec s : MAP.values()) Arrays.fill(s.levels, (short) 0);
    }

    /**
     * Proves the two shipped loops (fused section lookup) produce exactly the same field as the
     * previous two-lookup version, over random terrain, attenuation and emitter layouts.
     */
    static void equivalence() {
        Random rnd = new Random(20261129);
        int cases = 150;
        int span = MAP.size() * SIZE;
        int[] a = new int[span];
        int[] b = new int[span];
        int[] lit = new int[span];
        int mismatches = 0;

        for (int c = 0; c < cases; c++) {
            // random terrain: mostly transparent, some opaque, a few attenuating cells
            for (Sec s : MAP.values()) {
                for (int i = 0; i < SIZE; i++) {
                    int lb = rnd.nextInt(8) == 0 ? 15 : rnd.nextInt(3);
                    int att = rnd.nextInt(16) == 0 ? rnd.nextInt(64) : 0;
                    s.meta[i] = (short) (0x8000 | (att & 0x3F) << 4 | lb & 15);
                }
            }

            int seeds = 1 + rnd.nextInt(6);
            int[] sx = new int[seeds], sy = new int[seeds], sz = new int[seeds], sp = new int[seeds];
            for (int i = 0; i < seeds; i++) {
                sx[i] = rnd.nextInt(-R + 1, R - 1);
                sy[i] = rnd.nextInt(-R + 1, R - 1);
                sz[i] = rnd.nextInt(-R + 1, R - 1);
                sp[i] = rnd.nextInt(16) | rnd.nextInt(16) << 4 | rnd.nextInt(16) << 8;
            }

            // increase: baseline vs fused
            zeroLevels();
            head = tail = 0;
            for (int i = 0; i < seeds; i++) {
                setPacked(sx[i], sy[i], sz[i], sp[i]);
                enqueue(asLong(sx[i], sy[i], sz[i]));
            }
            increase();
            snapshot(a);

            zeroLevels();
            head = tail = 0;
            for (int i = 0; i < seeds; i++) {
                setPacked(sx[i], sy[i], sz[i], sp[i]);
                enqueue(asLong(sx[i], sy[i], sz[i]));
            }
            increaseFused();
            snapshot(b);

            for (int i = 0; i < span; i++) {
                if (a[i] != b[i]) {
                    mismatches++;
                    System.out.println("increase mismatch case " + c + " at " + i + ": " + a[i] + " vs " + b[i]);
                    break;
                }
            }

            // decrease: baseline vs fused on the same lit field
            System.arraycopy(a, 0, lit, 0, span);
            restore(lit);
            int seedLevel = lit[indexOf(sx[0], sy[0], sz[0])];
            setPacked(sx[0], sy[0], sz[0], 0);
            head = tail = 0;
            enqueue(asLong(sx[0], sy[0], sz[0]), seedLevel);
            decrease();
            snapshot(a);

            restore(lit);
            setPacked(sx[0], sy[0], sz[0], 0);
            head = tail = 0;
            enqueue(asLong(sx[0], sy[0], sz[0]), seedLevel);
            decreaseFused();
            snapshot(b);

            for (int i = 0; i < span; i++) {
                if (a[i] != b[i]) {
                    mismatches++;
                    System.out.println("increase mismatch case " + c + " at " + i + ": " + a[i] + " vs " + b[i]);
                    break;
                }
            }

            for (int i = 0; i < span; i++) {
                if (a[i] != b[i]) {
                    mismatches++;
                    System.out.println("decrease mismatch case " + c + " at " + i + ": " + a[i] + " vs " + b[i]);
                    break;
                }
            }
        }

        // put the field back into a known state for the timing sections
        zeroLevels();
        for (Sec s : MAP.values()) Arrays.fill(s.meta, (short) 0);
        System.out.printf("%-40s %10d %-6s %s%n", "equivalence (fused vs baseline)", mismatches, "diff",
                cases + " random fields, increase + decrease");
    }

    /** Linear scan for a cell's packed level in the last snapshot. */
    static int indexOf(int x, int y, int z) {
        int p = 0;
        for (Sec s : MAP.values()) {
            if (s == sec(key(x >> 4, y >> 4, z >> 4))) return p + index(x, y, z);
            p += SIZE;
        }
        return 0;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("JVM " + System.getProperty("java.version")
                + " / " + System.getProperty("os.arch") + " / " + System.getProperty("os.name"));
        System.out.printf("%-40s %10s %-6s %s%n", "metric", "value", "unit", "note");
        System.out.println("---------------------------------------------------------------------------");

        // ---- memory
        for (int n : new int[]{4_000, 20_000}) {
            for (int i = 0; i < 3; i++) { System.gc(); Thread.sleep(100); }
            long before = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
            Sec[] keep = new Sec[n];
            for (int i = 0; i < keep.length; i++) keep[i] = new Sec();
            System.gc(); Thread.sleep(100);
            long after = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
            header("ColorChunk retained (n=" + n + ")", (after - before) / (double) n, "B", "levels+meta+header");
            keep = null;
        }
        for (int i = 0; i < 3; i++) { System.gc(); Thread.sleep(100); }

        // ---- field
        for (int sx = -2; sx <= 1; sx++)
            for (int sy = -2; sy <= 1; sy++)
                for (int sz = -2; sz <= 1; sz++) {
                    Sec s = new Sec();
                    MAP.put(key(sx, sy, sz), s);
                    DIRECT[((sx + 2) & 3) * 16 + ((sy + 2) & 3) * 4 + ((sz + 2) & 3)] = s;
                }
        cacheKey = Long.MIN_VALUE;

        // ---- raw lookups
        Sec probe = MAP.values().iterator().next();
        int iters = 20_000;
        for (int w = 0; w < 3; w++) {
            long acc = 0;
            for (int i = 0; i < iters; i++) for (int j = 0; j < SIZE; j++) acc += probe.levels[j];
            sink += acc;
        }
        long t0 = System.nanoTime();
        long acc = 0;
        for (int i = 0; i < iters; i++) for (int j = 0; j < SIZE; j++) acc += probe.levels[j];
        long t1 = System.nanoTime();
        sink += acc;
        header("short[] sequential read", (t1 - t0) / (double) (iters * SIZE), "ns/cell", "lower bound");

        for (int w = 0; w < 3; w++) {
            long a = 0;
            for (int i = 0; i < iters; i++)
                for (int j = 0; j < SIZE; j++) a += getPacked(j & 15, (j >> 8) & 15, (j >> 4) & 15);
            sink += a;
        }
        t0 = System.nanoTime();
        long a2 = 0;
        for (int i = 0; i < iters; i++)
            for (int j = 0; j < SIZE; j++) a2 += getPacked(j & 15, (j >> 8) & 15, (j >> 4) & 15);
        t1 = System.nanoTime();
        sink += a2;
        header("getPacked, same section", (t1 - t0) / (double) (iters * SIZE), "ns/cell", "section cache hit");

        int lookups = 2_000_000;
        for (int w = 0; w < 3; w++)
            for (int i = 0; i < lookups; i++) sink += MAP.get(Long.valueOf(asLong(i, 0, 0))) == null ? 0 : 1;
        t0 = System.nanoTime();
        for (int i = 0; i < lookups; i++) sink += MAP.get(Long.valueOf(asLong(i, 0, 0))) == null ? 0 : 1;
        t1 = System.nanoTime();
        header("map get, boxed Long key", (t1 - t0) / (double) lookups, "ns", "ColorStorage.get cost");

        // ---- one light
        int rounds = 300;
        for (int w = 0; w < 40; w++) {
            reset();
            head = tail = 0;
            setPacked(0, 0, 0, 0xFFF);
            enqueue(asLong(0, 0, 0));
            increase();
        }

        long cells = 4090, visits = 24_534;
        for (int pass = 0; pass < 2; pass++) {
            for (int variant = 0; variant < 4; variant++) {
                useDirect = variant == 2;
                skipMeta = variant == 1;

                for (int w = 0; w < 60; w++) {
                    reset();
                    head = tail = 0;
                    setPacked(0, 0, 0, 0xFFF);
                    enqueue(asLong(0, 0, 0));
                    if (variant == 3) increaseFused(); else increase();
                }

                timeReset(rounds);
                t0 = System.nanoTime();
                for (int i = 0; i < rounds; i++) {
                    reset();
                    head = tail = 0;
                    setPacked(0, 0, 0, 0xFFF);
                    enqueue(asLong(0, 0, 0));
                    visits += variant == 3 ? increaseFused() : increase();
                }
                t1 = System.nanoTime();
                double total = (t1 - t0 - resetNs) / (double) rounds;
                if (pass == 1) {
                    String name = switch (variant) {
                        case 0 -> "flood: 1 light (baseline)";
                        case 1 -> "flood: 1 light, meta elided";
                        case 2 -> "flood: 1 light, direct section map";
                        default -> "flood: 1 light, fused section lookup";
                    };
                    header(name, total / 1000.0, "us", String.format("%.2f ns/visit", total / 24_534.0));
                }
            }
        }
        useDirect = false;
        skipMeta = false;

        // ---- many lights
        Random random = new Random(1234);
        for (int lights : new int[]{4, 16, 64, 256}) {
            int[] seeds = new int[lights * 3];
            for (int i = 0; i < lights; i++) {
                seeds[i * 3] = random.nextInt(-R + 2, R - 2);
                seeds[i * 3 + 1] = random.nextInt(-R + 2, R - 2);
                seeds[i * 3 + 2] = random.nextInt(-R + 2, R - 2);
            }
            for (int w = 0; w < 30; w++) {
                reset();
                head = tail = 0;
                for (int i = 0; i < lights; i++) {
                    setPacked(seeds[i * 3], seeds[i * 3 + 1], seeds[i * 3 + 2], 0xFFF);
                    enqueue(asLong(seeds[i * 3], seeds[i * 3 + 1], seeds[i * 3 + 2]));
                }
                increase();
            }
            timeReset(200);
            t0 = System.nanoTime();
            for (int r = 0; r < 200; r++) {
                reset();
                head = tail = 0;
                for (int i = 0; i < lights; i++) {
                    setPacked(seeds[i * 3], seeds[i * 3 + 1], seeds[i * 3 + 2], 0xFFF);
                    enqueue(asLong(seeds[i * 3], seeds[i * 3 + 1], seeds[i * 3 + 2]));
                }
                increase();
            }
            t1 = System.nanoTime();
            double total = (t1 - t0 - resetNs) / 200.0;
            header("flood: " + lights + " lights in 48^3", total / 1000.0, "us",
                    String.format("%.1f us per light", total / 1000.0 / lights));
        }

        // ---- extinguish
        for (int pass = 0; pass < 2; pass++) {
            for (int variant = 0; variant < 2; variant++) {
                for (int w = 0; w < 30; w++) {
                    reset();
                    head = tail = 0;
                    setPacked(0, 0, 0, 0xFFF);
                    enqueue(asLong(0, 0, 0));
                    increase();
                    int seed = getPacked(0, 0, 0);
                    setPacked(0, 0, 0, 0);
                    head = tail = 0;
                    enqueue(asLong(0, 0, 0), seed);
                    if (variant == 1) decreaseFused(); else decrease();
                }
                long dv = 0;
                t0 = System.nanoTime();
                for (int i = 0; i < 200; i++) {
                    reset();
                    head = tail = 0;
                    setPacked(0, 0, 0, 0xFFF);
                    enqueue(asLong(0, 0, 0));
                    increase();
                    int seed = getPacked(0, 0, 0);
                    setPacked(0, 0, 0, 0);
                    head = tail = 0;
                    enqueue(asLong(0, 0, 0), seed);
                    dv += variant == 1 ? decreaseFused() : decrease();
                }
                t1 = System.nanoTime();
                if (pass == 1) {
                    header(variant == 1 ? "decrease wave, fused lookup" : "decrease wave, baseline",
                            (t1 - t0) / 200.0 / 1000.0, "us",
                            String.format("%.2f ns/visit", (t1 - t0) / (double) dv));
                }
            }
        }

        // ---- corner sampling
        int[] cx = new int[SIZE], cy = new int[SIZE], cz = new int[SIZE];
        for (int i = 0; i < SIZE; i++) {
            cx[i] = random.nextInt(-16, 31);
            cy[i] = random.nextInt(-16, 31);
            cz[i] = random.nextInt(-16, 31);
        }
        int ops = 2_000_000;

        for (int mode = 0; mode < 2; mode++) {
            for (int w = 0; w < 3; w++)
                for (int i = 0; i < ops; i++) {
                    int j = i & (SIZE - 1);
                    int r = 0, g = 0, b = 0, n = 0;
                    for (int c = 0; c < 4; c++) {
                        int p;
                        if (mode == 0) {
                            p = getPacked(cx[j] + (c & 1), cy[j] + (c >> 1), cz[j]);
                        } else {
                            int px = cx[j] + (c & 1), py = cy[j] + (c >> 1), pz = cz[j];
                            int relX = px + 16, relY = py + 16, relZ = pz + 16;
                            if (relX < 0 || relY < 0 || relZ < 0 || relX >= 48 || relY >= 48 || relZ >= 48) continue;
                            Sec s = DIRECT[((relX >> 4) + 1) * 16 + ((relY >> 4) + 1) * 4 + ((relZ >> 4) + 1)];
                            p = s == null ? 0 : s.levels[(relY & 15) << 8 | (relZ & 15) << 4 | (relX & 15)] & 0xFFF;
                        }
                        if (p == 0) continue;
                        r += p & 15; g += p >> 4 & 15; b += p >> 8 & 15; n++;
                    }
                    sink += n == 0 ? 0 : (r / n) | (g / n) << 4 | (b / n) << 8;
                }

            t0 = System.nanoTime();
            for (int i = 0; i < ops; i++) {
                int j = i & (SIZE - 1);
                int r = 0, g = 0, b = 0, n = 0;
                for (int c = 0; c < 4; c++) {
                    int p;
                    if (mode == 0) {
                        p = getPacked(cx[j] + (c & 1), cy[j] + (c >> 1), cz[j]);
                    } else {
                        int px = cx[j] + (c & 1), py = cy[j] + (c >> 1), pz = cz[j];
                        int relX = px + 16, relY = py + 16, relZ = pz + 16;
                        if (relX < 0 || relY < 0 || relZ < 0 || relX >= 48 || relY >= 48 || relZ >= 48) continue;
                        Sec s = DIRECT[((relX >> 4) + 1) * 16 + ((relY >> 4) + 1) * 4 + ((relZ >> 4) + 1)];
                        p = s == null ? 0 : s.levels[(relY & 15) << 8 | (relZ & 15) << 4 | (relX & 15)] & 0xFFF;
                    }
                    if (p == 0) continue;
                    r += p & 15; g += p >> 4 & 15; b += p >> 8 & 15; n++;
                }
                sink += n == 0 ? 0 : (r / n) | (g / n) << 4 | (b / n) << 8;
            }
            t1 = System.nanoTime();
            header(mode == 0 ? "corner 2x2x1, map path" : "corner 2x2x1, array path",
                    (t1 - t0) / (double) ops, "ns/vertex", mode == 0 ? "vanilla ModelBlockRenderer" : "Embeddium WorldSlice");
        }

        // ---- weight + blend
        for (int w = 0; w < 3; w++)
            for (int i = 0; i < 2_000_000; i++) sink += blend(normalize(0x4D2), weight(240, 240));
        t0 = System.nanoTime();
        for (int i = 0; i < 5_000_000; i++) sink += blend(normalize(0x4D2), weight(240, 240));
        t1 = System.nanoTime();
        header("weight+normalize+blend", (t1 - t0) / 5_000_000.0, "ns/vertex", "per tinted vertex");

        // ---- palette predicate
        Set<Object> targets = new HashSet<>();
        Object[] palette = new Object[12];
        for (int i = 0; i < palette.length; i++) palette[i] = new Object();
        targets.add(palette[3]);
        int scans = 3_000_000;
        for (int w = 0; w < 3; w++)
            for (int i = 0; i < scans; i++) for (Object o : palette) if (targets.contains(o)) sink++;
        t0 = System.nanoTime();
        for (int i = 0; i < scans; i++) for (Object o : palette) if (targets.contains(o)) sink++;
        t1 = System.nanoTime();
        header("maybeHas-style predicate", (t1 - t0) / (double) (scans * palette.length), "ns/entry",
                "12-entry palette, HashSet<Block>");

        equivalence();

        System.out.println("sink=" + (sink & 1));
    }
}
