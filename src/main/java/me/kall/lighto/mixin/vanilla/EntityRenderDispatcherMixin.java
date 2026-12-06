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
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private void lighto$pushChroma(Entity entity, double x, double y, double z, float yaw, float partial, PoseStack pose, MultiBufferSource buffer, int light, CallbackInfo callback) {
        if (!LightoSettings.tintEntities) {
            ChromaContext.pushEntity(Chroma.NEUTRAL);
            return;
        }

        // x/y/z are camera relative; sample the entity itself instead.
        ChromaContext.pushEntity(ChromaSampler.at(entity, partial));
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void lighto$popChroma(CallbackInfo callback) {
        ChromaContext.popEntity();
    }

    @WrapMethod(method = "render")
    private <E extends Entity> void lighto$wrapBuffer(E entity, double x, double y, double z, float rotationYaw, float partialTicks, PoseStack poseStack, MultiBufferSource buffer, int packedLight, @NotNull Operation<Void> original) {
        boolean skipShadow = LightoSettings.enabled && !LightoSettings.tintShadowPass && OculusCompat.shadowing();
        original.call(entity, x, y, z, rotationYaw, partialTicks, poseStack, (!LightoSettings.enabled || !LightoSettings.tintEntities || buffer == null || skipShadow) ? buffer : (MultiBufferSource) renderType -> ChromaVertexConsumer.wrap(buffer.getBuffer(renderType), ChromaContext.entityTint()), packedLight);
    }
}
