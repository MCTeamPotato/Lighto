package me.kall.lighto.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import me.kall.lighto.client.BlockRefresher;
import me.kall.lighto.client.ChunkWorkQueue;
import me.kall.lighto.client.LightoRuntime;
import me.kall.lighto.client.MeshRebuilder;
import me.kall.lighto.client.QuickColor;
import me.kall.lighto.config.LightoSettings;
import me.kall.lighto.table.ColorLightColors;
import me.kall.lighto.light.ColorStorage;
import me.kall.lighto.table.LightColorLayer;
import me.kall.lighto.table.LightColorPresets;
import me.kall.lighto.table.LightColorStore;
import me.kall.lighto.table.LightColorTable;
import me.kall.lighto.edit.LightColorEditSession;
import me.kall.lighto.edit.LightColorRecordFactory;
import me.kall.lighto.ui.editor.LightColorEditor;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.util.Set;

public final class LightoCommand {
    private LightoCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("lighto")
                .then(Commands.literal("status").executes(context -> {
                    context.getSource().sendSuccess(() -> Component.literal(
                            "[Lighto] " + (LightoSettings.enabled ? "enabled" : "disabled")
                                    + " strength=" + LightoSettings.strength
                                    + " sections=" + LightoRuntime.activeSections()
                                    + " rebuilds=" + MeshRebuilder.rebuildQueueSize()
                                    + " scans=" + ChunkWorkQueue.pendingScans()
                                    + " repairs=" + ChunkWorkQueue.pendingRepairs()
                                    + " dynamic=" + LightoRuntime.dynamicLights()), false);
                    return 1;
                }))
                .then(Commands.literal("rescan").executes(context -> {
                    int sections = LightoRuntime.rescan();
                    context.getSource().sendSuccess(() -> Component.literal(
                            "[Lighto] rescanned " + sections + " sections").withStyle(ChatFormatting.GRAY), false);
                    return 1;
                }))
                .then(Commands.literal("reload").executes(context -> {
                    Minecraft.getInstance().reloadResourcePacks();
                    context.getSource().sendSuccess(() -> Component.literal(
                            "[Lighto] reloading light colors").withStyle(ChatFormatting.GRAY), false);
                    return 1;
                }))
                .then(Commands.literal("colors").then(Commands.literal("reload").executes(context -> {
                    // Keep pending session edits: they must reach the file before it is re-read.
                    LightColorEditSession active = LightColorEditSession.active();
                    if (active != null) active.flush();

                    LightColorTable.reloadUser();
                    int sections = LightoRuntime.rescan();
                    context.getSource().sendSuccess(() -> Component.literal(
                            "[Lighto] reloaded config colors, rescanned " + sections + " sections").withStyle(ChatFormatting.GRAY), false);
                    return 1;
                })))
                .then(Commands.literal("refresh").executes(context -> {
                    LightColorEditSession active = LightColorEditSession.active();
                    if (active != null) active.flush();

                    LightColorTable.Merged before = LightColorTable.merge(LightColorTable.base(), LightColorTable.user());
                    LightColorLayer reloaded = LightColorStore.read(LightColorStore.configPath());
                    LightColorTable.Merged after = LightColorTable.merge(LightColorTable.base(), reloaded);
                    Set<Block> changed = LightColorTable.changedBlocks(before, after);
                    LightColorTable.setUser(reloaded);

                    int positions = BlockRefresher.refreshBlocks(changed);
                    context.getSource().sendSuccess(() -> Component.translatable(
                            "lighto.command.refresh", changed.size(), positions).withStyle(ChatFormatting.GRAY), false);
                    return 1;
                }))
                .then(Commands.literal("preset")
                        .then(Commands.literal("list").executes(context -> {
                            context.getSource().sendSuccess(() -> Component.literal(
                                    "[Lighto] presets: " + String.join(", ", LightColorPresets.list())), false);
                            return 1;
                        }))
                        .then(Commands.literal("apply")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(LightoCommand::presetApply)))
                        .then(Commands.literal("reset").executes(LightoCommand::presetReset)))
                .then(Commands.literal("verify")
                        .executes(context -> verify(context.getSource(), 16))
                        .then(Commands.argument("radius", IntegerArgumentType.integer(1, 32))
                                .executes(context -> verify(context.getSource(), IntegerArgumentType.getInteger(context, "radius")))))
                .then(Commands.literal("quick").executes(context -> {
                    Minecraft minecraft = Minecraft.getInstance();
                    if (minecraft.player == null) {
                        context.getSource().sendFailure(Component.translatable("lighto.command.no_world"));
                        return 0;
                    }

                    Block block = QuickColor.quickTarget();
                    if (block == null) {
                        context.getSource().sendFailure(Component.translatable("lighto.quick.no_target"));
                        return 0;
                    }
                    if (!ModList.get().isLoaded("narutoui")) {
                        context.getSource().sendFailure(Component.translatable("lighto.quick.needs_narutoui"));
                        return 0;
                    }

                    QuickColor.openQuickPanel(null, block);
                    return 1;
                }))
                .then(Commands.literal("edit")
                        .then(Commands.literal("set")
                                .then(Commands.argument("block", ResourceLocationArgument.id())
                                        .then(Commands.argument("color", StringArgumentType.string())
                                                .executes(context -> editSet(context, -1.0F))
                                                .then(Commands.argument("spread", FloatArgumentType.floatArg(0.0F, 2.0F))
                                                        .executes(context -> editSet(context,
                                                                FloatArgumentType.getFloat(context, "spread")))))))
                        .then(Commands.literal("undo").executes(context -> {
                            boolean done = LightColorEditSession.open().undo();
                            context.getSource().sendSuccess(() -> Component.translatable(
                                    done ? "lighto.command.edit.undone" : "lighto.command.edit.nothing_undo")
                                    .withStyle(ChatFormatting.GRAY), false);
                            return done ? 1 : 0;
                        }))
                        .then(Commands.literal("redo").executes(context -> {
                            boolean done = LightColorEditSession.open().redo();
                            context.getSource().sendSuccess(() -> Component.translatable(
                                    done ? "lighto.command.edit.redone" : "lighto.command.edit.nothing_redo")
                                    .withStyle(ChatFormatting.GRAY), false);
                            return done ? 1 : 0;
                        }))
                        .then(Commands.literal("reset")
                                .then(Commands.argument("block", ResourceLocationArgument.id())
                                        .executes(LightoCommand::editReset)))
                        .then(Commands.literal("mask")
                                .then(Commands.argument("block", ResourceLocationArgument.id())
                                        .executes(LightoCommand::editMask))))
                .then(Commands.literal("editor").executes(context -> {
                    if (!ModList.get().isLoaded("narutoui")) {
                        context.getSource().sendFailure(Component.literal(
                                "[Lighto] the color editor needs NarutoUI").withStyle(ChatFormatting.RED));
                        return 0;
                    }

                    try {
                        LightColorEditor.open(Minecraft.getInstance().screen);
                    } catch (Throwable throwable) {
                        context.getSource().sendFailure(Component.literal(
                                "[Lighto] failed to open the editor: " + throwable).withStyle(ChatFormatting.RED));
                        return 0;
                    }
                    return 1;
                })));
    }

    private static int presetApply(@NotNull CommandContext<CommandSourceStack> context) {
        String name = StringArgumentType.getString(context, "name");
        LightColorLayer preset = LightColorPresets.read(name);
        if (preset == null) {
            context.getSource().sendFailure(Component.literal(
                    "[Lighto] unknown preset: " + name).withStyle(ChatFormatting.RED));
            return 0;
        }

        LightColorStore.write(LightColorStore.backupPath(), LightColorTable.user());
        LightColorEditSession.open().replaceUser(preset, true);
        context.getSource().sendSuccess(() -> Component.literal(
                "[Lighto] applied preset " + name).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    private static int presetReset(@NotNull CommandContext<CommandSourceStack> context) {
        if (!Files.isRegularFile(LightColorStore.backupPath())) {
            context.getSource().sendFailure(Component.literal(
                    "[Lighto] no preset backup to restore").withStyle(ChatFormatting.RED));
            return 0;
        }

        LightColorLayer backup = LightColorStore.read(LightColorStore.backupPath());
        LightColorEditSession.open().replaceUser(backup, true);
        context.getSource().sendSuccess(() -> Component.literal(
                "[Lighto] restored the table from the preset backup").withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    private static int editSet(@NotNull CommandContext<CommandSourceStack> context, float spread) {
        Block block = blockArgument(context);
        if (block == null) return 0;

        String color = StringArgumentType.getString(context, "color");
        int rgb = ColorLightColors.parse(color);
        boolean withSpread = spread >= 0.0F;

        LightColorEditSession session = LightColorEditSession.open();
        session.batch(() -> {
            session.setEmitterColor(block, rgb);
            if (withSpread) session.setSpread(block, spread);
        });

        float actual = LightColorRecordFactory.describe(block).spread();
        context.getSource().sendSuccess(() -> Component.translatable("lighto.command.edit.applied",
                Component.translatable(block.getDescriptionId()),
                ColorLightColors.format(rgb),
                String.format(java.util.Locale.ROOT, "%.2f", actual)).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    private static int editReset(@NotNull CommandContext<CommandSourceStack> context) {
        Block block = blockArgument(context);
        if (block == null) return 0;

        LightColorEditSession.open().resetToDefault(block);
        context.getSource().sendSuccess(() -> Component.translatable("lighto.command.edit.reset",
                Component.translatable(block.getDescriptionId())).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    private static int editMask(@NotNull CommandContext<CommandSourceStack> context) {
        Block block = blockArgument(context);
        if (block == null) return 0;

        LightColorEditSession.open().mask(block);
        context.getSource().sendSuccess(() -> Component.translatable("lighto.command.edit.masked",
                Component.translatable(block.getDescriptionId())).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    private static @Nullable Block blockArgument(@NotNull CommandContext<CommandSourceStack> context) {
        ResourceLocation id = ResourceLocationArgument.getId(context, "block");
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        if (block == null) {
            context.getSource().sendFailure(Component.translatable("lighto.command.edit.unknown_block", id.toString()));
        }
        return block;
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
