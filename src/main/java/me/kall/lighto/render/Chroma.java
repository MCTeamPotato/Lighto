package me.kall.lighto.render;

import me.kall.lighto.config.LightoSettings;
import me.kall.lighto.light.ColorChunk;
import me.kall.lighto.light.ColorStorage;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockAndTintGetter;

public final class Chroma {
    public static final int NEUTRAL = 0xFFFFFF;

    private static final int[] NORMALIZED = new int[ColorChunk.PACKED_MASK + 1];

    static {
        for (int packed = 0; packed <= ColorChunk.PACKED_MASK; packed++) {
            int r = ColorChunk.red(packed);
            int g = ColorChunk.green(packed);
            int b = ColorChunk.blue(packed);
            int max = Math.max(r, Math.max(g, b));
            NORMALIZED[packed] = max == 0 ? NEUTRAL : (r * 255 / max) << 16 | (g * 255 / max) << 8 | b * 255 / max;
        }
    }

    private Chroma() {}

    public static int normalize(int packed) {
        return NORMALIZED[packed & ColorChunk.PACKED_MASK];
    }

    /**
     * 按原版亮度给色度加权：天空光占主导的地方不染色。
     *
     * <p>{@code skyInfluence} 控制天空光的稀释力度：1.0 是物理混合（白天室外被白色天光冲淡），
     * 调小则只要有方块光就按比例上色。
     */
    public static float weight(int blockLight, int skyLight) {
        float block = blockLight / 240.0F;
        float sky = skyLight / 240.0F * LightoSettings.skyInfluence;
        float total = block + sky;
        if (total <= 1.0E-4F) return 0.0F;

        float weight = block / total;
        return weight * Mth.clamp(block / 0.25F, 0.0F, 1.0F);
    }

    public static int blend(int rgb, float weight) {
        if (weight <= 0.0F) return NEUTRAL;
        if (weight >= 1.0F) return rgb;

        int r = (int) (255 + (((rgb >> 16) & 0xFF) - 255) * weight);
        int g = (int) (255 + (((rgb >> 8) & 0xFF) - 255) * weight);
        int b = (int) (255 + ((rgb & 0xFF) - 255) * weight);
        return r << 16 | g << 8 | b;
    }

    public static int multiplyABGR(int abgr, int rgb) {
        if (rgb == NEUTRAL) return abgr;

        int r = ((abgr & 0xFF) * (rgb >> 16 & 0xFF)) / 255;
        int g = ((abgr >> 8 & 0xFF) * (rgb >> 8 & 0xFF)) / 255;
        int b = ((abgr >> 16 & 0xFF) * (rgb & 0xFF)) / 255;

        return abgr & 0xFF000000 | b << 16 | g << 8 | r;
    }

    public static int sample(BlockAndTintGetter world, double x, double y, double z) {
        return normalize(packed(world, Mth.floor(x), Mth.floor(y), Mth.floor(z)));
    }

    public static int sample(BlockAndTintGetter world, int x, int y, int z) {
        return normalize(packed(world, x, y, z));
    }

    /**
     * 原始打包色度（0 = 完全没有任何颜色）。
     */
    public static int packed(BlockAndTintGetter world, int x, int y, int z) {
        return world instanceof ChromaView view ? view.lighto$chromaAt(x, y, z) : ColorStorage.getBlock(x, y, z);
    }
}
