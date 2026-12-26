package com.cardejibka.lighton.client.engine;

import com.cardejibka.lighton.LightConfig;
import com.cardejibka.lighton.client.FlashlightClient;
import com.cardejibka.lighton.item.FlashlightItem;
import com.cardejibka.lighton.item.LighterItem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

final class SceneLights {
    static final int MAX_LIGHTS = 64;
    private static final int MAX_MOVING = 16;
    // uColor.a: у установленного света -fade, у остальных источников свои метки.
    private static final float MOVING = -2.0F, HELD = -3.0F;
    static final int MAX_BODIES = 16;

    final float[] pos = new float[MAX_LIGHTS * 4];
    final float[] color = new float[MAX_LIGHTS * 4];
    final float[] dir = new float[MAX_LIGHTS * 4];
    final float[] bodyA = new float[MAX_BODIES * 4];
    final float[] bodyB = new float[MAX_BODIES * 4];
    static final int MAX_BOXES = 96;
    final float[] sphere = new float[MAX_BODIES * 4];
    final float[] range = new float[MAX_BODIES * 3];
    final float[] box = new float[MAX_BOXES * 12];
    private static final InteractionHand[] HANDS = InteractionHand.values();
    private final List<Source> sources = new ArrayList<>();
    private final List<StaticLights.Emitter> seen = new ArrayList<>();
    final MobShadows.Mesh[] meshes = new MobShadows.Mesh[MAX_BODIES];
    int spot = -1, point = -1;
    int lightCount;
    int bodyCount;
    final List<BounceLight.Seed> seeds = new ArrayList<>();

    private record Source(Vec3 at, float range, float r, float g, float b, float zoom, Vec3 dir, LivingEntity owner) {
    }

    void reset() {
        lightCount = bodyCount = 0;
        java.util.Arrays.fill(meshes, null);
        seeds.clear();
        sources.clear();
        seen.clear();
    }

