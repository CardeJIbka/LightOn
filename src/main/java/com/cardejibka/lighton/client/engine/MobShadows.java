package com.cardejibka.lighton.client.engine;

import com.cardejibka.lighton.LightOn;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexMultiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.Villager;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;

/** Глубина от источника. Учитывает анимацию, UV и прозрачность основной текстуры.
 * В обычный буфер идут те же вершины, второй вызов рендерера моба не нужен. */
public final class MobShadows {
    private static final int LIMIT = 16384, STRIDE = 5;
    private static final Mesh[] meshes = new Mesh[32];
    private static final float[] matrices = new float[7 * 16];
    private static final float[] single = new float[16];
    private static final float[] clear = {1, 1, 1, 1};
    private static final Matrix4f matrix = new Matrix4f();
    private static FloatBuffer stream;
    private static int used, fbo, depth, vao, vbo, program, vp;
    private static boolean disabled;
    static int spot, point;

    private MobShadows() {}

    static void begin() {
        for (int i = 0; i < used; i++) meshes[i].release();
        used = spot = point = 0;
    }

    static Mesh mesh(LivingEntity e) {
        for (int i = 0; i < used; i++) {
            Mesh m = meshes[i];
            if (m.entity == e && m.complete()) return m;
        }
        return null;
    }

