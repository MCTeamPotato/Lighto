package me.kall.lighto.light;

import net.minecraft.core.Direction;

/**
 * Iterates the 16×16 cells on one face of a section.
 */
final class SectionBorders {
    private SectionBorders() {}

    interface VoxelVisitor {
        void visit(int x, int y, int z);
    }

    static void forEachFaceVoxel(int sectionX, int sectionY, int sectionZ, Direction dir, VoxelVisitor visitor) {
        int baseX = sectionX << 4;
        int baseY = sectionY << 4;
        int baseZ = sectionZ << 4;

        for (int a = 0; a < 16; a++) {
            for (int b = 0; b < 16; b++) {
                switch (dir.getAxis()) {
                    case X -> visitor.visit(dir.getStepX() > 0 ? baseX : baseX + 15, baseY + a, baseZ + b);
                    case Y -> visitor.visit(baseX + a, dir.getStepY() > 0 ? baseY : baseY + 15, baseZ + b);
                    default -> visitor.visit(baseX + a, baseY + b, dir.getStepZ() > 0 ? baseZ : baseZ + 15);
                }
            }
        }
    }
}
