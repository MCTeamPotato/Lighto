package me.kall.lighto.mixin.embeddium;

import me.jellysquid.mods.sodium.client.world.WorldSlice;
import me.jellysquid.mods.sodium.client.world.cloned.ChunkRenderContext;
import me.kall.lighto.light.ColorChunk;
import me.kall.lighto.light.ColorStorage;
import me.kall.lighto.render.ChromaView;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = WorldSlice.class, remap = false)
public abstract class WorldSliceMixin implements ChromaView {
    @Shadow private int originX;
    @Shadow private int originY;
    @Shadow private int originZ;

    @Unique private ColorChunk[] lighto$chunks;
    @Unique private int lighto$perAxis = 3;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void lighto$init(CallbackInfo callback) {
        this.lighto$ensure(27);
    }

    @Inject(method = "copySectionData", at = @At("RETURN"))
    private void lighto$copyColors(@NotNull ChunkRenderContext context, int sectionIndex, CallbackInfo callback) {
        this.lighto$ensure(context.getSections().length);
        this.lighto$chunks[sectionIndex] = ColorStorage.get(context.getSections()[sectionIndex].getPosition().asLong());
    }

    @Unique
    private void lighto$ensure(int length) {
        if (this.lighto$chunks != null && this.lighto$chunks.length == length) return;

        this.lighto$chunks = new ColorChunk[length];
        this.lighto$perAxis = Math.max(1, (int) Math.round(Math.cbrt(length)));
    }

    @Override
    public int lighto$chromaAt(int x, int y, int z) {
        ColorChunk[] chunks = this.lighto$chunks;
        if (chunks == null) return 0;

        int relX = x - this.originX;
        int relY = y - this.originY;
        int relZ = z - this.originZ;
        int limit = this.lighto$perAxis * 16;

        if (relX < 0 || relY < 0 || relZ < 0 || relX >= limit || relY >= limit || relZ >= limit) return 0;

        ColorChunk chunk = chunks[(relY >> 4) * this.lighto$perAxis * this.lighto$perAxis + (relZ >> 4) * this.lighto$perAxis + (relX >> 4)];
        return chunk == null ? 0 : chunk.get(relX & 15, relY & 15, relZ & 15);
    }
}
