package me.kall.lighto.mixin.vanilla;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import me.kall.lighto.render.Chroma;
import me.kall.lighto.render.ChromaContext;
import me.kall.lighto.render.ChromaSampler;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelBlockRenderer.class)
public abstract class ModelBlockRendererMixin {
    @Inject(method = "putQuadData", at = @At("HEAD"))
    private void lighto$pushChroma(BlockAndTintGetter world, BlockState state, BlockPos pos, VertexConsumer consumer, PoseStack.Pose pose, BakedQuad quad, float a, float b, float c, float d, int light0, int light1, int light2, int light3, int overlay, CallbackInfo callback) {
        ChromaContext.pushQuad(ChromaSampler.at(world, pos));
    }

    @Inject(method = "putQuadData", at = @At("RETURN"))
    private void lighto$popChroma(CallbackInfo callback) {
        ChromaContext.clearQuad();
    }

    @WrapOperation(method = "putQuadData", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;putBulkData(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/renderer/block/model/BakedQuad;[FFFF[IIZ)V"))
    private void lighto$tintQuad(VertexConsumer consumer, PoseStack.Pose pose, BakedQuad quad, float[] brightness, float red, float green, float blue, int[] lightmap, int overlay, boolean readExistingColor, Operation<Void> original) {
        int tint = ChromaContext.quadTint();
        if (tint != Chroma.NEUTRAL) {
            red *= (tint >> 16 & 0xFF) / 255.0F;
            green *= (tint >> 8 & 0xFF) / 255.0F;
            blue *= (tint & 0xFF) / 255.0F;
        }

        original.call(consumer, pose, quad, brightness, red, green, blue, lightmap, overlay, readExistingColor);
    }
}
