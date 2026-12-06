package me.kall.lighto.api;

import me.kall.lighto.table.LightColors;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;

/**
 * Stable entry point for other mods to register emitter or filter colors.
 *
 * <p>Registrations written here cannot be overridden by the in-game editor. Call during mod
 * initialization, before the client starts rendering.
 */
public final class LightoApi {
    private LightoApi() {}

    /**
     * Registers a block as a colored light emitter.
     *
     * @param block the block
     * @param rgb   the hue
     */
    public static void putEmitter(@NotNull Block block, int rgb) {
        LightColors.putApiEmitter(block, rgb);
    }

    /**
     * Registers a block as a colored filter.
     *
     * @param block the block
     * @param rgb   the hue
     */
    public static void putFilter(@NotNull Block block, int rgb) {
        LightColors.putApiFilter(block, rgb);
    }
}
