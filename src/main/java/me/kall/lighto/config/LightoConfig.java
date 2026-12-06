package me.kall.lighto.config;

import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.config.ModConfig;

public final class LightoConfig {
    public static final ForgeConfigSpec SPEC;

    public static final ForgeConfigSpec.BooleanValue ENABLED;
    public static final ForgeConfigSpec.DoubleValue STRENGTH;
    public static final ForgeConfigSpec.DoubleValue SKY_INFLUENCE;
    public static final ForgeConfigSpec.BooleanValue TINT_ENTITIES;
    public static final ForgeConfigSpec.BooleanValue TINT_PARTICLES;
    public static final ForgeConfigSpec.BooleanValue TINT_SHADOW_PASS;
    public static final ForgeConfigSpec.IntValue REBUILDS_PER_TICK;

    private static volatile ModConfig config;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();

        builder.comment("Colored block light. Brightness still comes from the vanilla light engine; this only adds hue.").push("colored_light");
        ENABLED = builder.define("enabled", true);
        STRENGTH = builder.defineInRange("strength", 1.0D, 0.0D, 1.0D);
        SKY_INFLUENCE = builder.comment("How much sky light dilutes the tint. 1.0 = physical mixing (colored lamps look washed out", "in daylight), 0.0 = any block light fully tints even under open sky.").defineInRange("sky_influence", 1.0D, 0.0D, 1.0D);
        TINT_ENTITIES = builder.define("tint_entities", true);
        TINT_PARTICLES = builder.define("tint_particles", true);
        TINT_SHADOW_PASS = builder.comment("Tint entities in an Iris/Oculus shadow pass too. Turn this off to keep", "shadows neutral while the lit scene stays colored. Default true preserves prior behavior.").define("tint_shadow_pass", true);
        REBUILDS_PER_TICK = builder.defineInRange("rebuilds_per_tick", 32, 1, 512);
        builder.pop();

        SPEC = builder.build();
    }

    private LightoConfig() {}

    public static void attach(ModConfig modConfig) {
        config = modConfig;
    }

    public static void save() {
        ModConfig current = config;
        if (current != null) current.save();
    }
}
