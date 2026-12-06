package me.kall.lighto.client;

import me.kall.lighto.Lighto;
import me.kall.lighto.command.LightoCommand;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.event.TagsUpdatedEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.NotNull;

/**
 * Forge client events, forwarding into the runtime.
 */
@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = Lighto.MOD_ID)
public final class ClientEvents {
    private ClientEvents() {}

    @SubscribeEvent
    public static void registerCommands(@NotNull RegisterClientCommandsEvent event) {
        LightoCommand.register(event.getDispatcher());
    }

    @SubscribeEvent
    public static void onLevelLoad(LevelEvent.@NotNull Load event) {
        LightoRuntime.onLevelLoad(event);
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        LightoRuntime.onLevelUnload(event);
    }

    @SubscribeEvent
    public static void onTagsUpdated(TagsUpdatedEvent event) {
        LightoRuntime.onTagsUpdated(event);
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        ChunkWorkQueue.onChunkLoad(event);
    }

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        ChunkWorkQueue.onChunkUnload(event);
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.@NotNull ClientTickEvent event) {
        LightoRuntime.onClientTick(event);
    }
}
