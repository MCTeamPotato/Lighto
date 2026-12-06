package me.kall.lighto.mixin.embeddium;

import me.jellysquid.mods.sodium.client.model.light.data.QuadLightData;
import me.jellysquid.mods.sodium.client.render.chunk.compile.pipeline.FluidRenderer;
import me.kall.lighto.render.Chroma;
import me.kall.lighto.compat.embeddium.ChromaQuad;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = FluidRenderer.class, remap = false)
public abstract class FluidRendererMixin {
    @Shadow @Final private int[] quadColors;
    @Shadow @Final private QuadLightData quadLightData;

    @Inject(method = "updateQuad", at = @At("RETURN"), remap = false)
    private void lighto$tint(CallbackInfo callback) {
        int[] chroma = ((ChromaQuad) this.quadLightData).lighto$chroma();

        for (int i = 0; i < 4; i++) {
            this.quadColors[i] = Chroma.multiplyABGR(this.quadColors[i], chroma[i]);
        }
    }
}