    void collect(ClientLevel level, Camera camera, float pt, List<StaticLights.Emitter> emitters) {
        Minecraft mc = Minecraft.getInstance();
        Vec3 cam = camera.getPosition();
        double time = level.getGameTime() + (double) pt;
        sources.clear();
        boolean vanilla = LightConfig.vanillaLights();

        for (Player player : level.players()) {
            if (player.isSpectator() || player.distanceToSqr(cam) > 48 * 48) {
                continue;
            }
            for (InteractionHand hand : HANDS) {
                ItemStack stack = player.getItemInHand(hand);
                boolean flashlight = stack.getItem() instanceof FlashlightItem && FlashlightItem.isOn(stack);
                boolean lighter = stack.getItem() instanceof LighterItem && LighterItem.isLit(stack);
                LightColors.Glow held = vanilla && !flashlight && !lighter ? LightColors.of(stack) : null;
                if (!flashlight && !lighter && held == null) continue;
                HumanoidArm arm = hand == InteractionHand.MAIN_HAND ? player.getMainArm() : player.getMainArm().getOpposite();
                double side = arm == HumanoidArm.LEFT ? -1.0D : 1.0D;
                boolean firstPerson = player == mc.player && mc.options.getCameraType().isFirstPerson();
                Vec3 eye = firstPerson ? cam : player.getEyePosition(pt);
                Vec3 look = player.getViewVector(pt);
                float yaw = player.getViewYRot(pt) * Mth.DEG_TO_RAD;
                Vec3 right = new Vec3(-Mth.cos(yaw), 0.0D, -Mth.sin(yaw));

                if (flashlight) {
                    float k = player == mc.player ? FlashlightClient.intensity(pt)
                            : (FlashlightItem.chargeFraction(stack) < 0.12F ? flicker(time, player.getId(), 0.5F) : 1.0F);
                    Vec3 from = safe(level, player, eye, eye.add(right.scale(0.30D * side))
                            .add(0, -0.28D, 0).add(look.scale(0.20D)));
                    Vec3 aim = eye.add(look.scale(10.0D)).subtract(from).normalize();
                    float zoom = FlashlightClient.zoom(player, stack, pt);
                    float power = k * (float) Math.pow(zoom, -1.2D);
                    sources.add(new Source(from, 26.0F * (float) Math.pow(zoom, -0.4D),
                            1.00F * power, 0.93F * power, 0.80F * power, zoom, aim, player));
                    continue;
                }

                if (lighter) {
                    float k = flicker(time, player.getId() * 7 + hand.ordinal(), 0.22F);
                    k *= 0.55F + 0.45F * LighterItem.chargeFraction(stack);
                    Vec3 from = eye.add(right.scale(0.28D * side)).add(look.scale(0.45D)).add(0, -0.18D, 0);
                    from = safe(level, player, eye, from);
                    float power = 1.25F * k;
                    sources.add(new Source(from, 8.0F,
                            power, 0.56F * power, 0.20F * power, 0.0F, Vec3.ZERO, player));
                } else if (held != null) {
                    // Обе руки игрока учитываются даже без него в выборке сущностей мира.
                    Vec3 from = eye.add(right.scale(0.32D * side)).add(look.scale(0.55D)).add(0, -0.35D, 0);
                    addLamp(sources, held, safe(level, player, eye, from), time,
                            player.getId() * 7 + hand.ordinal(), HELD, Vec3.ZERO, player);
                }
            }
        }

        if (vanilla) {
            vanillaMoving(level, cam, pt, time, sources);
        }
        seeds.clear();
        for (Source s : sources) {
            if (s.zoom <= 0.0F) {
                seeds.add(new BounceLight.Seed(s.at, s.r, s.g, s.b));
            }
        }
        if (vanilla) {
            for (StaticLights.Emitter e : emitters) {
                LightColors.Glow g = e.glow();
                seeds.add(new BounceLight.Seed(e.at(), g.r() * g.power(), g.g() * g.power(), g.b() * g.power()));
            }
        }
        // Даже в куче выпавших предметов сохраняем источники в руках игрока.
        sources.sort(Comparator.comparingDouble(s -> s.owner == mc.player && s.zoom != MOVING
                ? -1.0D : s.at.distanceToSqr(cam)));
        if (sources.size() > MAX_MOVING) {
            sources.subList(MAX_MOVING, sources.size()).clear();
        }
        if (vanilla) {
            placed(level, camera, time, emitters, MAX_LIGHTS - sources.size(), sources);
        }
        lightCount = sources.size();
        java.util.Arrays.fill(meshes, null);
        spot = point = -1;
        int heldPoint = -1;
        for (int i = 0; i < lightCount; i++) {
            Source s = sources.get(i);
            if (s.owner != mc.player) continue;
            if (spot < 0 && s.zoom > 0) spot = i;
            if (point < 0 && s.zoom == 0) point = i;
            if (heldPoint < 0 && s.zoom == HELD) heldPoint = i;
        }
        // Используем свободную карту теней зажигалки. Вторую карту не создаём.
        if (point < 0) point = heldPoint;
        bodyCount = 0;
        if (lightCount == 0) {
            return;
        }

        List<LivingEntity> bodies = level.getEntitiesOfClass(LivingEntity.class,
                new AABB(cam, cam).inflate(24.0D), e -> !e.isInvisible() && !e.isSpectator());
        bodies.sort(Comparator.comparingDouble(e -> e.distanceToSqr(cam)));
        bodyCount = Math.min(bodies.size(), MAX_BODIES);
        boolean onlyMapped = lightCount == (spot >= 0 ? 1 : 0) + (point >= 0 ? 1 : 0);
        int boxes = 0;
        for (int i = 0; i < bodyCount; i++) {
            LivingEntity e = bodies.get(i);
            Vec3 feet = e.getPosition(pt).subtract(cam);
            float r = e.getBbWidth() * 0.45F;
            float top = Math.max(r, e.getBbHeight() - r);
            put(bodyA, i, (float) feet.x, (float) feet.y + r, (float) feet.z, r);
            boolean moving = e != mc.player && (e.getX() != e.xo || e.getY() != e.yo || e.getZ() != e.zo
                    || e.walkAnimation.speed() > 0.01F);
            put(bodyB, i, (float) feet.x, (float) feet.y + top, (float) feet.z, moving ? 1.0F : 0.0F);

            int first = boxes;
            float reach = 0.0F;
            float mid = e.getBbHeight() * 0.5F;
            if (boxes >= MAX_BOXES) {
                bodyCount = i;
                break;
            }
            meshes[i] = MobShadows.mesh(e);
            if (onlyMapped && (e == mc.player || (meshes[i] != null && meshes[i].textured()))) {
                // У этого моба нет источников, которым понадобятся упрощённые формы.
                range[i * 3] = range[i * 3 + 1] = range[i * 3 + 2] = 0.0F;
                put(sphere, i, 0, 0, 0, 0);
                continue;
            }
            for (float[] b : EntityShapes.of(e, pt, meshes[i], feet)) {
                if (boxes >= MAX_BOXES) {
                    break;
                }
                float cx = (float) feet.x + b[0], cy = (float) feet.y + b[1], cz = (float) feet.z + b[2];
                for (int axis = 0; axis < 3; axis++) {
                    int o = 3 + axis * 4;
                    float inv = 1.0F / b[o + 3];
                    float x = b[o] * inv, y = b[o + 1] * inv, z = b[o + 2] * inv;
                    put(this.box, boxes * 3 + axis, x, y, z, -(x * cx + y * cy + z * cz));
                }
                double far = Math.sqrt(b[0] * b[0] + (b[1] - mid) * (b[1] - mid) + b[2] * b[2])
                        + Math.sqrt(b[6] * b[6] + b[10] * b[10] + b[14] * b[14]);
                reach = Math.max(reach, (float) far);
                boxes++;
            }
            put(sphere, i, (float) feet.x, (float) feet.y + mid, (float) feet.z, reach + 0.15F);
            range[i * 3] = first;
            range[i * 3 + 1] = boxes - first;
            range[i * 3 + 2] = (float) feet.y;
        }

        for (int i = 0; i < lightCount; i++) {
            Source s = sources.get(i);
            Vec3 at = s.at.subtract(cam);
            int owner = s.owner == null ? -1 : bodies.indexOf(s.owner);
            put(pos, i, (float) at.x, (float) at.y, (float) at.z, s.range);
            put(color, i, s.r, s.g, s.b, s.zoom);
            put(dir, i, (float) s.dir.x, (float) s.dir.y, (float) s.dir.z, owner < bodyCount ? owner : -1);
        }
    }

