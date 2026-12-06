package me.kall.lighto.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import me.kall.lighto.client.QuickColor;
import me.kall.lighto.ui.editor.LightColorEditor;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.fml.ModList;

final class UiCommands {
    private UiCommands() {}

    static void attach(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("quick").executes(context -> {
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
        }));

        root.then(Commands.literal("editor").executes(context -> {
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
        }));
    }
}