    public static MultiBufferSource record(Entity obj, MultiBufferSource source) {
        if (!EntityShapes.world || !(obj instanceof LivingEntity e)
                || e.isInvisible() || e.isSpectator() || used >= meshes.length) return source;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || e.level() != mc.level ||
                e.distanceToSqr(mc.gameRenderer.getMainCamera().getPosition()) > 26 * 26) return source;
        try {
            var renderer = mc.getEntityRenderDispatcher().getRenderer(e);
            ResourceLocation skin = renderer.getTextureLocation(e);
            if (skin == null) return source;
            Mesh m = meshes[used];
            if (m == null) m = meshes[used] = new Mesh();
            m.entity = e;
            m.skin = skin;
            m.source = source;
            used++;
            return m;
        } catch (RuntimeException ignored) {
            // Некоторые рендереры выбирают текстуру только внутри render().
            return source;
        }
    }

    // Для нескольких совпадающих слоёв модели важен одинаковый путь
    // преобразования вершин. Иначе оптимизация только одного из слоёв
    // может округлить глубину иначе, и сквозь одежду видна базовая кожа.
    private static class IgnoredVertices implements VertexConsumer {
        @Override public VertexConsumer addVertex(float x, float y, float z) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    private static final VertexConsumer IGNORE_LAYER = new IgnoredVertices();

    static final class Mesh extends IgnoredVertices implements MultiBufferSource {
        LivingEntity entity;
        private ResourceLocation skin;
        private MultiBufferSource source;
        private RenderType selected;
        private int texture, views;
        int count, uvCount;
        boolean overflow;
        float[] data = new float[1024 * STRIDE];

        void release() {
            entity = null;
            skin = null;
            source = null;
            selected = null;
            texture = views = count = uvCount = 0;
            overflow = false;
        }

        boolean complete() {
            return !overflow && count >= 4 && count % 4 == 0 && uvCount == count;
        }

        boolean textured() {
            if (disabled) return false;
            if (texture == 0) {
                var tex = Minecraft.getInstance().getTextureManager().getTexture(skin, null);
                texture = tex == null ? -1 : tex.getId();
            }
            return texture > 0;
        }

        // Отсечение по реальным вершинам, включая вынесенные лапы и крылья.
        // Для точечного источника пропускаем все заведомо пустые стороны куба.
        int views(SceneLights lights) {
            float x0 = Float.MAX_VALUE, y0 = x0, z0 = x0, x1 = -x0, y1 = -x0, z1 = -x0;
            for (int i = 0; i < count * STRIDE; i += STRIDE) {
                x0 = Math.min(x0, data[i]); x1 = Math.max(x1, data[i]);
                y0 = Math.min(y0, data[i + 1]); y1 = Math.max(y1, data[i + 1]);
                z0 = Math.min(z0, data[i + 2]); z1 = Math.max(z1, data[i + 2]);
            }
            float x = (x0 + x1) * 0.5F, y = (y0 + y1) * 0.5F, z = (z0 + z1) * 0.5F;
            float radius = length(x1 - x, y1 - y, z1 - z) + 0.02F;
            int bits = 0;
            if (lights.spot >= 0) {
                int k = lights.spot * 4;
                float dx = x - lights.pos[k], dy = y - lights.pos[k + 1], dz = z - lights.pos[k + 2];
                float len = length(dx, dy, dz);
                float forward = dx * lights.dir[k] + dy * lights.dir[k + 1] + dz * lights.dir[k + 2];
                double angle = 0.57 * lights.color[k + 3];
                float side = (float) Math.sqrt(Math.max(0, len * len - forward * forward));
                if (len <= lights.pos[k + 3] + radius && forward > -radius &&
                        side * Math.cos(angle) - forward * Math.sin(angle) < radius) bits |= 1;
            }
            if (lights.point >= 0) {
                int k = lights.point * 4;
                float dx = x - lights.pos[k], dy = y - lights.pos[k + 1], dz = z - lights.pos[k + 2];
                if (length(dx, dy, dz) <= lights.pos[k + 3] + radius) {
                    float edge = Math.max(Math.max(Math.abs(dx), Math.abs(dy)), Math.abs(dz)) - radius * 2.0F;
                    if (dx >= edge) bits |= 2;
                    if (-dx >= edge) bits |= 4;
                    if (dy >= edge) bits |= 8;
                    if (-dy >= edge) bits |= 16;
                    if (dz >= edge) bits |= 32;
                    if (-dz >= edge) bits |= 64;
                }
            }
            return bits;
        }

        private static float length(float x, float y, float z) {
            return (float) Math.sqrt(x * x + y * y + z * z);
        }

        @Override public VertexConsumer getBuffer(RenderType type) {
            VertexConsumer target = source.getBuffer(type);
            if (type.mode() != VertexFormat.Mode.QUADS) return target;
            if (selected == null) {
                // Не включаем таблички, броню, огонь, поводки и дополнительные слои глаз.
                if (type.outline().orElse(null) != RenderType.outline(skin)
                        && type != RenderType.entitySolid(skin) && type != RenderType.entityCutout(skin)
                        && type != RenderType.entityTranslucentCull(skin)
                        && type != RenderType.entityCutoutNoCull(skin, false)
                        && type != RenderType.entityTranslucent(skin, false)) return target;
                selected = type;
            }
            if (selected == type) return VertexMultiConsumer.create(target, this);
            // Одежда жителя следует той же ветке, но не попадает второй раз
            // в карту теней с UV базовой текстуры.
            return entity instanceof Villager ? VertexMultiConsumer.create(target, IGNORE_LAYER) : target;
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            if (count >= LIMIT || !Float.isFinite(x + y + z)) {
                overflow = true;
                return this;
            }
            int i = count++ * STRIDE;
            if (i == data.length) data = Arrays.copyOf(data, data.length * 2);
            data[i] = x;
            data[i + 1] = y;
            data[i + 2] = z;
            return this;
        }

        @Override public VertexConsumer setUv(float u, float v) {
            if (count > 0 && !overflow && Float.isFinite(u + v)) {
                data[count * STRIDE - 2] = u;
                data[count * STRIDE - 1] = v;
                uvCount++;
            }
            return this;
        }
    }

    private static void init() throws IOException {
        int vs = LightEngine.compile(GL20.GL_VERTEX_SHADER, LightEngine.read("mob.vsh"), "mob.vsh");
        int fs = 0;
        try {
            fs = LightEngine.compile(GL20.GL_FRAGMENT_SHADER, LightEngine.read("mob.fsh"), "mob.fsh");
            program = GL20.glCreateProgram();
            GL20.glAttachShader(program, vs);
            GL20.glAttachShader(program, fs);
            GL20.glBindAttribLocation(program, 0, "position");
            GL20.glBindAttribLocation(program, 1, "uv");
            GL20.glLinkProgram(program);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0)
                throw new IOException(GL20.glGetProgramInfoLog(program));
            vp = GL20.glGetUniformLocation(program, "lightVP");
        } finally {
            GL20.glDeleteShader(vs);
            if (fs != 0) GL20.glDeleteShader(fs);
        }
        depth = LightEngine.texture2d(1536, 2048, GL14.GL_DEPTH_COMPONENT24,
                GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, GL11.GL_NEAREST);
        fbo = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depth, 0);
        GL11.glDrawBuffer(GL11.GL_NONE);
        GL11.glReadBuffer(GL11.GL_NONE);
        if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE)
            throw new IOException("Incomplete shadow map");
        vao = GL30.glGenVertexArrays();
        GL30.glBindVertexArray(vao);
        vbo = GL15.glGenBuffers();
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL20.glEnableVertexAttribArray(0);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, STRIDE * 4, 0L);
        GL20.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, STRIDE * 4, 12L);
        IntBuffer indices = BufferUtils.createIntBuffer(LIMIT / 4 * 6);
        for (int i = 0; i < LIMIT; i += 4)
            indices.put(i).put(i + 1).put(i + 2).put(i).put(i + 2).put(i + 3);
        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, GL15.glGenBuffers());
        GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices.flip(), GL15.GL_STATIC_DRAW);
        stream = BufferUtils.createFloatBuffer(LIMIT * STRIDE);
    }

    private static void view(SceneLights lights, int index, int face, float x, float y, float z, float fov) {
        int k = index * 4;
        float px = lights.pos[k], py = lights.pos[k + 1], pz = lights.pos[k + 2];
        boolean vertical = Math.abs(y) > 0.98F;
        matrix.setPerspective(fov, 1.0F, 0.035F, lights.pos[k + 3] + 1.0F)
                .lookAt(px, py, pz, px + x, py + y, pz + z, 0.0F, vertical ? 0.0F : 1.0F, vertical ? 1.0F : 0.0F)
                .get(single);
        System.arraycopy(single, 0, matrices, face * 16, 16);
    }

    static void render(SceneLights lights, Matrix4f cameraVP) {
        spot = point = 0;
        if (disabled || used == 0 || (lights.spot < 0 && lights.point < 0)) return;
        Minecraft mc = Minecraft.getInstance();
        boolean any = false;
        for (int i = 0; i < used; i++) {
            Mesh m = meshes[i];
            if (!m.complete() || m.entity == mc.player || !m.textured()) continue;
            m.views = m.views(lights);
            any |= m.views != 0;
        }
        if (!any) return;
        int oldBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        int func = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
        boolean mask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        boolean offset = GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_FILL);
        float factor = GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_FACTOR);
        float units = GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_UNITS);
        try {
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            if (program == 0) init();
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
            GL30.glBindVertexArray(vao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GL20.glUseProgram(program);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthFunc(GL11.GL_LESS);
            GL11.glDepthMask(true);
            GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
            GL11.glPolygonOffset(2.5F, 4.0F);
            GL30.glClearBufferfv(GL11.GL_DEPTH, 0, clear);
            if (lights.spot >= 0) {
                int k = lights.spot * 4;
                view(lights, lights.spot, 0, lights.dir[k], lights.dir[k + 1], lights.dir[k + 2],
                        1.15F * lights.color[k + 3] + 0.015F);
                spot = lights.spot + 1;
            }
            if (lights.point >= 0) {
                for (int a = 0; a < 6; a++) {
                    float sign = a % 2 == 0 ? 1 : -1;
                    view(lights, lights.point, a + 1, a < 2 ? sign : 0, a / 2 == 1 ? sign : 0,
                            a >= 4 ? sign : 0, (float) Math.PI * 0.5F);
                }
                point = lights.point + 1;
            }
            for (int i = 0; i < used; i++) {
                Mesh m = meshes[i];
                if (m.views == 0) continue;
                GL15.glBufferData(GL15.GL_ARRAY_BUFFER, stream.clear().put(m.data, 0, m.count * STRIDE).flip(),
                        GL15.GL_STREAM_DRAW);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, m.texture);
                for (int face = spot == 0 ? 1 : 0; face <= (point == 0 ? 0 : 6); face++) {
                    if ((m.views & (1 << face)) == 0) continue;
                    if (face == 0) GL11.glViewport(0, 0, 1024, 1024);
                    else GL11.glViewport((face - 1) % 3 * 512, 1024 + (face - 1) / 3 * 512, 512, 512);
                    System.arraycopy(matrices, face * 16, single, 0, 16);
                    GL20.glUniformMatrix4fv(vp, false, single);
                    GL11.glDrawElements(GL11.GL_TRIANGLES, m.count / 4 * 6, GL11.GL_UNSIGNED_INT, 0L);
                }
                // Свободная область карты 512×1024 хранит глубину мобов со
                // стороны камеры. Та же геометрия, анимация и альфа кожи.
                if ((m.views & 1) != 0) {
                    GL11.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
                    GL11.glViewport(1024, 0, 512, 1024);
                    GL20.glUniformMatrix4fv(vp, false, cameraVP.get(single));
                    GL11.glDrawElements(GL11.GL_TRIANGLES, m.count / 4 * 6, GL11.GL_UNSIGNED_INT, 0L);
                    GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
                }
            }
            for (int i = 0; i < lights.bodyCount; i++) {
                Mesh m = lights.meshes[i];
                if (m != null && m.texture > 0) lights.range[i * 3] = -lights.range[i * 3] - 1;
            }
        } catch (RuntimeException | IOException ex) {
            disabled = true;
            spot = point = 0;
            LightOn.LOGGER.warn("LightOn: недоступна карта теней мобов, использую упрощённые тени", ex);
        } finally {
            GL11.glPolygonOffset(factor, units);
            if (offset) GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
            else GL11.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(mask);
            GL11.glDepthFunc(func);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, oldBuffer);
        }
    }

    static void bind(int unit) {
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, depth);
    }

    static void uniforms(int index, int views) {
        GL20.glUniform2i(index, spot, point);
        if (spot > 0 || point > 0) GL20.glUniformMatrix4fv(views, false, matrices);
    }
}
