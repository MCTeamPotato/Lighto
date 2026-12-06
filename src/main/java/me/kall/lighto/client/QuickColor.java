package me.kall.lighto.client;

import me.kall.lighto.ui.quick.LightoQuickPanel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.fml.ModList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Opens the quick color panel for the targeted or held block.
 */
public final class QuickColor {
    private QuickColor() {}

    /**
     * Returns the block the quick panel should edit: the targeted block first, then the block held
     * in the main hand.
     *
     * @return the block, or {@code null} when neither exists
     */
    public static @Nullable Block quickTarget() {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.level != null && minecraft.hitResult instanceof BlockHitResult hit) {
            BlockState state = minecraft.level.getBlockState(hit.getBlockPos());
            if (!state.isAir()) return state.getBlock();
        }

        if (minecraft.player != null) {
            ItemStack held = minecraft.player.getMainHandItem();
            if (held.getItem() instanceof BlockItem item) return item.getBlock();
        }
        return null;
    }

    /**
     * Opens the quick color panel. Only called after the caller checked that NarutoUI is loaded.
     *
     * @param parent the previous screen, or {@code null}
     * @param block  the block to edit
     */
    public static void openQuickPanel(@Nullable Screen parent, @NotNull Block block) {
        LightoQuickPanel.open(parent, block);
    }

    static void onKey() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.screen != null) return;

        Block block = quickTarget();
        if (block == null) {
            minecraft.player.displayClientMessage(Component.translatable("lighto.quick.no_target"), true);
            return;
        }
        if (!ModList.get().isLoaded("narutoui")) {
            minecraft.player.displayClientMessage(Component.translatable("lighto.quick.needs_narutoui"), false);
            return;
        }
        openQuickPanel(null, block);
    }
}
