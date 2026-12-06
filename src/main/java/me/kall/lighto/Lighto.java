package me.kall.lighto;

import me.kall.lighto.client.ClientHooks;
import me.kall.lighto.compat.Integration;
import me.kall.lighto.compat.cheaplighting.CheapLightingCompat;
import me.kall.lighto.config.LightoConfig;
import me.kall.lighto.ui.editor.LightColorEditor;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;

@Mod(Lighto.MOD_ID)
public final class Lighto {
    public static final String MOD_ID = "lighto";

    public Lighto(FMLJavaModLoadingContext context) {
        if (FMLEnvironment.dist != Dist.CLIENT) return;

        System.out.println("Naruto once said, let there be light. And there is Lighto.");

        ClientHooks.register();
        if (Integration.CHEAP_LIGHTING) CheapLightingCompat.register();

        context.registerConfig(ModConfig.Type.CLIENT, LightoConfig.SPEC);

        // The config button only exists when the editor can actually be built. Registering the
        // factory conditionally keeps the button away on NarutoUI-less installs, where the editor
        // classes could not even be loaded.
        if (ModList.get().isLoaded("narutoui")) {
            context.registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory.class,
                    () -> new ConfigScreenHandler.ConfigScreenFactory((minecraft, parent) -> LightColorEditor.create(parent)));
        }
    }
}
