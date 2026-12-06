package me.kall.lighto.render;

import it.unimi.dsi.fastutil.longs.LongConsumer;

/**
 * SPI for a dynamic-light provider (currently CheapLighting).
 *
 * <p>The no-op source is the default, so the samplers can skip the interface call entirely when
 * no provider is registered.
 */
public final class DynamicChroma {
    public interface Source {
        int sample(double x, double y, double z, int packed);
        void drainDirty(LongConsumer sink);
        void clear();
        void reset();
        int count();
    }

    private static final Source NOOP = new Source() {
        @Override
        public int sample(double x, double y, double z, int packed) {
            return packed;
        }

        @Override
        public void drainDirty(LongConsumer sink) {
        }

        @Override
        public void clear() {
        }

        @Override
        public void reset() {
        }

        @Override
        public int count() {
            return 0;
        }
    };

    private static volatile Source source = NOOP;

    private DynamicChroma() {}

    public static void register(Source provider) {
        source = provider == null ? NOOP : provider;
    }

    public static Source get() {
        return source;
    }

    public static boolean present() {
        return source != NOOP;
    }

    public static int sample(double x, double y, double z, int packed) {
        Source current = source;
        return current == NOOP ? packed : current.sample(x, y, z, packed);
    }
}
