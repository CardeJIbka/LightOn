package com.cardejibka.lighton.client.renderer;

import com.cardejibka.lighton.LightOn;
import com.cardejibka.lighton.client.FlashlightClient;
import com.cardejibka.lighton.client.particle.LighterFx;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

@EventBusSubscriber(modid = LightOn.MODID, value = Dist.CLIENT)
public final class FlashlightBeamRenderer {
    private static final int RINGS = 16;
    private static final int SEG = 16;
    private static final float U = 0.25F;
    private static final float V = 0.5F;

    private static final double MOTE_CELL = 1.1D;

    private FlashlightBeamRenderer() {
    }

    @SubscribeEvent
    public static void onRenderStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null) {
            return;
        }
        float pt = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        float intensity = FlashlightClient.intensity(pt);
        if (intensity < 0.02F) {
            return;
        }

        Camera camera = event.getCamera();
        Vec3 cam = camera.getPosition();
        boolean first = mc.options.getCameraType().isFirstPerson();
        Vec3 eye = first ? cam : player.getEyePosition(pt);
        Vec3 view = first ? new Vec3(camera.getLookVector()) : player.getViewVector(pt);
        Vec3 lens = FlashlightClient.lens(player, camera, pt);

        BlockHitResult aimHit = level.clip(new ClipContext(eye, eye.add(view.scale(FlashlightClient.RANGE)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        double aimDist = aimHit.getType() == HitResult.Type.MISS
                ? 12.0D : Mth.clamp(eye.distanceTo(aimHit.getLocation()), 2.5D, FlashlightClient.RANGE);
        Vec3 aim = eye.add(view.scale(aimDist));
        Vec3 d = aim.subtract(lens).normalize();

        BlockHitResult hit = level.clip(new ClipContext(lens, lens.add(d.scale(FlashlightClient.RANGE)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        boolean hitWall = hit.getType() != HitResult.Type.MISS;
        double length = hitWall ? lens.distanceTo(hit.getLocation()) : FlashlightClient.RANGE;
        if (length < 0.3D) {
            return;
        }

        Vec3 up = Math.abs(d.y) > 0.95D ? new Vec3(1.0D, 0.0D, 0.0D) : new Vec3(0.0D, 1.0D, 0.0D);
        Vec3 e1 = d.cross(up).normalize();
        Vec3 e2 = d.cross(e1);

        float time = player.tickCount + pt;
        float flicker = 0.94F + 0.06F * Mth.sin(time * 0.73F) * Mth.sin(time * 0.21F + 1.7F);
        float ambient = level.getMaxLocalRawBrightness(player.blockPosition()) / 15.0F;
        float vis = 0.25F + 0.75F * (1.0F - ambient);
        float tan = FlashlightClient.BEAM_TAN * FlashlightClient.zoom(player, FlashlightClient.heldStack(player), pt);

        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, LighterFx.texture().getId());
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        RenderSystem.depthMask(false);
        RenderSystem.enableDepthTest();
        RenderSystem.disableCull();

        BufferBuilder buf = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);

        boolean engine = com.cardejibka.lighton.client.engine.LightEngine.active();
        if (!engine) drawCone(buf, cam, lens, d, e1, e2, length, hitWall, tan, 0.22F * intensity * vis * flicker);
        drawMotes(buf, camera, lens, d, length, tan, time, intensity * (0.35F + 0.65F * vis));
        if (hitWall && !engine) {
            drawSpot(buf, cam, lens, d, e1, e2, length, hit, tan, intensity * flicker);
        }

        MeshData mesh = buf.build();
        if (mesh != null) {
            BufferUploader.drawWithShader(mesh);
        }

        RenderSystem.disableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
    }

    private static void drawCone(BufferBuilder buf, Vec3 cam, Vec3 lens, Vec3 d, Vec3 e1, Vec3 e2,
                                 double length, boolean hitWall, float tan, float base) {
        float[][] pos = new float[RINGS + 1][SEG * 3];
        float[][] alpha = new float[RINGS + 1][SEG];
        Vec3 camPos = cam;

        for (int i = 0; i <= RINGS; i++) {
            double frac = i / (double) RINGS;
            double s = length * Math.pow(frac, 1.5D);
            double r = 0.015D + s * tan;
            Vec3 c = lens.add(d.scale(s));

            double fadeIn = smooth((float) (s / 0.6D));
            double fadeOut = Math.pow(Math.max(0.0D, 1.0D - s / length), hitWall ? 0.8D : 1.0D);
            double dist = 1.0D / (1.0D + 0.12D * s);
            float axial = (float) (fadeIn * fadeOut * dist);

            for (int j = 0; j < SEG; j++) {
                double th = j * Math.PI * 2.0D / SEG;
                Vec3 rad = e1.scale(Math.cos(th)).add(e2.scale(Math.sin(th)));
                Vec3 p = c.add(rad.scale(r));
                Vec3 toCam = camPos.subtract(p).normalize();
                double facing = Math.abs(rad.dot(toCam));
                alpha[i][j] = base * axial * (float) Math.pow(facing, 1.1D);
                pos[i][j * 3] = (float) (p.x - cam.x);
                pos[i][j * 3 + 1] = (float) (p.y - cam.y);
                pos[i][j * 3 + 2] = (float) (p.z - cam.z);
            }
        }

        for (int i = 0; i < RINGS; i++) {
            for (int j = 0; j < SEG; j++) {
                int j2 = (j + 1) % SEG;
                quad(buf, pos[i], j, alpha[i][j], pos[i], j2, alpha[i][j2],
                        pos[i + 1], j2, alpha[i + 1][j2], pos[i + 1], j, alpha[i + 1][j]);
            }
        }
    }

    private static void quad(BufferBuilder b,
                             float[] pa, int ja, float aa, float[] pb, int jb, float ab,
                             float[] pc, int jc, float ac, float[] pd, int jd, float ad) {
        LighterFx.vertex(b, pa[ja * 3], pa[ja * 3 + 1], pa[ja * 3 + 2], U, V, 1.0F, 0.96F, 0.84F, aa);
        LighterFx.vertex(b, pb[jb * 3], pb[jb * 3 + 1], pb[jb * 3 + 2], U, V, 1.0F, 0.96F, 0.84F, ab);
        LighterFx.vertex(b, pc[jc * 3], pc[jc * 3 + 1], pc[jc * 3 + 2], U, V, 1.0F, 0.96F, 0.84F, ac);
        LighterFx.vertex(b, pd[jd * 3], pd[jd * 3 + 1], pd[jd * 3 + 2], U, V, 1.0F, 0.96F, 0.84F, ad);
    }

    private static void drawSpot(BufferBuilder buf, Vec3 cam, Vec3 lens, Vec3 d, Vec3 e1, Vec3 e2,
                                 double length, BlockHitResult hit, float tan, float intensity) {
        var step = hit.getDirection().getNormal();
        Vec3 n = new Vec3(step.getX(), step.getY(), step.getZ());
        Vec3 h = hit.getLocation();
        double incidence = Mth.clamp(-n.dot(d), 0.1D, 1.0D);
        float amp = (float) (0.24D * intensity * incidence / (1.0D + length * length / 70.0D));
        if (amp < 0.004F) {
            return;
        }
        double planeDist = n.dot(h.subtract(lens));

        final float[] rho = {0.0F, 0.33F, 0.66F, 1.0F};
        float[][] pos = new float[rho.length][SEG * 3];
        float[][] alpha = new float[rho.length][SEG];
        for (int k = 0; k < rho.length; k++) {
            for (int j = 0; j < SEG; j++) {
                double th = j * Math.PI * 2.0D / SEG;
                Vec3 dir = d.add(e1.scale(Math.cos(th)).add(e2.scale(Math.sin(th))).scale(tan * rho[k] * 1.15D)).normalize();
                double denom = n.dot(dir);
                double t = denom < -0.02D ? planeDist / denom : length * 3.0D;
                t = Mth.clamp(t, 0.0D, length * 3.0D);
                Vec3 p = lens.add(dir.scale(t)).add(n.scale(0.012D));
                float f = 1.0F - rho[k] * rho[k];
                alpha[k][j] = amp * f * f;
                pos[k][j * 3] = (float) (p.x - cam.x);
                pos[k][j * 3 + 1] = (float) (p.y - cam.y);
                pos[k][j * 3 + 2] = (float) (p.z - cam.z);
            }
        }
        for (int k = 0; k < rho.length - 1; k++) {
            for (int j = 0; j < SEG; j++) {
                int j2 = (j + 1) % SEG;
                float[] a = pos[k], b = pos[k + 1];
                LighterFx.vertex(buf, a[j * 3], a[j * 3 + 1], a[j * 3 + 2], U, V, 1.0F, 0.95F, 0.80F, alpha[k][j]);
                LighterFx.vertex(buf, a[j2 * 3], a[j2 * 3 + 1], a[j2 * 3 + 2], U, V, 1.0F, 0.95F, 0.80F, alpha[k][j2]);
                LighterFx.vertex(buf, b[j2 * 3], b[j2 * 3 + 1], b[j2 * 3 + 2], U, V, 1.0F, 0.95F, 0.80F, alpha[k + 1][j2]);
                LighterFx.vertex(buf, b[j * 3], b[j * 3 + 1], b[j * 3 + 2], U, V, 1.0F, 0.95F, 0.80F, alpha[k + 1][j]);
            }
        }
    }

    private static void drawMotes(BufferBuilder buf, Camera camera, Vec3 lens, Vec3 d, double length,
                                  float tan, float time, float strength) {
        if (strength < 0.03F) {
            return;
        }
        Vec3 cam = camera.getPosition();
        // Каждый индекс центра меняется монотонно вдоль луча. Повторно
        // встреченная клетка обязательно входила в предыдущий куб 3×3×3.
        int lastX = 0, lastY = 0, lastZ = 0;
        boolean first = true;
        double maxS = Math.min(length, 14.0D);
        for (double s = 0.8D; s <= maxS; s += 1.0D) {
            int cx = (int) Math.floor((lens.x + d.x * s) / MOTE_CELL);
            int cy = (int) Math.floor((lens.y + d.y * s) / MOTE_CELL);
            int cz = (int) Math.floor((lens.z + d.z * s) / MOTE_CELL);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int x = cx + dx, y = cy + dy, z = cz + dz;
                        if (!first && Math.abs(x - lastX) <= 1 && Math.abs(y - lastY) <= 1
                                && Math.abs(z - lastZ) <= 1) {
                            continue;
                        }
                        long h = hash(x, y, z);
                        if (rand(h, 4) > 0.55F) {
                            continue;
                        }
                        float ph = rand(h, 3);
                        double mx = (x + rand(h, 0)) * MOTE_CELL + 0.18D * Math.sin(time * 0.040D + ph * 6.28D);
                        double my = (y + rand(h, 1)) * MOTE_CELL + 0.12D * Math.sin(time * 0.031D + ph * 9.1D);
                        double mz = (z + rand(h, 2)) * MOTE_CELL + 0.18D * Math.cos(time * 0.037D + ph * 4.7D);
                        double vx = mx - lens.x, vy = my - lens.y, vz = mz - lens.z;
                        double along = vx * d.x + vy * d.y + vz * d.z;
                        if (along < 0.6D || along > length) {
                            continue;
                        }
                        double perp2 = Math.max(0.0D, vx * vx + vy * vy + vz * vz - along * along);
                        double rmax = 0.015D + along * tan;
                        if (perp2 > rmax * rmax * 0.95D * 0.95D) continue;
                        float inside = (float) (1.0D - Math.sqrt(perp2) / rmax);
                        float tw = 0.5F + 0.5F * Mth.sin(time * 0.18F + ph * 20.0F);
                        float a = 0.60F * inside * tw * tw * strength
                                * (float) Math.pow(Math.max(0.0D, 1.0D - along / length), 0.6D)
                                * Math.min(1.0F, (float) along / 1.2F);
                        if (a < 0.01F) {
                            continue;
                        }
                        float size = 0.010F + 0.012F * rand(h, 5);
                        LighterFx.glowBillboard(buf, camera,
                                (float) (mx - cam.x), (float) (my - cam.y), (float) (mz - cam.z),
                                size, 1.0F, 0.97F, 0.86F, a);
                    }
                }
            }
            lastX = cx;
            lastY = cy;
            lastZ = cz;
            first = false;
        }
    }

    private static long hash(int x, int y, int z) {
        long h = x * 73856093L ^ y * 19349663L ^ z * 83492791L;
        h ^= h >>> 13;
        h *= 0x9E3779B97F4A7C15L;
        h ^= h >>> 29;
        return h;
    }

    private static float rand(long h, int k) {
        long v = h * (2L * k + 1L) * 0x9E3779B97F4A7C15L;
        v ^= v >>> 29;
        return ((v >>> 40) & 0xFFFFFFL) / 16777216.0F;
    }

    private static float smooth(float x) {
        x = Mth.clamp(x, 0.0F, 1.0F);
        return x * x * (3.0F - 2.0F * x);
    }
}