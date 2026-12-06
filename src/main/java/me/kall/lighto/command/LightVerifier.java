package me.kall.lighto.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import me.kall.lighto.client.BlockRefresher;
import me.kall.lighto.client.LightoRuntime;
import me.kall.lighto.light.ColorStorage;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

final class LightVerifier {
    private LightVerifier() {}

    static void attach(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("verify")
                .executes(context -> verify(context.getSource(), 16))
                .then(Commands.argument("radius", IntegerArgumentType.integer(1, 32))
                        .executes(context -> verify(context.getSource(), IntegerArgumentType.getInteger(context, "radius")))));
    }

    /**
     * Compares the result of the incremental refresh with a full rescan in a cube around the
     * player. Used to prove that {@link BlockRefresher#refreshBlocks} reaches the same fixed point.
     */
    private static int verify(@NotNull CommandSourceStack source, int radius) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null || minecraft.player == null) {
            source.sendFailure(Component.translatable("lighto.command.no_world"));
            return 0;
        }

        BlockRefresher.flushRefresh();

        BlockPos center = minecraft.player.blockPosition();
        BlockPos min = center.offset(-radius, -radius, -radius);
        int size = radius * 2 + 1;

        int[] snapshot = new int[size * size * size];
        for (int y = 0; y < size; y++) {
            for (int z = 0; z < size; z++) {
                for (int x = 0; x < size; x++) {
                    snapshot[index(x, y, z, size)] = ColorStorage.getBlock(min.getX() + x, min.getY() + y, min.getZ() + z);
                }
            }
        }

        LightoRuntime.rescan();

        int differences = 0;
        BlockPos firstDifference = null;
        for (int y = 0; y < size; y++) {
            for (int z = 0; z < size; z++) {
                for (int x = 0; x < size; x++) {
                    int current = ColorStorage.getBlock(min.getX() + x, min.getY() + y, min.getZ() + z);
                    if (current == snapshot[index(x, y, z, size)]) continue;

                    differences++;
                    if (firstDifference == null) firstDifference = min.offset(x, y, z);
                }
            }
        }

        int cells = snapshot.length;
        if (differences == 0) {
            source.sendSuccess(() -> Component.translatable(
                    "lighto.command.verify.match", cells, radius).withStyle(ChatFormatting.GRAY), false);
        } else {
            BlockPos first = firstDifference;
            int count = differences;
            source.sendSuccess(() -> Component.translatable(
                    "lighto.command.verify.differ", count, radius, first.toShortString()).withStyle(ChatFormatting.RED), false);
        }
        return 1;
    }

    private static int index(int x, int y, int z, int size) {
        return (y * size + z) * size + x;
    }
}
