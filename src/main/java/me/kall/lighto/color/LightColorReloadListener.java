package me.kall.lighto.color;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.kall.lighto.LightoClient;
import me.kall.lighto.editor.LightColorEditSession;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Scans {@code assets/<namespace>/lighto/*.json} from every resource pack (the mod's own file is
 * the lowest priority pack) and pairs the result with the user table from the config directory.
 */
public final class LightColorReloadListener extends SimplePreparableReloadListener<LightColorReloadListener.Data> {
    private static final Logger LOGGER = LoggerFactory.getLogger("LightoResources");
    private static final LightColorReloadListener INSTANCE = new LightColorReloadListener();

    private LightColorReloadListener() {}

    public static LightColorReloadListener getInstance() {
        return INSTANCE;
    }

    public record Data(LightColorLayer base, LightColorLayer user) {}

    @Override
    protected @NotNull Data prepare(@NotNull ResourceManager manager, @NotNull ProfilerFiller profiler) {
        LightColorLayer base = new LightColorLayer();

        Map<ResourceLocation, List<Resource>> stacks = manager.listResourceStacks("lighto", path -> path.getPath().endsWith(".json"));

        List<ResourceLocation> order = new ArrayList<>(stacks.keySet());
        order.sort(null);

        for (ResourceLocation location : order) {
            for (Resource resource : stacks.get(location)) {
                try (BufferedReader reader = resource.openAsReader()) {
                    JsonElement element = JsonParser.parseReader(reader);
                    if (!element.isJsonObject()) continue;

                    JsonObject json = element.getAsJsonObject();
                    if (json.has("replace") && json.get("replace").getAsBoolean()) base.clear();

                    LightColorStore.readInto(json, base);
                } catch (Exception e) {
                    LOGGER.warn("Failed to read light color file {} from {}", location, resource.sourcePackId(), e);
                }
            }
        }

        if (base.emitters().isEmpty()) {
            LOGGER.warn("No light colors were loaded, colored lighting will be disabled");
        }

        return new Data(base, LightColorStore.read(LightColorStore.configPath()));
    }

    @Override
    protected void apply(@NotNull Data data, @NotNull ResourceManager manager, @NotNull ProfilerFiller profiler) {
        // A live session owns the user layer. Taking its copy instead of the file read during
        // prepare keeps unlushed edits alive across a resource reload.
        LightColorEditSession session = LightColorEditSession.active();
        LightColorLayer userLayer = session == null ? data.user() : session.layer().copy();

        LightColorStore.invalidateTags();
        LightColorTable.setLayers(data.base(), userLayer);
        LightoClient.onColorsReloaded();
    }
}
