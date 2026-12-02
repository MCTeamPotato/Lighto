package me.kall.lighto;

public final class LightoSettings {
    public static volatile boolean enabled = true;
    public static volatile float strength = 1.0F;
    public static volatile float skyInfluence = 1.0F;
    public static volatile boolean tintEntities = true;
    public static volatile boolean tintParticles = true;
    public static volatile boolean tintShadowPass = true;
    public static volatile int rebuildsPerTick = 32;

    private LightoSettings() {}

    public static void refresh() {
        boolean wasEnabled = enabled;
        enabled = LightoConfig.ENABLED.get();
        strength = LightoConfig.STRENGTH.get().floatValue();
        skyInfluence = LightoConfig.SKY_INFLUENCE.get().floatValue();
        tintEntities = LightoConfig.TINT_ENTITIES.get();
        tintParticles = LightoConfig.TINT_PARTICLES.get();
        tintShadowPass = LightoConfig.TINT_SHADOW_PASS.get();
        rebuildsPerTick = LightoConfig.REBUILDS_PER_TICK.get();

        if (wasEnabled != enabled) LightoClient.onEnabledChanged(enabled);
    }
}
