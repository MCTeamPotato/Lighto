package me.kall.lighto.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import me.kall.lighto.edit.LightColorEditSession;
import me.kall.lighto.table.LightColorLayer;
import me.kall.lighto.table.LightColorPresets;
import me.kall.lighto.table.LightColorTable;
import me.kall.lighto.table.io.LightColorFiles;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Files;

final class PresetCommands {
    private PresetCommands() {}

    static void attach(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("preset")
                .then(Commands.literal("list").executes(context -> {
                    context.getSource().sendSuccess(() -> Component.literal(
                            "[Lighto] presets: " + String.join(", ", LightColorPresets.list())), false);
                    return 1;
                }))
                .then(Commands.literal("apply")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(PresetCommands::apply)))
                .then(Commands.literal("reset").executes(PresetCommands::reset)));
    }

    private static int apply(@NotNull CommandContext<CommandSourceStack> context) {
        String name = StringArgumentType.getString(context, "name");
        LightColorLayer preset = LightColorPresets.read(name);
        if (preset == null) {
            context.getSource().sendFailure(Component.literal(
                    "[Lighto] unknown preset: " + name).withStyle(ChatFormatting.RED));
            return 0;
        }

        LightColorFiles.write(LightColorFiles.backupPath(), LightColorTable.user());
        LightColorEditSession.open().replaceUser(preset, true);
        context.getSource().sendSuccess(() -> Component.literal(
                "[Lighto] applied preset " + name).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    private static int reset(@NotNull CommandContext<CommandSourceStack> context) {
        if (!Files.isRegularFile(LightColorFiles.backupPath())) {
            context.getSource().sendFailure(Component.literal(
                    "[Lighto] no preset backup to restore").withStyle(ChatFormatting.RED));
            return 0;
        }

        LightColorLayer backup = LightColorFiles.read(LightColorFiles.backupPath());
        LightColorEditSession.open().replaceUser(backup, true);
        context.getSource().sendSuccess(() -> Component.literal(
                "[Lighto] restored the table from the preset backup").withStyle(ChatFormatting.GRAY), false);
        return 1;
    }
}
