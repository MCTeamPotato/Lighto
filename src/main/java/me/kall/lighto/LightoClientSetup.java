package me.kall.lighto;

import me.kall.lighto.client.LightoKeys;
import me.kall.lighto.config.LightoConfig;
import me.kall.lighto.config.LightoSettings;
import me.kall.lighto.table.LightColorReloadListener;
import me.kall.lighto.compat.Integration;
import me.kall.lighto.compat.embeddium.LightoEmbeddiumOptions;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.config.ModConfigEvent;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.jetbrains.annotations.NotNull;

@Mod.EventBusSubscriber(modid = Lighto.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class LightoClientSetup {
    private LightoClientSetup() {}

    @SubscribeEvent
    public static void registerListener(@NotNull RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(LightColorReloadListener.getInstance());
    }

    @SubscribeEvent
    public static void registerKeys(@NotNull RegisterKeyMappingsEvent event) {
        LightoKeys.register(event);
    }

    @SubscribeEvent
    public static void loadConfig(ModConfigEvent.@NotNull Loading event) {
        if (event.getConfig().getSpec() != LightoConfig.SPEC) return;

        LightoConfig.attach(event.getConfig());
        LightoSettings.refresh();
    }

    @SubscribeEvent
    public static void reloadConfig(ModConfigEvent.@NotNull Reloading event) {
        if (event.getConfig().getSpec() == LightoConfig.SPEC) LightoSettings.refresh();
    }

    @SubscribeEvent
    public static void clientSetup(@NotNull FMLClientSetupEvent event) {
        if (Integration.EMBEDDIUM) event.enqueueWork(LightoEmbeddiumOptions::register);
    }
}
