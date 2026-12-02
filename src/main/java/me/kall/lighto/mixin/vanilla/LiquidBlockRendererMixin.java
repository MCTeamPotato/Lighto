package me.kall.lighto.mixin.vanilla;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.VertexConsumer;
import me.kall.lighto.render.ChromaContext;
import net.minecraft.client.renderer.block.LiquidBlockRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Covers the vanilla fluid path when Emberbium is not installed. Emberbium's own
 * {@code FluidRenderer} is handled by the Embeddium mixin instead.
 *
 * <p>{@code LiquidBlockRenderer} takes a shared buffer and writes the colour through
 * {@code VertexConsumer}; wrapping the consumer would need the world and the block position.
 * Instead the two calls in the private {@code vertex} helper are wrapped: the vertex call records
 * the position, the colour call samples once per fluid block and multiplies. The current sample is
 * thread-local because one renderer instance is shared by the chunk-build workers.
 */
@Mixin(LiquidBlockRenderer.class)
public abstract class LiquidBlockRendererMixin {
    @Inject(method = "tesselate", at = @At("HEAD"))
    private void lighto$capture(BlockAndTintGetter world, BlockPos pos, VertexConsumer consumer, BlockState state, FluidState fluid, CallbackInfo callback) {
        ChromaContext.beginFluid(world);
    }

    @WrapOperation(method = "vertex", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;vertex(DDD)Lcom/mojang/blaze3d/vertex/VertexConsumer;"))
    private VertexConsumer lighto$record(VertexConsumer consumer, double x, double y, double z, Operation<VertexConsumer> original) {
        ChromaContext.fluidVertex(x, y, z);
        return original.call(consumer, x, y, z);
    }

    @WrapOperation(method = "vertex", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;color(FFFF)Lcom/mojang/blaze3d/vertex/VertexConsumer;"))
    private VertexConsumer lighto$tint(VertexConsumer consumer, float red, float green, float blue, float alpha, Operation<VertexConsumer> original) {
        int tint = ChromaContext.fluidTint();
        return original.call(consumer,
                red * (tint >> 16 & 0xFF) / 255.0F,
                green * (tint >> 8 & 0xFF) / 255.0F,
                blue * (tint & 0xFF) / 255.0F,
                alpha);
    }
}
