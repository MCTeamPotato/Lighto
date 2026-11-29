package me.kall.lighto.compat;

import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;
import net.minecraftforge.fml.ModList;

public final class MeshInvalidator {
    private static final boolean SODIUM = ModList.get().isLoaded("embeddium");

    private MeshInvalidator() {}

    public static void invalidate(long sectionKey) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return;

        int x = SectionPos.x(sectionKey);
        int y = SectionPos.y(sectionKey);
        int z = SectionPos.z(sectionKey);

        if (SODIUM) {
            SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
            if (renderer != null) {
                renderer.scheduleRebuildForChunk(x, y, z, false);
                return;
            }
        }

        minecraft.levelRenderer.setSectionDirty(x, y, z);
    }
}
