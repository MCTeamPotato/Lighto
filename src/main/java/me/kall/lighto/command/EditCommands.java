package me.kall.lighto.command;

import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import me.kall.lighto.edit.LightColorEditSession;
import me.kall.lighto.edit.LightColorRecordFactory;
import me.kall.lighto.table.ColorFormat;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.registries.ForgeRegistries;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

final class EditCommands {
    private EditCommands() {}

    static void attach(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("edit")
                .then(Commands.literal("set")
                        .then(Commands.argument("block", ResourceLocationArgument.id())
                                .then(Commands.argument("color", StringArgumentType.string())
                                        .executes(context -> set(context, -1.0F))
                                        .then(Commands.argument("spread", FloatArgumentType.floatArg(0.0F, 2.0F))
                                                .executes(context -> set(context,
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
                                .executes(EditCommands::reset)))
                .then(Commands.literal("mask")
                        .then(Commands.argument("block", ResourceLocationArgument.id())
                                .executes(EditCommands::mask))));
    }

    private static int set(@NotNull CommandContext<CommandSourceStack> context, float spread) {
        Block block = blockArgument(context);
        if (block == null) return 0;

        String color = StringArgumentType.getString(context, "color");
        int rgb = ColorFormat.parse(color);
        boolean withSpread = spread >= 0.0F;

        LightColorEditSession session = LightColorEditSession.open();
        session.batch(() -> {
            session.setEmitterColor(block, rgb);
            if (withSpread) session.setSpread(block, spread);
        });

        float actual = LightColorRecordFactory.describe(block).spread();
        context.getSource().sendSuccess(() -> Component.translatable("lighto.command.edit.applied",
                Component.translatable(block.getDescriptionId()),
                ColorFormat.format(rgb),
                String.format(java.util.Locale.ROOT, "%.2f", actual)).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    private static int reset(@NotNull CommandContext<CommandSourceStack> context) {
        Block block = blockArgument(context);
        if (block == null) return 0;

        LightColorEditSession.open().resetToDefault(block);
        context.getSource().sendSuccess(() -> Component.translatable("lighto.command.edit.reset",
                Component.translatable(block.getDescriptionId())).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    private static int mask(@NotNull CommandContext<CommandSourceStack> context) {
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
}
