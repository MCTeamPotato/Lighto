package me.kall.lighto.mixin.vanilla;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.VertexConsumer;
import me.kall.lighto.config.LightoSettings;
import me.kall.lighto.render.ChromaSampler;
import me.kall.lighto.render.ChromaVertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 按粒子所在位置的光色给粒子染色。
 *
 * <p>粒子的顶点色就是它自己的 {@code rCol/gCol/bCol}，所以和地形一样把色度乘进顶点色即可，
 * 不需要额外的渲染 pass。{@code ParticleEngine} 的批次是整批共用一个 {@link VertexConsumer}，
 * 因此只能在每个粒子写入之前单独包一层。
 */
@Mixin(ParticleEngine.class)
public abstract class ParticleEngineMixin {
    @WrapOperation(
            method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lnet/minecraft/client/renderer/LightTexture;Lnet/minecraft/client/Camera;FLnet/minecraft/client/renderer/culling/Frustum;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/particle/Particle;render(Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/client/Camera;F)V")
    )
    private void lighto$tintParticle(Particle particle, VertexConsumer buffer, Camera camera, float partialTick, Operation<Void> original) {
        ClientLevel level = Minecraft.getInstance().level;

        if (!LightoSettings.enabled || !LightoSettings.tintParticles || level == null) {
            original.call(particle, buffer, camera, partialTick);
            return;
        }

        Vec3 center = particle.getBoundingBox().getCenter();
        int tint = ChromaSampler.at(level, center.x, center.y, center.z);

        original.call(particle, ChromaVertexConsumer.wrap(buffer, tint, true), camera, partialTick);
    }
}
