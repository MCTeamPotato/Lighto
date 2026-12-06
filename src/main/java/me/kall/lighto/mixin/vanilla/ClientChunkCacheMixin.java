package me.kall.lighto.mixin.vanilla;

import me.kall.lighto.client.MeshRebuilder;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientChunkCache.class)
public abstract class ClientChunkCacheMixin {
    @Inject(method = "onLightUpdate", at = @At("HEAD"))
    private void lighto$onLightUpdate(LightLayer layer, @NotNull SectionPos pos, CallbackInfo callback) {
        MeshRebuilder.onLightUpdate(SectionPos.asLong(pos.x(), pos.y(), pos.z()));
    }
}
