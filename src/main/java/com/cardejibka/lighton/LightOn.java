package com.cardejibka.lighton;

import com.cardejibka.lighton.registry.ModCreativeTabs;
import com.cardejibka.lighton.registry.ModItems;
import com.cardejibka.lighton.registry.ModParticles;
import com.cardejibka.lighton.registry.ModSounds;
import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import org.slf4j.Logger;

@Mod(LightOn.MODID)
public class LightOn {
    public static final String MODID = "lighton";
    public static final Logger LOGGER = LogUtils.getLogger();

    public LightOn(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.CLIENT, LightConfig.SPEC);
        ModItems.register(modEventBus);
        ModParticles.register(modEventBus);
        ModSounds.register(modEventBus);
        ModCreativeTabs.register(modEventBus);

        modEventBus.addListener(this::commonSetup);
    }

    private void commonSetup(FMLCommonSetupEvent event) {
        LOGGER.info("LightOn loaded.");
    }
}
