package me.kall.lighto.editor;

import icyllis.modernui.core.Context;
import icyllis.modernui.graphics.Canvas;
import icyllis.modernui.graphics.Paint;
import icyllis.modernui.view.View;
import me.kall.lighto.color.ColorChunk;
import me.kall.lighto.color.ColorLightEngine;
import me.kall.lighto.render.Chroma;
import org.jetbrains.annotations.NotNull;

/**
 * A strip of 16 cells that shows how a color decays with distance.
 *
 * <p>Cell {@code d} uses the engine's own {@link ColorLightEngine#seedRgb} and the same
 * two-units-per-block decay, so the strip matches what the world actually shows. The daylight toggle
 * mixes the color with white the same way sky light does, which is why colored lamps look pale
 * outside during the day.
 */
public final class LightFalloffPreview extends View {
    private static final int CELLS = 16;

    private final Paint paint = new Paint();

    private int rgb = 0xFFFFFF;
    private float spread = 1.0F;
    private int emission = 15;
    private boolean day;

    /**
     * Creates a preview strip.
     *
     * @param context the screen context
     */
    public LightFalloffPreview(@NotNull Context context) {
        super(context);
    }

    /**
     * Updates the previewed color.
     *
     * @param rgb      the hue
     * @param spread   the spread multiplier
     * @param emission the block's light emission
     */
    public void update(int rgb, float spread, int emission) {
        this.rgb = rgb & 0xFFFFFF;
        this.spread = spread;
        this.emission = Math.max(0, emission);
        this.invalidate();
    }

    /**
     * Switches between the night and daylight preview.
     *
     * @param day {@code true} to wash the color out with sky light
     */
    public void day(boolean day) {
        this.day = day;
        this.invalidate();
    }

    @Override
    protected void onDraw(@NotNull Canvas canvas) {
        int width = this.getWidth();
        int height = this.getHeight();
        if (width <= 0 || height <= 0) return;

        float cell = width / (float) CELLS;
        for (int distance = 0; distance < CELLS; distance++) {
            this.paint.setColor(this.colorAt(distance));
            canvas.drawRect(distance * cell, 0.0F, (distance + 1) * cell - 1.0F, height, this.paint);
        }
    }

    private int colorAt(int distance) {
        if (this.emission <= 0) return 0xFF101010;

        int seed = ColorLightEngine.seedRgb(this.emission, this.rgb, this.spread);
        int decay = distance * ColorChunk.STEP;
        int r = Math.max(0, ColorChunk.red(seed) - decay);
        int g = Math.max(0, ColorChunk.green(seed) - decay);
        int b = Math.max(0, ColorChunk.blue(seed) - decay);

        int hue = Chroma.normalize(ColorChunk.pack(r, g, b));
        float level = Math.max(0.0F, (this.emission - distance) / (float) Math.max(1, this.emission));
        int blended = Chroma.blend(hue, this.day ? level * 0.55F : level);

        float dim = 0.16F + 0.84F * level;
        int cr = (int) ((blended >> 16 & 0xFF) * dim);
        int cg = (int) ((blended >> 8 & 0xFF) * dim);
        int cb = (int) ((blended & 0xFF) * dim);
        return 0xFF000000 | cr << 16 | cg << 8 | cb;
    }
}
