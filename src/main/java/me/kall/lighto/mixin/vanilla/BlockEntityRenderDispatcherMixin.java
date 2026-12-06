package me.kall.lighto.mixin.vanilla;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import me.kall.lighto.config.LightoSettings;
import me.kall.lighto.compat.oculus.OculusCompat;
import me.kall.lighto.render.Chroma;
import me.kall.lighto.render.ChromaContext;
import me.kall.lighto.render.ChromaSampler;
import me.kall.lighto.render.ChromaVertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BlockEntityRenderDispatcher.class)
public abstract class BlockEntityRenderDispatcherMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private void lighto$pushChroma(@NotNull BlockEntity blockEntity, float partial, PoseStack pose, MultiBufferSource buffer, CallbackInfo callback) {
        Level level = blockEntity.getLevel();
        if (!LightoSettings.tintEntities || level == null) {
            ChromaContext.pushEntity(Chroma.NEUTRAL);
            return;
        }

        ChromaContext.pushEntity(ChromaSampler.at(level, blockEntity.getBlockPos()));
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void lighto$popChroma( CallbackInfo callback) {
        ChromaContext.popEntity();
    }

    @WrapMethod(method = "render")
    private <E extends BlockEntity> void lighto$wrapBuffer(E blockEntity, float partialTick, PoseStack poseStack, MultiBufferSource bufferSource, @NotNull Operation<Void> original) {
        boolean skipShadow = LightoSettings.enabled && !LightoSettings.tintShadowPass && OculusCompat.shadowing();
        original.call(blockEntity, partialTick, poseStack, (!LightoSettings.tintEntities || bufferSource == null || skipShadow) ? bufferSource : (MultiBufferSource) renderType -> ChromaVertexConsumer.wrap(bufferSource.getBuffer(renderType), ChromaContext.entityTint()));
    }
}
