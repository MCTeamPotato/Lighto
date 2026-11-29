package me.kall.lighto.mixin;

import com.llamalad7.mixinextras.MixinExtrasBootstrap;
import net.minecraftforge.fml.loading.FMLLoader;
import org.jetbrains.annotations.NotNull;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

public class LightoMixinPlugin implements IMixinConfigPlugin {
    private static final String EMBEDDIUM_MIXINS = "me.kall.lighto.mixin.embeddium.";
    private static final String CHEAP_LIGHTING_MIXINS = "me.kall.lighto.mixin.cheaplighting.";

    @Override
    public void onLoad(String s) {
        MixinExtrasBootstrap.init();
    }

    @Override
    public boolean shouldApplyMixin(String targetClass, @NotNull String mixinClass) {
        if (mixinClass.startsWith(EMBEDDIUM_MIXINS)) return isLoaded("embeddium");
        if (mixinClass.startsWith(CHEAP_LIGHTING_MIXINS)) return isLoaded("cheaplighting");

        return true;
    }

    private static boolean isLoaded(String modId) {
        try {
            return FMLLoader.getLoadingModList().getModFileById(modId) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> set, Set<String> set1) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String s, ClassNode classNode, String s1, IMixinInfo iMixinInfo) {}
    @Override public void postApply(String s, ClassNode classNode, String s1, IMixinInfo iMixinInfo) {}
}
