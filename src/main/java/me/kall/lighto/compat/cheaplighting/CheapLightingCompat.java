package me.kall.lighto.compat.cheaplighting;

import me.kall.lighto.render.DynamicChroma;

/**
 * Registers the CheapLighting source with the render layer.
 */
public final class CheapLightingCompat {
    private CheapLightingCompat() {}

    public static void register() {
        DynamicChroma.register(DynamicLights.source());
    }
}
