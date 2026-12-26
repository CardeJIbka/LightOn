package com.cardejibka.lighton.client;

import com.cardejibka.lighton.LightOn;
import com.cardejibka.lighton.item.LighterItem;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

@EventBusSubscriber(modid = LightOn.MODID, value = Dist.CLIENT)
public final class LighterAnchor {
    private static final double DEPTH = 0.50D;

    private static final double HAND_TAN_V = Math.tan(Math.toRadians(70.0D) * 0.5D);

    private static final double REF_TAN_V = Math.tan(Math.toRadians(110.0D) * 0.5D);

    private static final float HAND_SWAY = 0.1F;

    private static double tanV = HAND_TAN_V;
    private static double tanH = HAND_TAN_V * 16.0D / 9.0D;

    private LighterAnchor() {
    }

    @SubscribeEvent
    public static void onRenderStage(RenderLevelStageEvent event) {
        RenderLevelStageEvent.Stage stage = event.getStage();
        if (stage == RenderLevelStageEvent.Stage.AFTER_SKY) {
            Matrix4f projection = event.getProjectionMatrix();
            float m00 = projection.m00();
            float m11 = projection.m11();
            if (m00 > 1.0E-4F && m11 > 1.0E-4F) {
                tanH = 1.0D / m00;
                tanV = 1.0D / m11;
            }
        } else if (stage == RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
        }
    }

    public static float sizeScale() {
        return (float) (tanV / REF_TAN_V);
    }

    private static Matrix4f viewBobMatrix(LocalPlayer player, float pt) {
        if (!Minecraft.getInstance().options.bobView().get()) {
            return null;
        }
        float walked = player.walkDist - player.walkDistO;
        float f = -(player.walkDist + walked * pt);
        float amount = Mth.lerp(pt, player.oBob, player.bob);
        float s = Mth.sin(f * Mth.PI);
        float c = Mth.cos(f * Mth.PI);
        return new Matrix4f()
                .translate(s * amount * 0.5F, -Math.abs(c * amount), 0.0F)
                .rotateZ(s * amount * 3.0F * Mth.DEG_TO_RAD)
                .rotateX(Math.abs(Mth.cos(f * Mth.PI - 0.2F) * amount) * 5.0F * Mth.DEG_TO_RAD);
    }

    private static Vector3f lighterTip(float partialTick) {
        LocalPlayer player = Minecraft.getInstance().player;
        boolean main = player == null || player.getMainHandItem().getItem() instanceof LighterItem;
        HumanoidArm arm = player == null ? HumanoidArm.RIGHT
                : main ? player.getMainArm() : player.getMainArm().getOpposite();
        boolean left = arm == HumanoidArm.LEFT;
        float side = left ? -1.0F : 1.0F;

        float swing = 0.0F;
        if (player != null && player.swingingArm == (main ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND)) {
            swing = player.getAttackAnim(partialTick);
        }
        float root = Mth.sin(Mth.sqrt(swing) * Mth.PI);

        Matrix4f m = new Matrix4f()
                .translate(side * -0.4F * root, 0.2F * Mth.sin(Mth.sqrt(swing) * Mth.PI * 2.0F),
                        -0.2F * Mth.sin(swing * Mth.PI))
                .translate(side * 0.56F, -0.52F, -0.72F)
                .rotateY(side * (45.0F - 20.0F * Mth.sin(swing * swing * Mth.PI)) * Mth.DEG_TO_RAD)
                .rotateZ(side * -20.0F * root * Mth.DEG_TO_RAD)
                .rotateX(-80.0F * root * Mth.DEG_TO_RAD)
                .rotateY(side * -45.0F * Mth.DEG_TO_RAD)
                .translate((left ? 1.25F : 0.0F) / 16.0F, 7.5F / 16.0F, 1.0F / 16.0F)
                .rotateY(87.5F * Mth.DEG_TO_RAD);
        return m.transformPosition(new Vector3f(8.31F / 16.0F - 0.5F, 3.85F / 16.0F - 0.5F, 0.0F));
    }

    public static Vec3 position(Camera camera, float partialTick) {
        return worldFromHandPoint(camera, lighterTip(partialTick), partialTick);
    }

    public static double[] handNdc(float partialTick) {
        return projectHandPoint(lighterTip(partialTick), partialTick);
    }

