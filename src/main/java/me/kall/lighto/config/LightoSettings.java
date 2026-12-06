package me.kall.lighto.config;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public final class LightoSettings {
    public static volatile boolean enabled = true;
    public static volatile float strength = 1.0F;
    public static volatile float skyInfluence = 1.0F;
    public static volatile boolean tintEntities = true;
    public static volatile boolean tintParticles = true;
    public static volatile boolean tintShadowPass = true;
    public static volatile int rebuildsPerTick = 32;

    private static final List<Consumer<Boolean>> ENABLED_LISTENERS = new ArrayList<>();

    private LightoSettings() {}

    public static void addEnabledListener(Consumer<Boolean> listener) {
        ENABLED_LISTENERS.add(listener);
    }

    public static void refresh() {
        boolean wasEnabled = enabled;
        enabled = LightoConfig.ENABLED.get();
        strength = LightoConfig.STRENGTH.get().floatValue();
        skyInfluence = LightoConfig.SKY_INFLUENCE.get().floatValue();
        tintEntities = LightoConfig.TINT_ENTITIES.get();
        tintParticles = LightoConfig.TINT_PARTICLES.get();
        tintShadowPass = LightoConfig.TINT_SHADOW_PASS.get();
        rebuildsPerTick = LightoConfig.REBUILDS_PER_TICK.get();

        if (wasEnabled != enabled) {
            for (Consumer<Boolean> listener : List.copyOf(ENABLED_LISTENERS)) {
                listener.accept(enabled);
            }
        }
    }
}
