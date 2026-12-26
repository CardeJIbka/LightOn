package com.cardejibka.lighton.client.engine;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

import java.nio.ByteBuffer;

/** Кратковременные привязки через OpenGL. Кэш Minecraft не меняется.
 * Восстанавливаем также входные состояния Iris и раздельные read/draw FBO. */
final class GlScope implements AutoCloseable {
    private static final int[] ENABLES = {GL11.GL_BLEND, GL11.GL_CULL_FACE, GL11.GL_DEPTH_TEST,
            GL11.GL_SCISSOR_TEST, GL11.GL_STENCIL_TEST};
    private final boolean[] enabled = new boolean[ENABLES.length];
    private final int[] viewport = new int[4];
    private final ByteBuffer mask = BufferUtils.createByteBuffer(4);
    private final int[] tex2d = new int[14], tex3d = new int[14], sampler = new int[14];
    private int count, program, vao, active, read, draw;
    private int src, dst, srcA, dstA, eq, eqA;
    private boolean hasSamplers, blending;

    GlScope begin(int units, boolean blend) {
        count = units;
        blending = blend;
        program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        vao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, mask);
        hasSamplers = GL.getCapabilities().OpenGL33 || GL.getCapabilities().GL_ARB_sampler_objects;
        for (int i = 0; i < count; i++) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + i);
            tex2d[i] = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            if (isVolume(i)) tex3d[i] = GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D);
            if (hasSamplers) {
                sampler[i] = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);
                if (sampler[i] != 0) GL33.glBindSampler(i, 0);
            }
        }
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        for (int i = 0; i < ENABLES.length; i++) {
            enabled[i] = GL11.glIsEnabled(ENABLES[i]);
            if (enabled[i]) GL11.glDisable(ENABLES[i]);
        }
        // При выключенном тесте глубины записи в depth buffer не происходят.
        GL11.glColorMask(true, true, true, true);
        if (blend) {
            src = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
            dst = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
            srcA = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
            dstA = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
            eq = GL11.glGetInteger(GL20.GL_BLEND_EQUATION_RGB);
            eqA = GL11.glGetInteger(GL20.GL_BLEND_EQUATION_ALPHA);
            GL11.glEnable(GL11.GL_BLEND);
            GL14.glBlendEquation(GL14.GL_FUNC_ADD);
            // При нулевой маске это обычное сложение. Альфа основного кадра сохраняется.
            GL14.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ZERO, GL11.GL_ONE);
        }
        return this;
    }

    private static boolean isVolume(int unit) {
        return unit == 2 || unit == 8 || unit == 9 || unit == 11;
    }

    @Override
    public void close() {
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
        GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        GL30.glBindVertexArray(vao);
        GL20.glUseProgram(program);
        for (int i = count - 1; i >= 0; i--) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + i);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex2d[i]);
            if (isVolume(i)) GL11.glBindTexture(GL12.GL_TEXTURE_3D, tex3d[i]);
            if (hasSamplers && sampler[i] != 0) GL33.glBindSampler(i, sampler[i]);
        }
        GL13.glActiveTexture(active);
        GL11.glColorMask(mask.get(0) != 0, mask.get(1) != 0, mask.get(2) != 0, mask.get(3) != 0);
        if (blending) {
            GL14.glBlendFuncSeparate(src, dst, srcA, dstA);
            GL20.glBlendEquationSeparate(eq, eqA);
        }
        for (int i = 0; i < ENABLES.length; i++) {
            if (enabled[i]) GL11.glEnable(ENABLES[i]);
            else GL11.glDisable(ENABLES[i]);
        }
    }

    static final class Upload implements AutoCloseable {
        private static final int[] UNPACK = {GL11.GL_UNPACK_ALIGNMENT, GL11.GL_UNPACK_ROW_LENGTH,
                GL11.GL_UNPACK_SKIP_ROWS, GL11.GL_UNPACK_SKIP_PIXELS,
                GL12.GL_UNPACK_IMAGE_HEIGHT, GL12.GL_UNPACK_SKIP_IMAGES};
        private final int[] saved = new int[UNPACK.length];
        private final int volume = GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D);

        Upload() {
            for (int i = 0; i < UNPACK.length; i++) {
                saved[i] = GL11.glGetInteger(UNPACK[i]);
                GL11.glPixelStorei(UNPACK[i], i == 0 ? 1 : 0);
            }
        }

        @Override
        public void close() {
            for (int i = 0; i < UNPACK.length; i++) GL11.glPixelStorei(UNPACK[i], saved[i]);
            GL11.glBindTexture(GL12.GL_TEXTURE_3D, volume);
        }
    }
}
