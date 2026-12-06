package me.kall.lighto.compat.embeddium;

/**
 * Mixed into Sodium's {@code QuadLightData} so a baked quad can carry its per-corner chroma.
 */
public interface ChromaQuad {
    int[] lighto$chroma();
}
