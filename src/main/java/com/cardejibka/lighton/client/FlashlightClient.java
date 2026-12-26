package com.cardejibka.lighton.client;

import com.cardejibka.lighton.LightOn;
import com.cardejibka.lighton.client.light.FlashlightLight;
import com.cardejibka.lighton.item.FlashlightItem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.joml.Vector3f;

@EventBusSubscriber(modid = LightOn.MODID, value = Dist.CLIENT)
public final class FlashlightClient {
    public static final double RANGE = 22.0D;
    public static final float BEAM_TAN = 0.15F;

    private static final float LENS_X = 0.50F;
    private static final float LENS_Y = -0.40F;
    private static final float LENS_Z = -0.90F;

    private static float ramp;
    private static float rampO;
    private static float chargeFraction = 1.0F;
    private static float zoom = 1.0F;
    private static float zoomO = 1.0F;
    private static int tick;

    private FlashlightClient() {
    }

    public static ItemStack heldStack(Player player) {
        ItemStack main = player.getMainHandItem();
        if (main.getItem() instanceof FlashlightItem && FlashlightItem.isOn(main)) {
            return main;
        }
        ItemStack off = player.getOffhandItem();
        if (off.getItem() instanceof FlashlightItem && FlashlightItem.isOn(off)) {
            return off;
        }
        return ItemStack.EMPTY;
    }

    public static boolean isHoldingOn(Player player) {
        return !heldStack(player).isEmpty();
    }

    public static float intensity(float partialTick) {
        Player self = Minecraft.getInstance().player;
        float r = self != null && isHoldingOn(self) ? 1.0F : 0.0F;
        if (r <= 0.0F) {
            return 0.0F;
        }
        float t = tick + partialTick;
        float f = chargeFraction;
        float battery = f >= 0.25F ? 1.0F : 0.45F + 0.55F * smooth(f / 0.25F);
        float flicker = 1.0F - 0.025F * (0.5F + 0.5F * Mth.sin(t * 0.9F) * Mth.sin(t * 0.37F + 1.1F));
        if (f < 0.12F) {
            float n = Mth.sin(t * 1.7F) * Mth.sin(t * 2.9F + 1.3F) * Mth.sin(t * 7.1F);
            if (n > 0.35F) {
                flicker *= 0.25F;
            }
        }
        return r * battery * flicker;
    }

    public static float zoom(Player player, ItemStack stack, float partialTick) {
        return player == Minecraft.getInstance().player
                ? Mth.lerp(partialTick, zoomO, zoom) : FlashlightItem.zoomOf(stack);
    }

    public static float fogBonus() {
        return 14.0F * Mth.lerp(1.0F, rampO, ramp);
    }

    private static float smooth(float x) {
        x = Mth.clamp(x, 0.0F, 1.0F);
        return x * x * (3.0F - 2.0F * x);
    }

    public static Vec3 lens(Player player, Camera camera, float pt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.getCameraType().isFirstPerson()) {
            ItemStack held = heldStack(player);
            boolean mainHand = held.isEmpty() ? player.getMainHandItem().getItem() instanceof FlashlightItem
                    : held == player.getMainHandItem();
            HumanoidArm arm = mainHand ? player.getMainArm() : player.getMainArm().getOpposite();
            float side = arm == HumanoidArm.LEFT ? -1.0F : 1.0F;
            return LighterAnchor.worldFromHandPoint(camera, new Vector3f(side * LENS_X, LENS_Y, LENS_Z), pt);
        }
        Vec3 eye = player.getEyePosition(pt);
        Vec3 look = player.getViewVector(pt);
        Vec3 right = look.cross(new Vec3(0.0D, 1.0D, 0.0D)).normalize();
        return eye.add(look.scale(0.5D)).add(right.scale(0.25D)).add(0.0D, -0.3D, 0.0D);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        tick++;
        rampO = ramp;
        zoomO = zoom;
        if (player == null || mc.level == null) {
            ramp = 0.0F;
            rampO = 0.0F;
            FlashlightLight.clear();
            return;
        }
        ItemStack held = heldStack(player);
        boolean on = !held.isEmpty();
        if (on) {
            chargeFraction = FlashlightItem.chargeFraction(held);
            zoom += (FlashlightItem.zoomOf(held) - zoom) * 0.5F;
        }
        ramp = on ? 1.0F : 0.0F;
        rampO = ramp;
        FlashlightLight.tick(mc, player, intensity(1.0F));
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        ramp = 0.0F;
        rampO = 0.0F;
        FlashlightLight.clear();
    }
}