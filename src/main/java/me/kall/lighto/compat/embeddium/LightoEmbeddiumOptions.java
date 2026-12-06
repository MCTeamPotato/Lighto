package me.kall.lighto.compat.embeddium;

import com.google.common.collect.ImmutableList;
import me.jellysquid.mods.sodium.client.gui.options.OptionGroup;
import me.jellysquid.mods.sodium.client.gui.options.OptionImpact;
import me.jellysquid.mods.sodium.client.gui.options.OptionImpl;
import me.jellysquid.mods.sodium.client.gui.options.OptionPage;
import me.jellysquid.mods.sodium.client.gui.options.control.ControlValueFormatter;
import me.jellysquid.mods.sodium.client.gui.options.control.SliderControl;
import me.jellysquid.mods.sodium.client.gui.options.control.TickBoxControl;
import me.jellysquid.mods.sodium.client.gui.options.storage.OptionStorage;
import me.kall.lighto.config.LightoConfig;
import me.kall.lighto.config.LightoSettings;
import net.minecraft.network.chat.Component;
import org.embeddedt.embeddium.api.OptionGUIConstructionEvent;
import org.embeddedt.embeddium.client.gui.options.OptionIdentifier;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.BiConsumer;
import java.util.function.Function;

public final class LightoEmbeddiumOptions {
    private static final Logger LOGGER = LoggerFactory.getLogger("Lighto/Options");
    private static final Storage STORAGE = new Storage();

    private LightoEmbeddiumOptions() {
    }

    public static void register() {
        OptionGUIConstructionEvent.BUS.addListener(event -> {
            OptionPage page;

            try {
                page = createPage();
            } catch (Throwable throwable) {
                LOGGER.error("Failed to build the Lighto options page, skipping it", throwable);
                return;
            }

            event.addPage(page);
        });
    }

    private static @NotNull OptionPage createPage() {
        OptionGroup light = OptionGroup.createBuilder()
                .setId(OptionIdentifier.create("lighto", "group_light"))
                .add(toggle("enabled", (data, value) -> data.enabled = value, data -> data.enabled, OptionImpact.MEDIUM))
                .add(slider("strength", 0, 100, 5, (data, value) -> data.strength = value, data -> data.strength, ControlValueFormatter.percentage(), OptionImpact.LOW))
                .add(slider("sky_influence", 0, 100, 5, (data, value) -> data.skyInfluence = value, data -> data.skyInfluence, ControlValueFormatter.percentage(), OptionImpact.LOW))
                .add(toggle("tint_entities", (data, value) -> data.tintEntities = value, data -> data.tintEntities, OptionImpact.LOW))
                .add(toggle("tint_particles", (data, value) -> data.tintParticles = value, data -> data.tintParticles, OptionImpact.LOW))
                .add(toggle("tint_shadow_pass", (data, value) -> data.tintShadowPass = value, data -> data.tintShadowPass, OptionImpact.LOW))
                .add(slider("rebuilds_per_tick", 1, 256, 1, (data, value) -> data.rebuildsPerTick = value, data -> data.rebuildsPerTick, ControlValueFormatter.number(), OptionImpact.MEDIUM))
                .build();

        return new OptionPage(OptionIdentifier.create("lighto", "colored_light"), Component.translatable("lighto.options.page"), ImmutableList.of(light));
    }

    private static OptionImpl<Data, Boolean> toggle(String path, BiConsumer<Data, Boolean> setter, Function<Data, Boolean> getter, OptionImpact impact) {
        return OptionImpl.createBuilder(Boolean.class, STORAGE)
                .setId(OptionIdentifier.create("lighto", path, Boolean.class))
                .setName(Component.translatable("lighto.options." + path))
                .setTooltip(Component.translatable("lighto.options." + path + ".tooltip"))
                .setBinding(setter, getter)
                .setControl(TickBoxControl::new)
                .setImpact(impact)
                .build();
    }

    private static OptionImpl<Data, Integer> slider(String path, int min, int max, int step, BiConsumer<Data, Integer> setter, Function<Data, Integer> getter, ControlValueFormatter formatter, OptionImpact impact) {
        return OptionImpl.createBuilder(Integer.class, STORAGE)
                .setId(OptionIdentifier.create("lighto", path, Integer.class))
                .setName(Component.translatable("lighto.options." + path))
                .setTooltip(Component.translatable("lighto.options." + path + ".tooltip"))
                .setBinding(setter, getter)
                .setControl(option -> new SliderControl(option, min, max, step, formatter))
                .setImpact(impact)
                .build();
    }

    private static final class Data {
        private boolean enabled = LightoSettings.enabled;
        private int strength = Math.round(LightoSettings.strength * 100.0F);
        private int skyInfluence = Math.round(LightoSettings.skyInfluence * 100.0F);
        private boolean tintEntities = LightoSettings.tintEntities;
        private boolean tintParticles = LightoSettings.tintParticles;
        private boolean tintShadowPass = LightoSettings.tintShadowPass;
        private int rebuildsPerTick = LightoSettings.rebuildsPerTick;
    }

    private static final class Storage implements OptionStorage<Data> {
        private final Data data = new Data();

        @Override
        public Data getData() {
            return this.data;
        }

        @Override
        public void save() {
            LightoConfig.ENABLED.set(this.data.enabled);
            LightoConfig.STRENGTH.set(this.data.strength / 100.0D);
            LightoConfig.SKY_INFLUENCE.set(this.data.skyInfluence / 100.0D);
            LightoConfig.TINT_ENTITIES.set(this.data.tintEntities);
            LightoConfig.TINT_PARTICLES.set(this.data.tintParticles);
            LightoConfig.TINT_SHADOW_PASS.set(this.data.tintShadowPass);
            LightoConfig.REBUILDS_PER_TICK.set(this.data.rebuildsPerTick);
            LightoConfig.save();
            LightoSettings.refresh();
        }
    }
}
