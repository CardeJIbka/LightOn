package com.cardejibka.lighton.client.engine;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.BufferUtils;

import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/** Текстуры растений и неполных блоков. Геометрия общая для одного варианта
 * модели, сдвиг и цвет биома относятся к конкретному блоку в мире. */
final class ModelSurfaces {
    static final int WIDTH = 9;
    private static final int TAG = 0x4000, PLANT = 0x2000, MAX_QUADS = 12;
    private static final Direction[] DIRECTIONS = Direction.values();
    private record Surface(int first, int count, int mask, int tint) {}
    private static final Surface SKIP = new Surface(0, 0, 0, -1);
    private final HashMap<List<BakedQuad>, Surface> variants = new HashMap<>();
    private final ArrayList<BakedQuad> quads = new ArrayList<>(MAX_QUADS);
    final FloatBuffer data;
    private int rows;

    ModelSurfaces(int capacity) {
        data = BufferUtils.createFloatBuffer(capacity * WIDTH * 2);
    }

    int rows() { return rows; }

    void clear() {
        rows = 0;
        variants.clear();
        quads.clear();
    }

    void write(Minecraft mc, BlockPos pos, RandomSource random, ShortBuffer faces, int index, boolean plant) {
        try {
            BlockState state = mc.level.getBlockState(pos);
            var model = mc.getBlockRenderer().getBlockModel(state);
            long seed = state.getSeed(pos);
            quads.clear();
            // У цветов обе стороны обычно без cullface, у листвы — по направлениям.
            for (int i = -1; i < DIRECTIONS.length; i++) {
                random.setSeed(seed);
                var part = model.getQuads(state, i < 0 ? null : DIRECTIONS[i], random);
                if (quads.size() + part.size() > MAX_QUADS) return;
                for (int j = 0; j < part.size(); j++) quads.add(part.get(j));
            }
            if (quads.isEmpty()) return;
            Surface surface = variants.get(quads);
            if (surface == null) {
                if (variants.size() >= 4096) return;
                surface = encode();
                variants.put(List.copyOf(quads), surface);
            }
            if (surface == SKIP) return;
            int rgb = surface.mask == 0 ? 0xFFFFFF
                    : mc.getBlockColors().getColor(state, mc.level, pos, surface.tint) & 0xFFFFFF;
            Vec3 off = state.getOffset(mc.level, pos);
            if (Math.abs(off.x) > 0.5 || Math.abs(off.z) > 0.5 || Math.abs(off.y) > 0.5) return;
            int x = 64 + (int) Math.round(off.x * 120);
            int z = 64 + (int) Math.round(off.z * 120);
            int y = 512 + (int) Math.round(off.y * 600);
            // У неполного блока свободны все 6 записей R16UI. Помечаем
            // каждую, чтобы её нельзя было принять за номер грани куба.
            faces.put(index,     (short) (TAG | (plant ? PLANT : 0) | surface.first));
            faces.put(index + 1, (short) (TAG | surface.mask));
            faces.put(index + 2, (short) (TAG | (z << 7) | x));
            faces.put(index + 3, (short) (TAG | (surface.count << 10) | y));
            faces.put(index + 4, (short) (TAG | (rgb & 4095)));
            faces.put(index + 5, (short) (TAG | (rgb >>> 12)));
        } catch (RuntimeException unsupported) {
            // Сторонняя модель может требовать собственные данные рендера.
            // Нулевые записи оставляют цвет кадра только у этого блока.
        }
    }

    private Surface encode() {
        int count = quads.size();
        if (rows + count > data.capacity() / (WIDTH * 2)) return SKIP;
        int mask = 0, tint = -1;
        for (int i = 0; i < count; i++) {
            BakedQuad q = quads.get(i);
            if (q.isTinted()) {
                if (mask != 0 && tint != q.getTintIndex()) return SKIP;
                tint = q.getTintIndex();
                mask |= 1 << i;
            }
            if (!encodeQuad(q.getVertices(), (rows + i) * WIDTH * 2)) return SKIP;
        }
        int first = rows;
        rows += count;
        return new Surface(first, count, mask, tint);
    }

    private static float value(int[] v, int i) { return Float.intBitsToFloat(v[i]); }

    private static Vec3 point(int[] v, int i) {
        return new Vec3(value(v, i), value(v, i + 1), value(v, i + 2));
    }

    private void plane(int at, Vec3 dir, Vec3 a) {
        data.put(at, (float) dir.x);
        data.put(at + 1, (float) dir.y);
        data.put(at + 2, (float) dir.z);
        data.put(at + 3, (float) -dir.dot(a));
    }

    private boolean encodeQuad(int[] v, int at) {
        if (v.length != 32) return false;
        Vec3 a = point(v, 0);
        Vec3 u = point(v, 8).subtract(a), w = point(v, 24).subtract(a);
        Vec3 cross = u.cross(w);
        double area2 = cross.dot(cross);
        if (!Double.isFinite(area2) || area2 < 1e-10
                || !(point(v, 16).distanceToSqr(a.add(u).add(w)) < 1e-7)) return false;
        // Три скалярных произведения на GPU дают расстояние до плоскости
        // и локальные координаты вдоль сторон, в том числе у наклонных моделей.
        plane(at, cross.scale(1.0 / Math.sqrt(area2)), a);
        plane(at + 4, w.cross(cross).scale(1.0 / area2), a);
        plane(at + 8, cross.cross(u).scale(1.0 / area2), a);
        for (int i = 0; i < 2; i++) {
            float s = value(v, 4 + i), b = value(v, 12 + i), d = value(v, 28 + i);
            float c = value(v, 20 + i);
            if (!(Math.abs(s + c - b - d) < 1e-5F) || Math.min(Math.min(s, b), Math.min(c, d)) < 0
                    || Math.max(Math.max(s, b), Math.max(c, d)) > 1) return false;
            data.put(at + 12 + i, s);
            data.put(at + 14 + i, b);
            data.put(at + 16 + i, d);
        }
        return true;
    }
}
