package me.kall.lighto.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import me.kall.lighto.client.BlockRefresher;
import me.kall.lighto.client.LightoRuntime;
import me.kall.lighto.edit.LightColorEditSession;
import me.kall.lighto.table.ColorTableMerger;
import me.kall.lighto.table.LightColorLayer;
import me.kall.lighto.table.LightColorTable;
import me.kall.lighto.table.io.LightColorFiles;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;

import java.util.Set;

final class ColorsCommands {
    private ColorsCommands() {}

    static void attach(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("rescan").executes(context -> {
            int sections = LightoRuntime.rescan();
            context.getSource().sendSuccess(() -> Component.literal(
                    "[Lighto] rescanned " + sections + " sections").withStyle(ChatFormatting.GRAY), false);
            return 1;
        }));

        root.then(Commands.literal("reload").executes(context -> {
            Minecraft.getInstance().reloadResourcePacks();
            context.getSource().sendSuccess(() -> Component.literal(
                    "[Lighto] reloading light colors").withStyle(ChatFormatting.GRAY), false);
            return 1;
        }));

        root.then(Commands.literal("colors").then(Commands.literal("reload").executes(context -> {
            // Keep pending session edits: they must reach the file before it is re-read.
            LightColorEditSession active = LightColorEditSession.active();
            if (active != null) active.flush();

            LightColorTable.reloadUser();
            int sections = LightoRuntime.rescan();
            context.getSource().sendSuccess(() -> Component.literal(
                    "[Lighto] reloaded config colors, rescanned " + sections + " sections").withStyle(ChatFormatting.GRAY), false);
            return 1;
        })));

        root.then(Commands.literal("refresh").executes(context -> {
            LightColorEditSession active = LightColorEditSession.active();
            if (active != null) active.flush();

            ColorTableMerger.Merged before = ColorTableMerger.merge(LightColorTable.base(), LightColorTable.user());
            LightColorLayer reloaded = LightColorFiles.read(LightColorFiles.configPath());
            ColorTableMerger.Merged after = ColorTableMerger.merge(LightColorTable.base(), reloaded);
            Set<Block> changed = ColorTableMerger.changedBlocks(before, after);
            LightColorTable.setUser(reloaded);

            int positions = BlockRefresher.refreshBlocks(changed);
            context.getSource().sendSuccess(() -> Component.translatable(
                    "lighto.command.refresh", changed.size(), positions).withStyle(ChatFormatting.GRAY), false);
            return 1;
        }));
    }
}
