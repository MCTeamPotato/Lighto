package me.kall.lighto.table;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.registries.ForgeRegistries;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Block-id conversion used by the config, the command and the editor.
 */
public final class BlockIds {
    private BlockIds() {}

    public static @Nullable Block byId(@NotNull String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        if (location == null) return null;
        return ForgeRegistries.BLOCKS.getValue(location);
    }

    public static @NotNull String idOf(@NotNull Block block) {
        ResourceLocation key = ForgeRegistries.BLOCKS.getKey(block);
        return key == null ? "minecraft:air" : key.toString();
    }
}
