package me.kall.lighto.compat.embeddium;

import me.jellysquid.mods.sodium.client.model.light.LightPipeline;
import me.jellysquid.mods.sodium.client.model.light.data.LightDataAccess;
import me.jellysquid.mods.sodium.client.model.light.data.QuadLightData;
import me.jellysquid.mods.sodium.client.model.quad.ModelQuadView;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public final class ChromaLightPipeline implements LightPipeline {
    private final LightPipeline delegate;
    private final LightDataAccess lightData;

    public ChromaLightPipeline(LightPipeline delegate, LightDataAccess lightData) {
        this.delegate = delegate;
        this.lightData = lightData;
    }

    @Override
    public void calculate(ModelQuadView quad, BlockPos pos, QuadLightData out, Direction cullFace, Direction lightFace, boolean shade) {
        this.delegate.calculate(quad, pos, out, cullFace, lightFace, shade);
        EmbeddiumChromaSampler.fill(this.lightData.getWorld(), quad, pos, lightFace, out);
    }

    @Override
    public void reset() {
        this.delegate.reset();
    }
}