    private static void vanillaMoving(ClientLevel level, Vec3 cam, float pt, double time, List<Source> out) {
        AABB near = new AABB(cam, cam).inflate(32.0D);
        for (Entity e : level.getEntitiesOfClass(Entity.class, near, x -> !x.isSpectator())) {
            if (e instanceof ItemEntity item) {
                LightColors.Glow glow = LightColors.of(item.getItem());
                if (glow != null) {
                    addLamp(out, glow, e.getPosition(pt).add(0, 0.35D, 0), time, e.getId(), MOVING, Vec3.ZERO, null);
                }
                continue;
            }
            LivingEntity living = e instanceof LivingEntity l ? l : null;
            if (living != null && !(living instanceof Player)) {
                for (InteractionHand hand : HANDS) {
                    LightColors.Glow glow = LightColors.of(living.getItemInHand(hand));
                    if (glow == null) continue;
                    HumanoidArm arm = hand == InteractionHand.MAIN_HAND ? living.getMainArm() : living.getMainArm().getOpposite();
                    double side = arm == HumanoidArm.LEFT ? -1.0D : 1.0D;
                    float yaw = living.getViewYRot(pt) * Mth.DEG_TO_RAD;
                    Vec3 right = new Vec3(-Mth.cos(yaw), 0.0D, -Mth.sin(yaw));
                    Vec3 from = e.getEyePosition(pt).add(right.scale(0.32D * side))
                            .add(e.getViewVector(pt).scale(0.45D)).add(0, -0.35D, 0);
                    addLamp(out, glow, from, time, e.getId() * 7 + hand.ordinal(), MOVING, Vec3.ZERO, living);
                }
            }
            if (e.isOnFire() || e instanceof Blaze) {
                addLamp(out, LightColors.FIRE, e.getPosition(pt).add(0, e.getBbHeight() * 0.6D, 0),
                        time, e.getId(), MOVING, Vec3.ZERO, living);
            }
        }
    }

