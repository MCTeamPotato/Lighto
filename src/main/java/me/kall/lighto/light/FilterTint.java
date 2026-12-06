package me.kall.lighto.light;

/**
 * Tints light on its way through a coloured filter.
 */
final class FilterTint {
    private FilterTint() {}

    /**
     * Tints light on its way through a coloured filter.
     *
     * <p>The filter mixes its own hue into the light instead of absorbing the channels it does
     * not carry. Absorbing cannot express what stained glass is expected to do: subtracting green
     * from pure red still leaves pure red, so red light behind green glass would look untouched,
     * and white light would never take the glass's colour at all. So the light keeps its own
     * channels (weighted by how saturated it is) and the filter adds the rest at the light's
     * brightness. Red light behind green glass comes out yellow, a white torch comes out green,
     * and a filter that is nearly transparent barely changes anything.
     *
     * @param r      incoming red level, may be negative after the propagation loss
     * @param g      incoming green level
     * @param b      incoming blue level
     * @param filter the filter hue, or {@code -1} when the cell is not a filter
     * @return the tinted 15-bit level, or {@code -1} when the filter leaves the light alone
     */
    static int tint(int r, int g, int b, int filter) {
        if (filter < 0) return -1;

        int fr = filter >> 16 & 0xFF;
        int fg = filter >> 8 & 0xFF;
        int fb = filter & 0xFF;

        int saturation = 255 - Math.min(fr, Math.min(fg, fb));
        if (saturation == 0) return -1;

        int red = Math.max(r, 0);
        int green = Math.max(g, 0);
        int blue = Math.max(b, 0);

        int max = Math.max(red, Math.max(green, blue));
        if (max == 0) return -1;

        int min = Math.min(red, Math.min(green, blue));

        // Saturated light keeps every channel it has (keep) and gains the filter's colour;
        // white light has no hue of its own, so keep is 0 and the filter takes over completely.
        int keep = max - min;
        int gain = (max + min) * saturation / 255;

        int nr = red * keep + fr * max / 255 * gain;
        int ng = green * keep + fg * max / 255 * gain;
        int nb = blue * keep + fb * max / 255 * gain;

        int top = Math.max(nr, Math.max(ng, nb));
        if (top == 0) return -1;

        // Rescaled to the level the light arrived with, not to the channel maximum: a glass wall
        // must not reset the propagation distance of the light passing through it.
        return ColorChunk.pack(nr * max / top, ng * max / top, nb * max / top);
    }
}
