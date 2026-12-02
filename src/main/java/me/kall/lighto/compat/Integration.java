package me.kall.lighto.compat;

import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.LoadingModList;
import org.jetbrains.annotations.NotNull;

/**
 * Early mod-presence checks, in the same shape as NarutoLoading's {@code Integration}.
 *
 * <p>{@link LoadingModList} is available before {@code ModList}, so this class can be touched from
 * mixin setup without forcing another mod's classes to load.
 */
public final class Integration {
    /**
     * Emberlens ships under the {@code oculus} mod id; NeoForge Iris uses {@code iris}. The Iris
     * API class is the same in both, so the optional compat class can be shared.
     */
    public static final boolean IRIS = modLoaded("oculus") || modLoaded("iris");

    private Integration() {}

    public static boolean modLoaded(@NotNull String modId) {
        LoadingModList modList = FMLLoader.getLoadingModList();
        return modList != null && modList.getModFileById(modId) != null;
    }
}
