package com.cardejibka.lighton.client.particle;

import com.cardejibka.lighton.client.LighterAnchor;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

public class ArcParticle extends Particle {
    public static final float SIZE_BOOST = 1.4F;

    private static final int TRAIL = 4;
    private static final double GRAVITY = 0.0016D;
    private static final double FRICTION = 0.86D;

    private static final float CORE_HALF = 0.0008F;
    private static final float GLOW_HALF = 0.0034F;
    private static final float FLASH_SIZE = 0.010F;

    private static final float MIN_CORE_PX = 0.25F;

    private static final List<ArcParticle> ACTIVE = new ArrayList<>();

    private final Vec3[] trail = new Vec3[TRAIL];
    private int trailLen;
    private final double kick;
    private final double gravity;

    protected ArcParticle(ClientLevel level, double x, double y, double z,
                          double xd, double yd, double zd) {
        super(level, x, y, z);
        this.xd = xd;
        this.yd = yd;
        this.zd = zd;
        this.hasPhysics = false;
        this.lifetime = 5 + random.nextInt(5);
        this.kick = Math.sqrt(xd * xd + yd * yd + zd * zd) * 0.7D;
        this.gravity = GRAVITY * LighterAnchor.sizeScale() * SIZE_BOOST;
        ACTIVE.add(this);
    }

    @Override
    public void remove() {
        super.remove();
        ACTIVE.remove(this);
    }

    @Override
    public void tick() {
        this.xo = x;
        this.yo = y;
        this.zo = z;

        for (int i = TRAIL - 1; i > 0; i--) {
            trail[i] = trail[i - 1];
        }
        trail[0] = new Vec3(x, y, z);
        trailLen = Math.min(trailLen + 1, TRAIL);

        if (this.age++ >= this.lifetime) {
            this.remove();
            return;
        }

        if (random.nextInt(2) == 0) {
            xd += (random.nextDouble() - 0.5D) * 2.0D * kick;
            yd += (random.nextDouble() - 0.5D) * 2.0D * kick;
            zd += (random.nextDouble() - 0.5D) * 2.0D * kick;
        }
        yd -= gravity;
        xd *= FRICTION;
        yd *= FRICTION;
        zd *= FRICTION;
        this.setPos(x + xd, y + yd, z + zd);
    }

    @Override
    public void render(VertexConsumer buf, Camera camera, float pt) {
    }

    @Override
    public ParticleRenderType getRenderType() {
        return ParticleRenderType.NO_RENDER;
    }

    public static void renderOverlay(GuiGraphics gg, float pt) {
        if (ACTIVE.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !mc.options.getCameraType().isFirstPerson()) {
            return;
        }
        Camera camera = mc.gameRenderer.getMainCamera();
        Matrix4f bob = LighterAnchor.worldBob(pt);
        float gw = gg.guiWidth();
        float gh = gg.guiHeight();

        BufferBuilder buf = LighterFx.beginOverlay();
        for (ArcParticle p : ACTIVE) {
            p.draw(buf, camera, bob, gw, gh, pt);
        }
        LighterFx.endOverlay(buf);
    }

    private void draw(VertexConsumer buf, Camera camera, Matrix4f bob, float gw, float gh, float pt) {
        Vec3 cam = camera.getPosition();
        float lifeT = Mth.clamp((age + pt) / lifetime, 0.0F, 1.0F);
        float fade = (float) Math.pow(1.0F - lifeT, 1.4D);
        if (fade < 0.01F) {
            return;
        }

        int n = trailLen + 1;
        float[][] pts = new float[n][];
        pts[0] = LighterAnchor.worldToGui(camera, bob,
                Mth.lerp(pt, xo, x) - cam.x, Mth.lerp(pt, yo, y) - cam.y, Mth.lerp(pt, zo, z) - cam.z, gw, gh);
        for (int k = 0; k < trailLen; k++) {
            pts[k + 1] = LighterAnchor.worldToGui(camera, bob,
                    trail[k].x - cam.x, trail[k].y - cam.y, trail[k].z - cam.z, gw, gh);
        }
        for (float[] p : pts) {
            if (p == null) {
                return;
            }
        }

        float cr = 1.0F;
        float cg = Mth.lerp(lifeT, 0.97F, 0.72F);
        float cb = Mth.lerp(lifeT, 0.88F, 0.40F);
        float gr = 1.0F;
        float gg = Mth.lerp(lifeT, 0.62F, 0.35F);
        float gb = 0.12F;

        for (int k = 0; k < n - 1; k++) {
            float f0 = 1.0F - k / (float) n;
            float f1 = 1.0F - (k + 1) / (float) n;
            float scale = pts[k][2] * SIZE_BOOST;
            LighterFx.segment2d(buf, pts[k][0], pts[k][1], pts[k + 1][0], pts[k + 1][1],
                    GLOW_HALF * scale, gr, gg, gb, 0.30F * fade * f0, 0.30F * fade * f1, false);
            LighterFx.segment2d(buf, pts[k][0], pts[k][1], pts[k + 1][0], pts[k + 1][1],
                    Math.max(CORE_HALF * scale, MIN_CORE_PX), cr, cg, cb, fade * f0, fade * f1, true);
        }

        if (age <= 1) {
            float fl = 1.0F - (age + pt) / 2.0F;
            if (fl > 0.0F) {
                LighterFx.glow2d(buf, pts[0][0], pts[0][1], FLASH_SIZE * pts[0][2] * SIZE_BOOST,
                        1.0F, 0.85F, 0.55F, 0.55F * fl);
            }
        }
    }

    public static class Provider implements ParticleProvider<SimpleParticleType> {
        @Override
        public Particle createParticle(SimpleParticleType type, ClientLevel level,
                                       double x, double y, double z,
                                       double xSpeed, double ySpeed, double zSpeed) {
            return new ArcParticle(level, x, y, z, xSpeed, ySpeed, zSpeed);
        }
    }
}