package com.cardejibka.lighton.client;

import com.cardejibka.lighton.LightOn;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = LightOn.MODID, value = Dist.CLIENT)
public final class CameraMotion {
    private static float lastYaw;
    private static float lastPitch;
    private static boolean initialised;
    private static float delta;
    private static float yawDelta;
    private static float pitchDelta;

    private CameraMotion() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Player player = Minecraft.getInstance().player;
        if (player == null) {
            delta = 0.0F;
            yawDelta = 0.0F;
            pitchDelta = 0.0F;
            initialised = false;
            return;
        }
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        if (!initialised) {
            lastYaw = yaw;
            lastPitch = pitch;
            initialised = true;
            delta = 0.0F;
            yawDelta = 0.0F;
            pitchDelta = 0.0F;
            return;
        }
        yawDelta = Mth.wrapDegrees(yaw - lastYaw);
        pitchDelta = pitch - lastPitch;
        delta = Math.abs(yawDelta) + Math.abs(pitchDelta);
        lastYaw = yaw;
        lastPitch = pitch;
    }

    public static float delta() {
        return delta;
    }

    public static float yawDelta() {
        return yawDelta;
    }

    public static float pitchDelta() {
        return pitchDelta;
    }
}