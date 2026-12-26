package com.cardejibka.lighton.client.engine;

import com.cardejibka.lighton.LightOn;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@EventBusSubscriber(modid = LightOn.MODID, value = Dist.CLIENT)
public final class EntityShapes {
    private static final int PER_ENTITY = 12;

    private record Shape(List<float[]> boxes, long time) {
    }

    private static final Map<Integer, Shape> SEEN = new HashMap<>();
    static boolean world;

    private EntityShapes() {
    }

    @SubscribeEvent
    public static void onStage(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY ||
                event.getStage() == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS) {
            MobShadows.begin();
            world = LightEngine.needsShadows();
        } else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            world = false;
        } else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            // LightEngine уже закончил проход с HIGHEST.
            world = false;
            MobShadows.begin();
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        reset();
    }

    static void reset() {
        SEEN.clear();
        MobShadows.begin();
        world = false;
    }

    static List<float[]> of(LivingEntity e, float pt, MobShadows.Mesh mesh, Vec3 origin) {
        Minecraft mc = Minecraft.getInstance();
        boolean self = e == mc.player && mc.options.getCameraType().isFirstPerson();
        if (!self && mesh != null) {
            List<float[]> boxes = boxes(mesh.data, Math.min(4096, mesh.count),
                    new Vector3f((float) origin.x, (float) origin.y, (float) origin.z));
            if (!boxes.isEmpty()) {
                if (SEEN.size() > 256) SEEN.clear();
                SEEN.put(e.getId(), new Shape(boxes, e.level().getGameTime()));
                return boxes;
            }
        }
        Shape shape = SEEN.get(e.getId());
        if (!self && shape != null && e.level().getGameTime() - shape.time() < 5) {
            return shape.boxes();
        }
        return simple(e, pt);
    }

    private static List<float[]> boxes(float[] v, int count, Vector3f origin) {
        List<float[]> out = new ArrayList<>();
        int step = count % 24 == 0 ? 24 : count;
        for (int start = 0; step > 0 && start + step <= count; start += step) {
            Vector3f u = new Vector3f(), w = new Vector3f();
            float best = 0.0F;
            for (int f = 0; f < 6 && start + f * 4 + 3 < count; f++) {
                Vector3f a = point(v, start + f * 4);
                Vector3f e1 = point(v, start + f * 4 + 1).sub(a);
                Vector3f e2 = point(v, start + f * 4 + 3).sub(a);
                float area = new Vector3f(e1).cross(e2).lengthSquared();
                if (area > best) {
                    best = area;
                    u.set(e1);
                    w.set(e2);
                }
            }
            if (best < 1e-10F) {
                continue;
            }
            u.normalize();
            w.sub(new Vector3f(u).mul(w.dot(u))).normalize();
            Vector3f[] axes = {u, w, new Vector3f(u).cross(w)};
            float[] b = new float[15];
            Vector3f center = new Vector3f();
            for (int k = 0; k < 3; k++) {
                float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
                for (int i = start; i < start + step; i++) {
                    int j = i * 5;
                    float d = v[j] * axes[k].x + v[j + 1] * axes[k].y + v[j + 2] * axes[k].z;
                    min = Math.min(min, d);
                    max = Math.max(max, d);
                }
                center.add(new Vector3f(axes[k]).mul((min + max) * 0.5F));
                int o = 3 + k * 4;
                b[o] = axes[k].x;
                b[o + 1] = axes[k].y;
                b[o + 2] = axes[k].z;
                b[o + 3] = Math.max(0.025F, (max - min) * 0.5F);
            }
            center.sub(origin);
            b[0] = center.x;
            b[1] = center.y;
            b[2] = center.z;
            add(out, b);
        }
        out.sort(Comparator.comparingDouble(b -> -volume(b)));
        return out.size() > PER_ENTITY ? new ArrayList<>(out.subList(0, PER_ENTITY)) : out;
    }

    private static void add(List<float[]> out, float[] box) {
        for (int i = 0; i < out.size(); i++) {
            float[] other = out.get(i);
            float dx = other[0] - box[0], dy = other[1] - box[1], dz = other[2] - box[2];
            if (dx * dx + dy * dy + dz * dz < 0.03F * 0.03F) {
                if (volume(box) > volume(other)) {
                    out.set(i, box);
                }
                return;
            }
        }
        out.add(box);
    }

    private static double volume(float[] b) {
        return (double) b[6] * b[10] * b[14];
    }

    private static Vector3f point(float[] v, int i) {
        return new Vector3f(v[i * 5], v[i * 5 + 1], v[i * 5 + 2]);
    }

    private static List<float[]> simple(LivingEntity e, float pt) {
        List<float[]> out = new ArrayList<>();
        float h = e.getBbHeight();
        float yaw = Mth.rotLerp(pt, e.yBodyRotO, e.yBodyRot) * Mth.DEG_TO_RAD;
        Vector3f right = new Vector3f(-Mth.cos(yaw), 0.0F, -Mth.sin(yaw));
        Vector3f front = new Vector3f(-Mth.sin(yaw), 0.0F, Mth.cos(yaw));
        if (!(e instanceof Player || e instanceof Zombie || e instanceof AbstractSkeleton)) {
            float half = e.getBbWidth() * 0.35F;
            out.add(part(right, front, 0.0F, h * 0.5F, 0.0F, half, h * 0.45F, half, 0.0F));
            return out;
        }
        float s = h / 1.8F;
        boolean self = e == Minecraft.getInstance().player;
        float armOut = self ? 0.21F : 0.34F;
        float armHalf = self ? 0.08F : 0.10F;
        float swing = Mth.cos(e.walkAnimation.position(pt) * 0.6662F) * Math.min(1.0F, e.walkAnimation.speed(pt))
                * (self ? 0.5F : 1.2F);
        out.add(part(right, front, 0.0F, 1.62F * s, 0.0F, 0.23F * s, 0.23F * s, 0.23F * s, 0.0F));
        out.add(part(right, front, 0.0F, 1.05F * s, 0.0F, 0.23F * s, 0.35F * s, 0.12F * s, 0.0F));
        for (int side = -1; side <= 1; side += 2) {
            float leg = swing * side;
            out.add(part(right, front, 0.11F * s * side, (0.70F - 0.35F * Mth.cos(leg)) * s, 0.35F * Mth.sin(leg) * s,
                    0.11F * s, 0.35F * s, 0.11F * s, leg));
            float arm = -swing * side;
            out.add(part(right, front, armOut * s * side, (1.33F - 0.30F * Mth.cos(arm)) * s, 0.30F * Mth.sin(arm) * s,
                    armHalf * s, 0.34F * s, armHalf * s, arm));
        }
        return out;
    }

    private static float[] part(Vector3f right, Vector3f front, float side, float y, float ahead,
                                float hw, float hh, float hd, float angle) {
        float c = Mth.cos(angle), s = Mth.sin(angle);
        Vector3f down = new Vector3f(front).mul(s).add(0.0F, -c, 0.0F);
        Vector3f depth = new Vector3f(front).mul(c).add(0.0F, s, 0.0F);
        Vector3f at = new Vector3f(right).mul(side).add(new Vector3f(front).mul(ahead)).add(0.0F, y, 0.0F);
        return new float[]{at.x, at.y, at.z,
                right.x, right.y, right.z, hw,
                down.x, down.y, down.z, hh,
                depth.x, depth.y, depth.z, hd};
    }
}
