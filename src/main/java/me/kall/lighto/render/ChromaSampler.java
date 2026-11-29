package me.kall.lighto.render;

import me.jellysquid.mods.sodium.client.model.light.data.QuadLightData;
import me.jellysquid.mods.sodium.client.model.quad.ModelQuadView;
import me.kall.lighto.LightoSettings;
import me.kall.lighto.compat.DynamicLights;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.LightLayer;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;

public final class ChromaSampler {

    private ChromaSampler() {}

    public static void fill(BlockAndTintGetter world, ModelQuadView quad, BlockPos pos, Direction face, QuadLightData out) {
        int[] chroma = ((ChromaQuad) out).lighto$chroma();
        float strength = LightoSettings.strength;

        if (!LightoSettings.enabled || strength <= 1.0E-4F || world == null) {
            Arrays.fill(chroma, Chroma.NEUTRAL);
            return;
        }

        for (int i = 0; i < 4; i++) {
            int light = out.lm[i];
            float weight = Chroma.weight(light & 0xFF, light >> 16 & 0xFF) * strength;
            if (weight <= 0.0F) {
                chroma[i] = Chroma.NEUTRAL;
                continue;
            }

            int packed = cornerPacked(world, pos, face, quad.getX(i), quad.getY(i), quad.getZ(i));

            // 动态光源（CheapLighting）不在方块世界里，只能按距离在这里叠加
            packed = DynamicLights.sample(
                    pos.getX() + quad.getX(i),
                    pos.getY() + quad.getY(i),
                    pos.getZ() + quad.getZ(i),
                    packed);

            chroma[i] = packed == 0 ? Chroma.NEUTRAL : Chroma.blend(Chroma.normalize(packed), weight);
        }
    }

    /**
     * 顶点色度取"面外侧 2×2 格"的平均，和原版 AO 的采样范围一致。
     *
     * <p>单独取一格会让每个面变成常数色，相邻方块之间直接硬切；
     * 四点平均之后，共享顶点的两个面拿到的是同一批格子，过渡才连续。
     */
    private static int cornerPacked(BlockAndTintGetter world, BlockPos pos, Direction face,
                                    float qx, float qy, float qz) {
        if (face == null) {
            return Chroma.packed(world, Mth.floor(pos.getX() + qx), Mth.floor(pos.getY() + qy), Mth.floor(pos.getZ() + qz));
        }

        int baseX = pos.getX() + face.getStepX();
        int baseY = pos.getY() + face.getStepY();
        int baseZ = pos.getZ() + face.getStepZ();

        Direction.Axis axis = face.getAxis();
        boolean spanX = axis != Direction.Axis.X;
        boolean spanY = axis != Direction.Axis.Y;
        boolean spanZ = axis != Direction.Axis.Z;

        int stepX = spanX ? (qx < 0.5F ? -1 : 1) : 0;
        int stepY = spanY ? (qy < 0.5F ? -1 : 1) : 0;
        int stepZ = spanZ ? (qz < 0.5F ? -1 : 1) : 0;

        int red = 0;
        int green = 0;
        int blue = 0;
        int samples = 0;

        for (int a = 0; a <= (spanX ? 1 : 0); a++) {
            for (int b = 0; b <= (spanY ? 1 : 0); b++) {
                for (int c = 0; c <= (spanZ ? 1 : 0); c++) {
                    int packed = Chroma.packed(world, baseX + a * stepX, baseY + b * stepY, baseZ + c * stepZ);
                    if (packed == 0) {
                        continue;
                    }

                    red += packed & 15;
                    green += packed >> 4 & 15;
                    blue += packed >> 8 & 15;
                    samples++;
                }
            }
        }

        if (samples == 0) {
            return 0;
        }

        red /= samples;
        green /= samples;
        blue /= samples;
        return red | green << 4 | blue << 8;
    }

    public static int at(BlockAndTintGetter world, @NotNull BlockPos pos) {
        return at(world, pos.getX(), pos.getY(), pos.getZ());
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