    private static void addLamp(List<Source> out, LightColors.Glow glow, Vec3 at, double time, int seed,
                                float type, Vec3 cell, LivingEntity owner) {
        float fade = type == HELD || type == MOVING ? 1.0F : -type;
        float k = fade * glow.power() * (glow.flicker() > 0.0F ? flicker(time, seed, glow.flicker()) : 1.0F);
        out.add(new Source(at, glow.range(), glow.r() * k, glow.g() * k, glow.b() * k, type, cell, owner));
    }

    private void placed(ClientLevel level, Camera camera, double time, List<StaticLights.Emitter> emitters,
                               int room, List<Source> out) {
        Vec3 cam = camera.getPosition();
        Vec3 look = new Vec3(camera.getLookVector());
        seen.clear();
        for (StaticLights.Emitter e : emitters) {
            Vec3 rel = e.at().subtract(cam);
            if (rel.lengthSqr() > 114 * 114 || rel.dot(look) < -e.glow().range()) {
                continue;
            }
            var state = level.getBlockState(e.pos());
            if (state.getBlock() == e.block() && state.getLightEmission(level, e.pos()) >= StaticLights.MIN_EMISSION) {
                seen.add(e);
            }
        }
        seen.sort(Comparator.comparingDouble(e -> e.at().distanceToSqr(cam)));
        double limit = seen.size() > room ? seen.get(room).at().distanceTo(cam) : 1000.0D;
        for (int i = 0; i < Math.min(room, seen.size()); i++) {
            StaticLights.Emitter e = seen.get(i);
            double dist = e.at().distanceTo(cam);
            float fade = (float) Mth.clamp(Math.min((limit - dist) / 8.0D, (112.0D - dist) / 32.0D), 0.0D, 1.0D);
            if (fade <= 0.01F) {
                continue;
            }
            Vec3 cell = Vec3.atCenterOf(e.pos()).subtract(cam);
            addLamp(out, e.glow(), e.at(), time, e.pos().hashCode(), -fade, cell, null);
        }
    }

    private static void put(float[] a, int i, float x, float y, float z, float w) {
        a[i * 4] = x;
        a[i * 4 + 1] = y;
        a[i * 4 + 2] = z;
        a[i * 4 + 3] = w;
    }

    private static boolean free(ClientLevel level, Player player, Vec3 at) {
        return !level.getBlockCollisions(player, new AABB(at, at).inflate(0.12D)).iterator().hasNext();
    }

    private static Vec3 safe(ClientLevel level, Player player, Vec3 eye, Vec3 target) {
        // Конец отрезка может оказаться уже за тонкой дверью или стеклянной панелью.
        var hit = level.clip(new ClipContext(eye, target, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (hit.getType() != HitResult.Type.MISS) {
            double t = eye.distanceTo(hit.getLocation()) / Math.max(eye.distanceTo(target), 1.0e-6D);
            target = eye.lerp(target, Math.max(0.0D, t - 0.001D));
        }
        double low = 0.0D;
        double high = 1.0D;
        if (free(level, player, target)) {
            return target;
        }
        for (int i = 0; i < 8; i++) {
            double mid = (low + high) * 0.5D;
            if (free(level, player, eye.lerp(target, mid))) {
                low = mid;
            } else {
                high = mid;
            }
        }
        return eye.lerp(target, low);
    }

    private static float flicker(double time, int seed, float amount) {
        double t = time + (seed & 1023);
        double n = Math.sin(t * 0.71D) * Math.sin(t * 0.29D + 1.3D) + 0.5D * Math.sin(t * 1.93D + 0.4D);
        return Mth.clamp((float) (1.0D + n * amount * 0.7D), 0.4F, 1.3F);
    }
}
