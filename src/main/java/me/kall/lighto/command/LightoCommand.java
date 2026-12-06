package me.kall.lighto.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

/**
 * Root of the {@code /lighto} command. Each subcommand attaches its own literals.
 */
public final class LightoCommand {
    private LightoCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("lighto");
        StatusCommand.attach(root);
        ColorsCommands.attach(root);
        PresetCommands.attach(root);
        EditCommands.attach(root);
        UiCommands.attach(root);
        LightVerifier.attach(root);
        dispatcher.register(root);
    }
}
