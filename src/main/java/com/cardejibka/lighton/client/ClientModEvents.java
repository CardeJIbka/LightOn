package com.cardejibka.lighton.client;

import com.cardejibka.lighton.LightOn;
import com.cardejibka.lighton.client.particle.ArcParticle;
import com.cardejibka.lighton.client.particle.LighterFlameParticle;
import com.cardejibka.lighton.client.particle.LighterFx;
import com.cardejibka.lighton.registry.ModParticles;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;

@EventBusSubscriber(modid = LightOn.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public class ClientModEvents {
    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(LighterFx::init);
    }

    @SubscribeEvent
    public static void registerParticleProviders(RegisterParticleProvidersEvent event) {
        event.registerSpecial(ModParticles.ELECTRIC_ARC.get(), new ArcParticle.Provider());
        event.registerSpecial(ModParticles.LIGHTER_FLAME.get(), new LighterFlameParticle.Provider());
    }
}
