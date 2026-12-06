package me.kall.lighto.mixin.embeddium;

import me.jellysquid.mods.sodium.client.model.light.LightMode;
import me.jellysquid.mods.sodium.client.model.light.LightPipeline;
import me.jellysquid.mods.sodium.client.model.light.LightPipelineProvider;
import me.kall.lighto.compat.embeddium.ChromaLightPipeline;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LightPipelineProvider.class)
public abstract class LightPipelineProviderMixin {
    @Unique
    private LightPipeline[] lighto$pipelines;

    @Inject(method = "getLighter", at = @At("RETURN"), cancellable = true, remap = false)
    private void lighto$wrap(LightMode mode, @NotNull CallbackInfoReturnable<LightPipeline> callback) {
        LightPipeline original = callback.getReturnValue();
        if (original == null) return;

        LightPipeline[] pipelines = this.lighto$pipelines;
        if (pipelines == null) {
            pipelines = new LightPipeline[LightMode.values().length];
            this.lighto$pipelines = pipelines;
        }

        int index = mode.ordinal();
        LightPipeline wrapped = pipelines[index];

        if (wrapped == null) {
            wrapped = new ChromaLightPipeline(original, ((LightPipelineProvider) (Object) this).getLightData());
            pipelines[index] = wrapped;
        }

        callback.setReturnValue(wrapped);
    }
}
