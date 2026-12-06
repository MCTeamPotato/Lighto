package me.kall.lighto.command;

import me.kall.lighto.Lighto;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.NotNull;

/**
 * Registers the {@code /lighto} command on the client command bus.
 */
@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = Lighto.MOD_ID)
public final class CommandEvents {
    private CommandEvents() {}

    @SubscribeEvent
    public static void registerCommands(@NotNull RegisterClientCommandsEvent event) {
        LightoCommand.register(event.getDispatcher());
    }
}
