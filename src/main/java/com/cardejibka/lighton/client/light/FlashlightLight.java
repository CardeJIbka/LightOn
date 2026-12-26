package com.cardejibka.lighton.client.light;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public final class FlashlightLight {
    private static final int MAX_LEVEL = 9;
    private static final double RANGE = 20.0D;
    private static final float NEAR_FILL = 2.5F;

    private static final float[][] RAYS;

    static {
        RAYS = new float[1 + 6 + 8][];
        int n = 0;
        RAYS[n++] = new float[]{0.0F, 0.0F, 1.0F};
        for (int i = 0; i < 6; i++) {
            double a = i * Math.PI * 2.0D / 6.0D;
            RAYS[n++] = new float[]{(float) (Math.cos(a) * 0.10D), (float) (Math.sin(a) * 0.10D), 0.90F};
        }
        for (int i = 0; i < 8; i++) {
            double a = (i + 0.5D) * Math.PI * 2.0D / 8.0D;
            RAYS[n++] = new float[]{(float) (Math.cos(a) * 0.24D), (float) (Math.sin(a) * 0.24D), 0.55F};
        }
    }

    private static final Map<BlockPos, Float> smooth = new HashMap<>();
    private static int counter;

    private FlashlightLight() {
    }

    public static void clear() {
        DynamicLight.clear("flashlight", net.minecraft.client.Minecraft.getInstance().level);
        smooth.clear();
    }

    public static void tick(Minecraft mc, Player player, float intensity) {
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        if (com.cardejibka.lighton.client.engine.LightEngine.active()) {
            clear();
            return;
        }
        if ((counter++ & 1) != 0) {
            return;
        }
        if (intensity < 0.03F && smooth.isEmpty()) {
            return;
        }

        Map<BlockPos, Float> targets = new HashMap<>();
        if (intensity >= 0.03F) {
            Vec3 origin = player.getEyePosition();
            Vec3 look = player.getLookAngle();
            Vec3 up = Math.abs(look.y) > 0.95D ? new Vec3(1.0D, 0.0D, 0.0D) : new Vec3(0.0D, 1.0D, 0.0D);
            Vec3 e1 = look.cross(up).normalize();
            Vec3 e2 = look.cross(e1);

            for (float[] ray : RAYS) {
                Vec3 dir = look.add(e1.scale(ray[0])).add(e2.scale(ray[1])).normalize();
                BlockHitResult hit = level.clip(new ClipContext(origin, origin.add(dir.scale(RANGE)),
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
                if (hit.getType() == HitResult.Type.MISS) {
                    continue;
                }
                Vec3 loc = hit.getLocation();
                double dist = origin.distanceTo(loc);
                var normal = hit.getDirection().getNormal();
                double incidence = Mth.clamp(-(dir.x * normal.getX() + dir.y * normal.getY() + dir.z * normal.getZ()),
                        0.25D, 1.0D);
                double falloff = 1.0D / (1.0D + (dist / 7.0D) * (dist / 7.0D));
                float value = (float) (MAX_LEVEL * intensity * ray[2] * incidence * falloff);
                if (value < 0.4F) {
                    continue;
                }
                BlockPos cell = BlockPos.containing(loc.subtract(dir.scale(0.1D)));
                targets.merge(cell, value, Math::max);
            }

            float fill = NEAR_FILL * intensity;
            if (fill >= 0.4F) {
                targets.merge(BlockPos.containing(origin.add(look.scale(1.1D))), fill, Math::max);
            }
        }

        Map<BlockPos, Integer> cells = new HashMap<>();
        Set<BlockPos> keys = new HashSet<>(smooth.keySet());
        keys.addAll(targets.keySet());
        for (BlockPos key : keys) {
            float current = smooth.getOrDefault(key, 0.0F);
            float target = targets.getOrDefault(key, 0.0F);
            current += (target - current) * (target > current ? 0.7F : 0.35F);
            if (current < 0.55F && target <= 0.0F) {
                smooth.remove(key);
                continue;
            }
            smooth.put(key, current);
            int levelValue = Math.round(current);
            if (levelValue >= 1) {
                cells.put(key, levelValue);
            }
        }
        DynamicLight.apply("flashlight", level, cells);
    }
}