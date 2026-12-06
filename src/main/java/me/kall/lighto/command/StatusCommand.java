package me.kall.lighto.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import me.kall.lighto.client.ChunkWorkQueue;
import me.kall.lighto.client.LightoRuntime;
import me.kall.lighto.client.MeshRebuilder;
import me.kall.lighto.config.LightoSettings;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

final class StatusCommand {
    private StatusCommand() {}

    static void attach(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("status").executes(context -> {
            context.getSource().sendSuccess(() -> Component.literal(
                    "[Lighto] " + (LightoSettings.enabled ? "enabled" : "disabled")
                            + " strength=" + LightoSettings.strength
                            + " sections=" + LightoRuntime.activeSections()
                            + " rebuilds=" + MeshRebuilder.rebuildQueueSize()
                            + " scans=" + ChunkWorkQueue.pendingScans()
                            + " repairs=" + ChunkWorkQueue.pendingRepairs()
                            + " dynamic=" + LightoRuntime.dynamicLights()), false);
            return 1;
        }));
    }
}
