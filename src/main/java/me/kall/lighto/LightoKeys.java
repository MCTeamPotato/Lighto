package me.kall.lighto;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import org.jetbrains.annotations.NotNull;
import org.lwjgl.glfw.GLFW;

/**
 * Client key mappings. The quick color key is unbound by default, so it never steals a vanilla
 * binding; players choose their own key in the controls screen.
 */
public final class LightoKeys {
    /** Opens the quick color panel for the targeted or held block. Unbound by default. */
    public static final KeyMapping QUICK_COLOR = new KeyMapping(
            "key.lighto.quick_color",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_UNKNOWN,
            "key.categories.lighto");

    private LightoKeys() {
    }

    /**
     * Registers the key mappings.
     *
     * @param event the registration event
     */
    public static void register(@NotNull RegisterKeyMappingsEvent event) {
        event.register(QUICK_COLOR);
    }
}
