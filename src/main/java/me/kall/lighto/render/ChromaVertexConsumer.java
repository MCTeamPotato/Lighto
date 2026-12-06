package me.kall.lighto.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import me.kall.lighto.config.LightoSettings;
import org.jetbrains.annotations.NotNull;

public final class ChromaVertexConsumer implements VertexConsumer {
    private final VertexConsumer delegate;
    private final int tint;

    private ChromaVertexConsumer(VertexConsumer delegate, int tint) {
        this.delegate = delegate;
        this.tint = tint;
    }

    public static VertexConsumer wrap(VertexConsumer delegate, int tint) {
        return wrap(delegate, tint, LightoSettings.tintEntities);
    }

    /**
     * Wraps a consumer so every color written through it is multiplied by {@code tint}.
     *
     * @param delegate the consumer to write to
     * @param tint     the Chroma, {@link Chroma#NEUTRAL} to leave the consumer alone
     * @param enabled  whether the feature is switched on
     * @return the delegate itself when no tint would be applied
     */
    public static VertexConsumer wrap(VertexConsumer delegate, int tint, boolean enabled) {
        return delegate == null || tint == Chroma.NEUTRAL || !enabled ? delegate : new ChromaVertexConsumer(delegate, tint);
    }

    @Override
    public @NotNull VertexConsumer vertex(double x, double y, double z) {
        this.delegate.vertex(x, y, z);
        return this;
    }

    @Override
    public @NotNull VertexConsumer color(int red, int green, int blue, int alpha) {
        this.delegate.color(red * (this.tint >> 16 & 0xFF) / 255, green * (this.tint >> 8 & 0xFF) / 255, blue * (this.tint & 0xFF) / 255, alpha);
        return this;
    }

    @Override
    public @NotNull VertexConsumer uv(float u, float v) {
        this.delegate.uv(u, v);
        return this;
    }

    @Override
    public @NotNull VertexConsumer overlayCoords(int u, int v) {
        this.delegate.overlayCoords(u, v);
        return this;
    }

    @Override
    public @NotNull VertexConsumer uv2(int u, int v) {
        this.delegate.uv2(u, v);
        return this;
    }

    @Override
    public @NotNull VertexConsumer normal(float x, float y, float z) {
        this.delegate.normal(x, y, z);
        return this;
    }

    @Override
    public void endVertex() {
        this.delegate.endVertex();
    }

    @Override
    public void defaultColor(int red, int green, int blue, int alpha) {
        this.delegate.defaultColor(red, green, blue, alpha);
    }

    @Override
    public void unsetDefaultColor() {
        this.delegate.unsetDefaultColor();
    }
}
