package com.cardejibka.lighton.client.particle;

import com.cardejibka.lighton.client.CameraMotion;
import com.cardejibka.lighton.client.LighterAnchor;
import com.cardejibka.lighton.client.LighterClient;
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
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

public class LighterFlameParticle extends Particle {
    private static final float HEIGHT = 0.075F;
    private static final float WIDTH = 0.030F;
    private static final int DIE_TICKS = 3;

    private static final float SIZE_BOOST = 1.9F;

    private static LighterFlameParticle current;

    private final float ph1, ph2, ph3, ph4, ph5, ph6;
    private float gust, gustO, gustTarget;
    private float lean, leanO;
    private float chargeScale, chargeScaleO;
    private boolean dying;
    private int dieAge;

    protected LighterFlameParticle(ClientLevel level, double x, double y, double z) {
        super(level, x, y, z);
        this.lifetime = Integer.MAX_VALUE;
        this.hasPhysics = false;
        float tau = (float) (Math.PI * 2.0D);
        this.ph1 = random.nextFloat() * tau;
        this.ph2 = random.nextFloat() * tau;
        this.ph3 = random.nextFloat() * tau;
        this.ph4 = random.nextFloat() * tau;
        this.ph5 = random.nextFloat() * tau;
        this.ph6 = random.nextFloat() * tau;
        Player owner = Minecraft.getInstance().player;
        this.chargeScale = owner == null ? 1.0F : LighterClient.flameScale(owner);
        this.chargeScaleO = chargeScale;
        current = this;
    }

    public static boolean aliveNow() {
        return current != null && current.isAlive() && !current.dying;
    }

    public static void snuffCurrent() {
        if (current != null && current.isAlive()) {
            current.snuff();
        }
    }

    private void snuff() {
        if (!dying) {
            dying = true;
            dieAge = 0;
        }
    }

    @Override
    public void remove() {
        super.remove();
        if (current == this) {
            current = null;
        }
    }

    @Override
    public void tick() {
        this.xo = x;
        this.yo = y;
        this.zo = z;
        this.age++;
        this.leanO = lean;
        this.gustO = gust;

        Player player = Minecraft.getInstance().player;
        if (player == null || !LighterClient.holdingLighter(player)) {
            remove();
            return;
        }

        if (dying) {
            if (++dieAge >= DIE_TICKS) {
                remove();
                return;
            }
        } else if (!LighterClient.isLit(player)) {
            snuff();
        }

        this.chargeScaleO = chargeScale;
        chargeScale += (LighterClient.flameScale(player) - chargeScale) * 0.25F;

        float target = Mth.clamp(-CameraMotion.yawDelta() / 25.0F, -1.8F, 1.8F);
        lean += (target - lean) * 0.6F;

        if (random.nextInt(3) == 0) {
            gustTarget = random.nextFloat();
        }
        gust += (gustTarget - gust) * 0.35F;

        Vec3 tip = LighterAnchor.position();
        this.setPos(tip.x, tip.y, tip.z);
    }

    @Override
    public void render(VertexConsumer buf, Camera camera, float pt) {
    }

    @Override
    public ParticleRenderType getRenderType() {
        return ParticleRenderType.NO_RENDER;
    }

    public static void renderOverlay(GuiGraphics gg, float pt) {
        LighterFlameParticle p = current;
        if (p != null && p.isAlive()) {
            p.drawOverlay(gg, pt);
        }
    }

    private void drawOverlay(GuiGraphics gg, float pt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !mc.options.getCameraType().isFirstPerson()) {
            return;
        }

        double[] ndc = LighterAnchor.handNdc(pt);
        if (ndc == null) {
            return;
        }
        float gw = gg.guiWidth();
        float gh = gg.guiHeight();
        float bx = (float) ((ndc[0] * 0.5D + 0.5D) * gw);
        float by = (float) ((0.5D - ndc[1] * 0.5D) * gh);
        float ppb = (float) LighterAnchor.pixelsPerBlock(gh);

        float s = age + pt;

        float fl = 1.0F
                + 0.09F * Mth.sin(s * 0.85F + ph1)
                + 0.06F * Mth.sin(s * 1.45F + ph2)
                + 0.04F * Mth.sin(s * 2.30F + ph3);
        float g = Mth.lerp(pt, gustO, gust);

        float grow = Mth.clamp(s / 4.0F, 0.0F, 1.0F);
        grow = 1.0F - (1.0F - grow) * (1.0F - grow) * (1.0F - grow);
        float flare = 1.0F + 0.4F * Math.max(0.0F, 1.0F - s / 10.0F);
        float die = dying ? Mth.clamp((dieAge + pt) / DIE_TICKS, 0.0F, 1.0F) : 0.0F;
        float fadeIn = Mth.clamp(s / 2.5F, 0.0F, 1.0F);
        float alpha = fadeIn * (1.0F - die) * (1.0F - die);

        float sc = SIZE_BOOST * Mth.lerp(pt, chargeScaleO, chargeScale) * ppb;
        float h = HEIGHT * sc * fl * (1.0F + 0.12F * g) * grow * flare * (1.0F + 0.35F * die);
        float w = WIDTH * sc * (1.0F + 0.06F * Mth.sin(s * 1.9F + ph4)) * (1.0F - 0.08F * g) * grow * (1.0F - 0.7F * die);
        if (h < 0.05F || w < 0.05F || alpha < 0.01F) {
            return;
        }

        float sway = 0.10F * Mth.sin(s * 0.70F + ph4)
                + 0.06F * Mth.sin(s * 1.70F + ph5)
                + 0.10F * (g - 0.5F) * Mth.sin(s * 3.10F + ph6);
        float ln = Mth.lerp(pt, leanO, lean);
        float bend = (sway + ln * 0.6F) * h * (1.0F + 1.5F * die);

        BufferBuilder buf = LighterFx.beginOverlay();

        float cx = bx + bend * 0.3F;
        float cy = by - h * 0.4F;
        float glowPulse = 0.9F + 0.2F * fl;
        LighterFx.glow2d(buf, cx, cy, h * 3.0F, 1.0F, 0.45F, 0.10F, 0.10F * alpha * glowPulse);
        LighterFx.glow2d(buf, cx, cy, h * 1.5F, 1.0F, 0.55F, 0.15F, 0.26F * alpha * glowPulse);

        LighterFx.flameStrip2d(buf, bx, by, w, h, bend,
                1.0F, 0.38F, 0.04F, 0.80F * alpha);
        LighterFx.flameStrip2d(buf, bx, by, w * 0.72F, h * 0.82F, bend * 0.85F,
                1.0F, 0.70F, 0.16F, 0.85F * alpha);
        LighterFx.flameStrip2d(buf, bx, by, w * 0.42F, h * 0.52F, bend * 0.55F,
                1.0F, 0.95F, 0.72F, 0.90F * alpha);
        LighterFx.flameStrip2d(buf, bx, by, w * 0.52F, h * 0.28F, bend * 0.10F,
                0.22F, 0.42F, 1.00F, 0.75F * alpha);

        LighterFx.endOverlay(buf);
    }

    public static class Provider implements ParticleProvider<SimpleParticleType> {
        @Override
        public Particle createParticle(SimpleParticleType type, ClientLevel level,
                                       double x, double y, double z,
                                       double xSpeed, double ySpeed, double zSpeed) {
            return new LighterFlameParticle(level, x, y, z);
        }
    }
}