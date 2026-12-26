package com.cardejibka.lighton.client.particle;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.Mth;
import org.joml.Vector3f;

public final class LighterFx {
    public static final float FLAME_U0 = 0.5F;
    public static final float FLAME_U1 = 1.0F;

    private static final int TEX_W = 128;
    private static final int TEX_H = 64;
    private static DynamicTexture texture;

    public static final ParticleRenderType ADDITIVE = new ParticleRenderType() {
        @Override
        public BufferBuilder begin(Tesselator tesselator, TextureManager textureManager) {
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
            RenderSystem.setShaderTexture(0, texture().getId());
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            RenderSystem.depthMask(false);
            RenderSystem.disableDepthTest();
            RenderSystem.disableCull();
            return tesselator.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        }

        @Override
        public String toString() {
            return "lighton:lighter_additive";
        }
    };

    private LighterFx() {
    }

    public static BufferBuilder beginOverlay() {
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, texture().getId());
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        return Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
    }

    public static void endOverlay(BufferBuilder buf) {
        MeshData mesh = buf.build();
        if (mesh != null) {
            BufferUploader.drawWithShader(mesh);
        }
        com.cardejibka.lighton.client.FxState.restore();
    }

    public static void segment2d(VertexConsumer b, float ax, float ay, float bx, float by, float half,
                                 float r, float g, float bl, float a0, float a1, boolean core) {
        float dx = bx - ax, dy = by - ay;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 1.0E-4F) {
            return;
        }
        float sx = -dy / len * half;
        float sy = dx / len * half;
        float u0, u1, v0, v1;
        if (core) {
            u0 = 0.245F; u1 = 0.255F; v0 = 0.495F; v1 = 0.505F;
        } else {
            u0 = 0.0F; u1 = 0.5F; v0 = 0.0F; v1 = 1.0F;
        }
        vertex(b, ax - sx, ay - sy, 0.0F, u0, v0, r, g, bl, a0);
        vertex(b, ax + sx, ay + sy, 0.0F, u1, v0, r, g, bl, a0);
        vertex(b, bx + sx, by + sy, 0.0F, u1, v1, r, g, bl, a1);
        vertex(b, bx - sx, by - sy, 0.0F, u0, v1, r, g, bl, a1);
    }

    public static void glow2d(VertexConsumer b, float cx, float cy, float half,
                              float r, float g, float bl, float a) {
        vertex(b, cx - half, cy + half, 0.0F, 0.0F, 1.0F, r, g, bl, a);
        vertex(b, cx + half, cy + half, 0.0F, 0.5F, 1.0F, r, g, bl, a);
        vertex(b, cx + half, cy - half, 0.0F, 0.5F, 0.0F, r, g, bl, a);
        vertex(b, cx - half, cy - half, 0.0F, 0.0F, 0.0F, r, g, bl, a);
    }

    public static void flameStrip2d(VertexConsumer b, float bx, float by, float width, float height, float bend,
                                    float r, float g, float bl, float a) {
        flameStrip2d(b, bx, by, width, height, bend, 0.0F, r, g, bl, a);
    }

    public static void flameStrip2d(VertexConsumer b, float bx, float by, float width, float height, float bend,
                                    float rot, float r, float g, float bl, float a) {
        final int n = 5;
        float hw = width * 0.5F;
        float c = (float) Math.cos(rot);
        float sn = (float) Math.sin(rot);
        for (int i = 0; i < n; i++) {
            float s0 = i / (float) n;
            float s1 = (i + 1) / (float) n;
            float o0 = bend * s0 * s0;
            float o1 = bend * s1 * s1;
            float y0 = -height * s0;
            float y1 = -height * s1;
            rotVertex(b, bx, by, o0 - hw, y0, c, sn, FLAME_U0, 1.0F - s0, r, g, bl, a);
            rotVertex(b, bx, by, o0 + hw, y0, c, sn, FLAME_U1, 1.0F - s0, r, g, bl, a);
            rotVertex(b, bx, by, o1 + hw, y1, c, sn, FLAME_U1, 1.0F - s1, r, g, bl, a);
            rotVertex(b, bx, by, o1 - hw, y1, c, sn, FLAME_U0, 1.0F - s1, r, g, bl, a);
        }
    }

    private static void rotVertex(VertexConsumer b, float bx, float by, float dx, float dy, float c, float s,
                                  float u, float v, float r, float g, float bl, float a) {
        vertex(b, bx + dx * c - dy * s, by + dx * s + dy * c, 0.0F, u, v, r, g, bl, a);
    }

    public static void init() {
        texture();
    }

    public static DynamicTexture texture() {
        if (texture == null) {
            NativeImage img = new NativeImage(NativeImage.Format.RGBA, TEX_W, TEX_H, false);
            for (int y = 0; y < TEX_H; y++) {
                for (int x = 0; x < TEX_W; x++) {
                    float a = x < 64 ? glowAlpha(x, y) : flameAlpha(x - 64, y);
                    int ai = Mth.clamp(Math.round(a * 255.0F), 0, 255);
                    img.setPixelRGBA(x, y, (ai << 24) | 0x00FFFFFF);
                }
            }
            texture = new DynamicTexture(img);
            texture.setFilter(true, false);
        }
        return texture;
    }

    private static float glowAlpha(int x, int y) {
        float nx = (x + 0.5F) / 32.0F - 1.0F;
        float ny = (y + 0.5F) / 32.0F - 1.0F;
        float d2 = nx * nx + ny * ny;
        if (d2 >= 1.0F) {
            return 0.0F;
        }
        float e0 = (float) Math.exp(-4.5D);
        return ((float) Math.exp(-4.5D * d2) - e0) / (1.0F - e0);
    }

    private static float flameAlpha(int px, int y) {
        float nx = (px + 0.5F) / 32.0F - 1.0F;
        float t = 1.0F - (y + 0.5F) / 64.0F;
        float w = (float) Math.sin(Math.PI * Math.pow(t, 0.55D)) * 0.92F;
        if (w < 0.03F) {
            return 0.0F;
        }
        float d = Math.abs(nx) / w;
        if (d >= 1.0F) {
            return 0.0F;
        }
        float a = (float) Math.pow(1.0F - d * d, 1.3D);
        float fade = Mth.clamp(t / 0.08F, 0.0F, 1.0F);
        return a * fade;
    }

    public static void vertex(VertexConsumer b, float x, float y, float z, float u, float v,
                              float r, float g, float bl, float a) {
        b.addVertex(x, y, z).setUv(u, v).setColor(r, g, bl, a);
    }

    public static void glowBillboard(VertexConsumer b, Camera camera, float cx, float cy, float cz,
                                     float size, float r, float g, float bl, float a) {
        Vector3f l = camera.getLeftVector();
        Vector3f u = camera.getUpVector();
        float lx = l.x * size, ly = l.y * size, lz = l.z * size;
        float ux = u.x * size, uy = u.y * size, uz = u.z * size;
        vertex(b, cx + lx - ux, cy + ly - uy, cz + lz - uz, 0.0F, 1.0F, r, g, bl, a);
        vertex(b, cx - lx - ux, cy - ly - uy, cz - lz - uz, 0.5F, 1.0F, r, g, bl, a);
        vertex(b, cx - lx + ux, cy - ly + uy, cz - lz + uz, 0.5F, 0.0F, r, g, bl, a);
        vertex(b, cx + lx + ux, cy + ly + uy, cz + lz + uz, 0.0F, 0.0F, r, g, bl, a);
    }

    public static void flameStrip(VertexConsumer b, float bx, float by, float bz, float rx, float rz,
                                  float width, float height, float bend,
                                  float r, float g, float bl, float a) {
        final int n = 5;
        float hw = width * 0.5F;
        for (int i = 0; i < n; i++) {
            float s0 = i / (float) n;
            float s1 = (i + 1) / (float) n;
            float o0 = bend * s0 * s0;
            float o1 = bend * s1 * s1;
            float y0 = by + height * s0;
            float y1 = by + height * s1;
            vertex(b, bx + rx * (o0 - hw), y0, bz + rz * (o0 - hw), FLAME_U0, 1.0F - s0, r, g, bl, a);
            vertex(b, bx + rx * (o0 + hw), y0, bz + rz * (o0 + hw), FLAME_U1, 1.0F - s0, r, g, bl, a);
            vertex(b, bx + rx * (o1 + hw), y1, bz + rz * (o1 + hw), FLAME_U1, 1.0F - s1, r, g, bl, a);
            vertex(b, bx + rx * (o1 - hw), y1, bz + rz * (o1 - hw), FLAME_U0, 1.0F - s1, r, g, bl, a);
        }
    }

    public static void segment(VertexConsumer b, float ax, float ay, float az, float bx, float by, float bz,
                               float half, float r, float g, float bl, float a0, float a1, boolean core) {
        float dx = bx - ax, dy = by - ay, dz = bz - az;
        if (dx * dx + dy * dy + dz * dz < 1.0E-10F) {
            return;
        }
        float mx = (ax + bx) * 0.5F, my = (ay + by) * 0.5F, mz = (az + bz) * 0.5F;
        float sx = my * dz - mz * dy;
        float sy = mz * dx - mx * dz;
        float sz = mx * dy - my * dx;
        float len = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (len < 1.0E-9F) {
            return;
        }
        float k = half / len;
        sx *= k;
        sy *= k;
        sz *= k;

        float u0, u1, v0, v1;
        if (core) {
            u0 = 0.245F; u1 = 0.255F; v0 = 0.495F; v1 = 0.505F;
        } else {
            u0 = 0.0F; u1 = 0.5F; v0 = 0.0F; v1 = 1.0F;
        }
        vertex(b, ax - sx, ay - sy, az - sz, u0, v0, r, g, bl, a0);
        vertex(b, ax + sx, ay + sy, az + sz, u1, v0, r, g, bl, a0);
        vertex(b, bx + sx, by + sy, bz + sz, u1, v1, r, g, bl, a1);
        vertex(b, bx - sx, by - sy, bz - sz, u0, v1, r, g, bl, a1);
    }
}