package me.kall.lighto.test;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import me.kall.lighto.Lighto;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.registries.ForgeRegistries;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Dumps the light emission of every registered block. The value is read from the block's default
 * state rather than from a placed cube, so nothing is written to the world.
 */
@Mod.EventBusSubscriber(modid = Lighto.MOD_ID)
public final class LightEmissionDetection {
    private static final boolean ENABLE = false;

    private static final Logger LOGGER = LoggerFactory.getLogger("LightoLightEmission");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private static final ExecutorService IO = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Lighto-Emission-Export");
        thread.setDaemon(true);
        return thread;
    });

    private static boolean filled;

    @SubscribeEvent
    public static void trigger(TickEvent.@NotNull ClientTickEvent event) {
        if (ENABLE) {
            if (!event.phase.equals(TickEvent.Phase.END) || filled) return;

            LocalPlayer player = Minecraft.getInstance().player;
            if (player == null || !player.isShiftKeyDown()) return;

            filled = true;
            export(collect());
        }
    }

    /**
     * @return the emitters keyed by block id, sorted by id
     */
    private static @NotNull Map<String, Integer> collect() {
        Map<String, Integer> emitters = new TreeMap<>();
        int seen = 0;

        for (Block block : ForgeRegistries.BLOCKS.getValues()) {
            seen++;
            int emission = block.defaultBlockState().getLightEmission();
            if (emission <= 0) continue;

            ResourceLocation key = ForgeRegistries.BLOCKS.getKey(block);
            if (key != null) emitters.put(key.toString(), emission);
        }

        LOGGER.info("Scanned {} blocks, {} of them emit light", seen, emitters.size());
        return emitters;
    }

    /**
     * Hands the collected emitters to a background thread, so neither building the JSON tree nor
     * writing it to disk stalls the client tick. The map is not touched again after this call.
     */
    private static void export(@NotNull Map<String, Integer> emitters) {
        IO.execute(() -> write(emitters));
    }

    private static void write(@NotNull Map<String, Integer> emitters) {
        JsonObject root = new JsonObject();
        emitters.forEach(root::addProperty);

        Path file = FMLPaths.GAMEDIR.get().resolve("lighto_light_emission.json");
        try {
            Files.writeString(file, GSON.toJson(root), StandardCharsets.UTF_8);
            LOGGER.info("Exported {} emitters to {}", emitters.size(), file);
        } catch (IOException e) {
            LOGGER.error("Failed to export light emission to {}", file, e);
        }
    }
}
