package com.cardejibka.lighton;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class LightConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue VANILLA_LIGHTS;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        VANILLA_LIGHTS = builder
                .comment("ЭКСПЕРИМЕНТАЛЬНО. Свет Light On от ванильных источников (факелы, лава, лампы; в мире и в руке).",
                        "EXPERIMENTAL. Light On lighting for vanilla light sources (torches, lava, lamps; placed and held).")
                .define("experimentalVanillaLights", false);
        SPEC = builder.build();
    }

    private LightConfig() {
    }

    public static boolean vanillaLights() {
        return SPEC.isLoaded() && VANILLA_LIGHTS.get();
    }
}
