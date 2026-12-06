package me.kall.lighto.ui.widget;

import icyllis.modernui.core.Context;
import icyllis.modernui.mc.MinecraftSurfaceView;
import me.kall.lighto.edit.SuggestedColors;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A block icon drawn the way the inventory draws it.
 *
 * <p>The view is a {@link MinecraftSurfaceView}: Modern UI renders its content on the render thread
 * with a {@link GuiGraphics} whose origin is this view's top-left corner, so the item is drawn with
 * {@code renderItem} exactly as a container screen would draw a slot. The surface tracks the view's
 * window position, which means it scrolls and clips with the list on its own.
 *
 * <p>Blocks without an item (fire, wall torches) are blitted from their particle sprite instead;
 * those have no item model to render.
 */
public final class BlockIconView extends MinecraftSurfaceView implements MinecraftSurfaceView.Renderer {
    private static final int ITEM_UNITS = 16;

    private @Nullable Block block;
    private int surfaceWidth;
    private int surfaceHeight;

    public BlockIconView(@NotNull Context context) {
        super(context);
        this.setRenderer(this);
    }

    /**
     * Whether the block has anything to draw, so a row can choose between the icon and its colour
     * chip without waiting for a frame.
     *
     * @param block the block
     * @return {@code true} when this view will show something
     */
    public static boolean hasIcon(@NotNull Block block) {
        return block.asItem() != Items.AIR || SuggestedColors.particleSprite(block) != null;
    }

    public void setBlock(@Nullable Block block) {
        this.block = block;
    }

    @Override
    public void onSurfaceChanged(int width, int height) {
        this.surfaceWidth = width;
        this.surfaceHeight = height;
    }

    @Override
    public void onDraw(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float deltaTick,
                       double guiScale, float alpha) {
        Block block = this.block;
        if (block == null || this.surfaceWidth <= 0 || this.surfaceHeight <= 0 || guiScale <= 0.0D) return;

        // Surface coordinates are Minecraft GUI units, one unit being guiScale pixels.
        float width = (float) (this.surfaceWidth / guiScale);
        float height = (float) (this.surfaceHeight / guiScale);
        float size = Math.min(width, height);
        float x = (width - size) * 0.5F;
        float y = (height - size) * 0.5F;
        float scale = size / ITEM_UNITS;

        if (block.asItem() != Items.AIR) {
            graphics.pose().pushPose();
            graphics.pose().translate(x, y, 0.0F);
            if (scale != 1.0F) graphics.pose().scale(scale, scale, 1.0F);
            graphics.renderItem(new ItemStack(block.asItem()), 0, 0);
            graphics.pose().popPose();
            graphics.flush();
            return;
        }

        TextureAtlasSprite sprite = SuggestedColors.particleSprite(block);
        if (sprite == null) return;

        graphics.blit(Math.round(x), Math.round(y), 0, Math.round(size), Math.round(size), sprite);
        graphics.flush();
    }
}