    public static double[] projectHandPoint(Vector3f point, float partialTick) {
        var window = Minecraft.getInstance().getWindow();
        double handTanH = HAND_TAN_V * window.getWidth() / Math.max(1, window.getHeight());
        Vector3f p = new Vector3f(point);
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            float ax = (player.getViewXRot(partialTick) - Mth.lerp(partialTick, player.xBobO, player.xBob)) * HAND_SWAY;
            float ay = (player.getViewYRot(partialTick) - Mth.lerp(partialTick, player.yBobO, player.yBob)) * HAND_SWAY;
            p.rotateY(ay * Mth.DEG_TO_RAD).rotateX(ax * Mth.DEG_TO_RAD);
            Matrix4f bob = viewBobMatrix(player, partialTick);
            if (bob != null) {
                bob.transformPosition(p);
            }
        }
        double d = -p.z;
        if (d < 0.03D) {
            return null;
        }
        return new double[]{p.x / (d * handTanH), p.y / (d * HAND_TAN_V), d};
    }

    public static double handPixelsPerBlock(double guiHeight, double depth) {
        return guiHeight / (2.0D * depth * HAND_TAN_V);
    }

    public static Vec3 worldFromHandPoint(Camera camera, Vector3f handPoint, float partialTick) {
        Vector3f p = new Vector3f(handPoint);
        LocalPlayer player = Minecraft.getInstance().player;
        Matrix4f bob = null;
        if (player != null) {
            float ax = (player.getViewXRot(partialTick) - Mth.lerp(partialTick, player.xBobO, player.xBob)) * HAND_SWAY;
            float ay = (player.getViewYRot(partialTick) - Mth.lerp(partialTick, player.yBobO, player.yBob)) * HAND_SWAY;
            p.rotateY(ay * Mth.DEG_TO_RAD).rotateX(ax * Mth.DEG_TO_RAD);
            bob = viewBobMatrix(player, partialTick);
            if (bob != null) {
                bob.transformPosition(p);
            }
        }
        double k = tanV / HAND_TAN_V;
        Vector3f q = new Vector3f((float) (p.x * k), (float) (p.y * k), p.z);
        if (bob != null) {
            bob.invert().transformPosition(q);
        }
        double depth = Math.max(0.05D, -q.z);
        Vec3 pos = camera.getPosition();
        Vector3f look = camera.getLookVector();
        Vector3f left = camera.getLeftVector();
        Vector3f camUp = camera.getUpVector();
        return new Vec3(
                pos.x + look.x * depth - left.x * q.x + camUp.x * q.y,
                pos.y + look.y * depth - left.y * q.x + camUp.y * q.y,
                pos.z + look.z * depth - left.z * q.x + camUp.z * q.y);
    }

    public static Matrix4f worldBob(float partialTick) {
        LocalPlayer player = Minecraft.getInstance().player;
        return player == null ? null : viewBobMatrix(player, partialTick);
    }

    public static float[] worldToGui(Camera camera, Matrix4f bob, double rx, double ry, double rz,
                                     float gw, float gh) {
        Vector3f look = camera.getLookVector();
        Vector3f left = camera.getLeftVector();
        Vector3f camUp = camera.getUpVector();
        Vector3f v = new Vector3f(
                (float) -(rx * left.x + ry * left.y + rz * left.z),
                (float) (rx * camUp.x + ry * camUp.y + rz * camUp.z),
                (float) -(rx * look.x + ry * look.y + rz * look.z));
        if (bob != null) {
            bob.transformPosition(v);
        }
        double depth = -v.z;
        if (depth < 0.02D) {
            return null;
        }
        double ndcX = v.x / (depth * tanH);
        double ndcY = v.y / (depth * tanV);
        return new float[]{
                (float) ((ndcX * 0.5D + 0.5D) * gw),
                (float) ((0.5D - ndcY * 0.5D) * gh),
                (float) (gh / (2.0D * depth * REF_TAN_V))};
    }

    public static double pixelsPerBlock(double guiHeight) {
        return guiHeight / (2.0D * DEPTH * REF_TAN_V);
    }

    public static Vec3 position() {
        return position(Minecraft.getInstance().gameRenderer.getMainCamera(), 1.0F);
    }
}
