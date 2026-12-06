package me.kall.lighto.render;

import me.kall.lighto.config.LightoSettings;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;

/**
 * Samples the light field at a position. The Sodium-specific quad path lives in
 * {@code compat.embeddium.EmbeddiumChromaSampler}.
 */
public final class ChromaSampler {

    private ChromaSampler() {}

    public static int at(BlockAndTintGetter world, @NotNull BlockPos pos) {
        return at(world, pos.getX(), pos.getY(), pos.getZ());
    }

    /**
     * Samples the chroma where an entity is actually lit.
     *
     * <p>{@code EntityRenderDispatcher} hands the renderer coordinates relative to the camera, so
     * they must not be passed to the world sampling methods above: doing that reads the block at
     * {@code entityPos - cameraPos} around the world origin, which makes the tint follow the view
     * direction instead of the entity. Sampling {@link Entity#getLightProbePosition} uses the same
     * cell the entity model takes its light from, so the tint matches what the model is lit with.
     *
     * @param entity       the entity being rendered
     * @param partialTicks the frame's partial tick
     * @return the tint, {@link Chroma#NEUTRAL} when nothing applies
     */
    public static int at(@NotNull Entity entity, float partialTicks) {
        if (!LightoSettings.enabled || LightoSettings.strength <= 1.0E-4F) return Chroma.NEUTRAL;

        Vec3 probe = entity.getLightProbePosition(partialTicks);
        return at(entity.level(), probe.x, probe.y, probe.z);
    }

    public static int at(BlockAndTintGetter world, double x, double y, double z) {
        float strength = LightoSettings.strength;
        if (!LightoSettings.enabled || strength <= 1.0E-4F || world == null) return Chroma.NEUTRAL;

        BlockPos pos = BlockPos.containing(x, y, z);
        int packed = Chroma.packed(world, pos.getX(), pos.getY(), pos.getZ());
        if (packed == 0) return Chroma.NEUTRAL;

        int block = world.getBrightness(LightLayer.BLOCK, pos) * 16;
        int sky = world.getBrightness(LightLayer.SKY, pos) * 16;
        float weight = Chroma.weight(block, sky) * strength;

        return weight <= 0.0F ? Chroma.NEUTRAL : Chroma.blend(Chroma.normalize(packed), weight);
    }
}
