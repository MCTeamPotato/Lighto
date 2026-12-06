package me.kall.lighto.compat;

import net.minecraftforge.fml.loading.FMLLoader;
import org.jetbrains.annotations.NotNull;

public final class Integration {
    public static final boolean OCULUS = modLoaded("oculus");
    public static final boolean EMBEDDIUM = modLoaded("embeddium");
    public static final boolean CHEAP_LIGHTING = modLoaded("cheaplighting");

    private Integration() {}

    public static boolean modLoaded(@NotNull String modId) {
        return FMLLoader.getLoadingModList().getModFileById(modId) != null;
    }
}
