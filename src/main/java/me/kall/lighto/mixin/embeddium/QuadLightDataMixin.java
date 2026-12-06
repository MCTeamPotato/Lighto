package me.kall.lighto.mixin.embeddium;

import me.jellysquid.mods.sodium.client.model.light.data.QuadLightData;
import me.kall.lighto.render.Chroma;
import me.kall.lighto.compat.embeddium.ChromaQuad;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(QuadLightData.class)
public abstract class QuadLightDataMixin implements ChromaQuad {
    @Unique
    private int[] lighto$chroma;

    @Override
    public int[] lighto$chroma() {
        int[] chroma = this.lighto$chroma;
        if (chroma == null) {
            chroma = new int[]{Chroma.NEUTRAL, Chroma.NEUTRAL, Chroma.NEUTRAL, Chroma.NEUTRAL};
            this.lighto$chroma = chroma;
        }

        return chroma;
    }
}
