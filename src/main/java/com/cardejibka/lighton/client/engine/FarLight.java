package com.cardejibka.lighton.client.engine;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

final class FarLight {
    static final int SIZE = 256;
    static final int HEIGHT = 64;
    private static final int SECTIONS = SIZE / 8;
    private static final int SECTIONS_Y = HEIGHT / 8;
    private static final int PART = 16;

    private final ByteBuffer part = BufferUtils.createByteBuffer(PART * 8 * HEIGHT * 8 * 2);
    private int texture;
    private int next;
    private ClientLevel world;

    int texture() {
        return texture;
    }

    void tick(ClientLevel level, Vec3 camera) {
        try (GlScope.Upload ignored = new GlScope.Upload()) {
            upload(level, camera);
        }
    }

    void reset() {
        world = null;
    }

    private void upload(ClientLevel level, Vec3 camera) {
        if (texture == 0) {
            texture = GL11.glGenTextures();
            GL11.glBindTexture(GL12.GL_TEXTURE_3D, texture);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL12.GL_TEXTURE_WRAP_R, GL11.GL_REPEAT);
            world = null;
        } else {
            GL11.glBindTexture(GL12.GL_TEXTURE_3D, texture);
        }
        if (world != level) {
            world = level;
            next = 0;
            GL12.glTexImage3D(GL12.GL_TEXTURE_3D, 0, GL30.GL_RG8, SIZE, HEIGHT, SIZE, 0, GL30.GL_RG,
                    GL11.GL_UNSIGNED_BYTE, BufferUtils.createByteBuffer(SIZE * HEIGHT * SIZE * 2));
        }

        int partsX = SECTIONS / PART;
        int firstX = next % partsX * PART;
        int tz = next / partsX;
        next = (next + 1) % (partsX * SECTIONS);

        BlockPos cam = BlockPos.containing(camera);
        int lowX = SectionPos.blockToSectionCoord(cam.getX()) - SECTIONS / 2;
        int lowY = SectionPos.blockToSectionCoord(cam.getY()) - SECTIONS_Y / 2;
        int lowZ = SectionPos.blockToSectionCoord(cam.getZ()) - SECTIONS / 2;
        int sz = lowZ + Mth.positiveModulo(tz - lowZ, SECTIONS);
        for (int i = 0; i < PART; i++) {
            int sx = lowX + Mth.positiveModulo(firstX + i - lowX, SECTIONS);
            for (int ty = 0; ty < SECTIONS_Y; ty++) {
                int sy = lowY + Mth.positiveModulo(ty - lowY, SECTIONS_Y);
                section(level, sx, sy, sz, i * 8, ty * 8);
            }
        }
        part.position(0);
        GL12.glTexSubImage3D(GL12.GL_TEXTURE_3D, 0, firstX * 8, 0, tz * 8, PART * 8, HEIGHT, 8,
                GL30.GL_RG, GL11.GL_UNSIGNED_BYTE, part);
    }

    private void section(ClientLevel level, int sx, int sy, int sz, int atX, int atY) {
        boolean loaded = level.getChunkSource().hasChunk(sx, sz);
        SectionPos pos = SectionPos.of(sx, sy, sz);
        DataLayer block = loaded ? level.getLightEngine().getLayerListener(LightLayer.BLOCK).getDataLayerData(pos) : null;
        DataLayer sky = loaded ? level.getLightEngine().getLayerListener(LightLayer.SKY).getDataLayerData(pos) : null;
        int flatSky = loaded && sky == null
                ? level.getBrightness(LightLayer.SKY, new BlockPos(sx * 16 + 8, sy * 16 + 8, sz * 16 + 8)) : 0;
        for (int z = 0; z < 8; z++) {
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    int b = 0;
                    int s = flatSky;
                    for (int k = 0; k < 4; k++) {
                        int bx = x * 2 + (k & 1), by = y * 2 + (k >> 1), bz = z * 2 + ((k & 1) ^ (k >> 1));
                        if (block != null) b = Math.max(b, block.get(bx, by, bz));
                        if (sky != null) s = Math.max(s, sky.get(bx, by, bz));
                    }
                    int o = ((z * HEIGHT + atY + y) * PART * 8 + atX + x) * 2;
                    part.put(o, (byte) (b * 17)).put(o + 1, (byte) (s * 17));
                }
            }
        }
    }
}
