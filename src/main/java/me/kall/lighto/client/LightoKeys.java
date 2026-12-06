package me.kall.lighto.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import org.jetbrains.annotations.NotNull;
import org.lwjgl.glfw.GLFW;

public final class LightoKeys {
    public static final KeyMapping QUICK_COLOR = new KeyMapping("key.lighto.quick_color", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, "key.categories.lighto");

    private LightoKeys() {}

    public static void register(@NotNull RegisterKeyMappingsEvent event) {
        event.register(QUICK_COLOR);
    }
}
