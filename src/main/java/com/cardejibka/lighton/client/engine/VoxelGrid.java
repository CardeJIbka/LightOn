package com.cardejibka.lighton.client.engine;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.BufferUtils;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** Окно 256 × 64 × 256. Адрес секции в текстуре зависит от мировых координат,
 * поэтому при ходьбе заменяются только вошедшие в окно секции. */
final class VoxelGrid {
    static final int SIZE = 256, HEIGHT = 64;
    static final int SIDE = 16;
    static final int NX = SIZE / SIDE, NY = HEIGHT / SIDE;
    private static final int BUDGET = 20;
    private static final int BYTES = SIDE * SIDE * SIDE * 3;

    static final class Tile {
        final ByteBuffer data = BufferUtils.createByteBuffer(BYTES);
        SectionPos pos;
        LevelChunkSection section;
        DataLayer block, sky;
        List<StaticLights.Emitter> emitters = List.of();
        boolean dirty, relight, valid, upload;
        double priority;
    }

    final Tile[] tiles = new Tile[NX * NY * NX];
    final List<StaticLights.Emitter> emitters = new ArrayList<>();
    final ByteBuffer unknown = BufferUtils.createByteBuffer(BYTES);
    private final Tile[] nearest = new Tile[BUDGET + 1];
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    BlockPos origin = BlockPos.ZERO;
    private ClientLevel world;
    private int refresh;
    private boolean vanilla;
    long revision;
    boolean ready, warming;

    VoxelGrid() {
        for (int i = 0; i < tiles.length; i++) tiles[i] = new Tile();
        // Не позволяем свету проходить через ещё не прочитанные стены после телепортации.
        for (int i = 0; i < BYTES; i += 3) {
            unknown.put(i, (byte) BlockShapes.FULL).put(i + 2, (byte) BlockShapes.SOLID);
        }
    }

    void reset() {
        if (world == null) return;
        world = null;
        ready = warming = false;
        emitters.clear();
        for (Tile t : tiles) {
            t.pos = null;
            t.section = null;
            t.block = t.sky = null;
            t.emitters = List.of();
            t.valid = t.dirty = t.relight = t.upload = false;
        }
        revision++;
    }

    private Tile tile(int x, int y, int z) {
        return tiles[((z & (NX - 1)) * NY + (y & (NY - 1))) * NX + (x & (NX - 1))];
    }

    enum SurfaceType { NONE, CUBE, PLANT, PARTIAL }

    SurfaceType surfaceType(int x, int y, int z) {
        Tile t = tile(x >> 4, y >> 4, z >> 4);
        if (!t.valid || t.pos.x() != (x >> 4) || t.pos.y() != (y >> 4) || t.pos.z() != (z >> 4))
            return SurfaceType.NONE;
        int i = (((z & 15) * 16 + (y & 15)) * 16 + (x & 15)) * 3;
        int flags = t.data.get(i + 2);
        if ((flags & BlockShapes.FOLIAGE) != 0) return SurfaceType.PLANT;
        if ((flags & BlockShapes.TINT) != 0) return SurfaceType.NONE;
        int shape = t.data.get(i) & 255;
        if (shape == BlockShapes.FULL) return SurfaceType.CUBE;
        return shape > BlockShapes.FULL ? SurfaceType.PARTIAL : SurfaceType.NONE;
    }

    boolean full(int x, int y, int z) {
        return surfaceType(x, y, z) == SurfaceType.CUBE;
    }

    boolean covers(ClientLevel level, Vec3 cam) {
        if (world != level || !ready) return false;
        double x = cam.x - origin.getX(), y = cam.y - origin.getY(), z = cam.z - origin.getZ();
        return x >= 32 && x < SIZE - 32 && y >= 12 && y < HEIGHT - 12 && z >= 32 && z < SIZE - 32;
    }

    void changed(BlockPos p) {
        if (world == null) return;
        int x = p.getX() >> 4, y = p.getY() >> 4, z = p.getZ() >> 4;
        Tile t = tile(x, y, z);
        if (t.pos != null && t.pos.x() == x && t.pos.y() == y && t.pos.z() == z) t.dirty = true;
    }

    boolean tick(ClientLevel level, Vec3 camera, boolean includeVanilla) {
        if (world != level || vanilla != includeVanilla) {
            reset();
            world = level;
            vanilla = includeVanilla;
        }
        BlockPos eye = BlockPos.containing(camera);
        int sx = ((eye.getX() + 8) >> 4) - NX / 2;
        int sy = ((eye.getY() + 8) >> 4) - NY / 2;
        int sz = ((eye.getZ() + 8) >> 4) - NX / 2;
        origin = new BlockPos(sx << 4, sy << 4, sz << 4);
        var engine = level.getLightEngine();
        var blocks = engine.getLayerListener(LightLayer.BLOCK);
        var sky = engine.getLayerListener(LightLayer.SKY);
        int pending = 0;
        boolean changed = false;
        for (int z = sz; z < sz + NX; z++) for (int x = sx; x < sx + NX; x++) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
            for (int y = sy; y < sy + NY; y++) {
                Tile t = tile(x, y, z);
                int index = level.getSectionIndexFromSectionY(y);
                LevelChunkSection section = chunk == null || index < 0 || index >= chunk.getSections().length
                        ? null : chunk.getSection(index);
                if (t.pos == null || t.pos.x() != x || t.pos.y() != y || t.pos.z() != z || section != t.section) {
                    t.pos = SectionPos.of(x, y, z);
                    t.section = section;
                    t.valid = t.dirty = false;
                    t.emitters = List.of();
                    t.upload = true;
                    changed = true;
                }
                DataLayer b = blocks.getDataLayerData(t.pos);
                DataLayer s = sky.getDataLayerData(t.pos);
                t.relight |= b != t.block || s != t.sky;
                if (t.valid && !t.dirty && !t.relight) continue;
                t.block = b;
                t.sky = s;
                double dx = (x << 4) + 8 - camera.x, dy = (y << 4) + 8 - camera.y, dz = (z << 4) + 8 - camera.z;
                t.priority = dx * dx + dy * dy + dz * dz - (t.dirty ? 4096.0 : 0.0);
                if (x == (eye.getX() >> 4) && y == (eye.getY() >> 4) && z == (eye.getZ() >> 4)) t.priority = -8192;
                // Ограничиваем работу на тик. Отложенные секции сохраняют свои флаги.
                int j = Math.min(pending, BUDGET);
                while (j > 0 && nearest[j - 1].priority > t.priority) {
                    nearest[j] = nearest[j - 1];
                    j--;
                }
                nearest[j] = t;
                pending++;
            }
        }
        // Страховка для модов, меняющих содержимое секции на месте без sendBlockUpdated.
        if (pending == 0) {
            nearest[pending++] = tiles[refresh];
            refresh = (refresh + 1) % tiles.length;
        }
        for (int i = 0; i < Math.min(pending, BUDGET); i++) {
            Tile t = nearest[i];
            if (read(level, t)) {
                t.upload = true;
                changed = true;
            }
            t.valid = true;
            t.dirty = t.relight = false;
        }
        if (changed) {
            emitters.clear();
            if (vanilla) for (Tile t : tiles) if (!t.emitters.isEmpty()) emitters.addAll(t.emitters);
            revision++;
        }
        warming = pending > BUDGET;
        ready = tile(eye.getX() >> 4, eye.getY() >> 4, eye.getZ() >> 4).valid;
        return changed;
    }

    private boolean read(ClientLevel level, Tile t) {
        int x0 = t.pos.minBlockX(), y0 = t.pos.minBlockY(), z0 = t.pos.minBlockZ();
        boolean empty = t.section == null || t.section.hasOnlyAir();
        StaticLights local = vanilla && !empty ? new StaticLights() : null;
        boolean changed = !t.valid;
        int i = 0;
        for (int z = 0; z < SIDE; z++) for (int y = 0; y < SIDE; y++) for (int x = 0; x < SIDE; x++) {
            cursor.set(x0 + x, y0 + y, z0 + z);
            int info = 0;
            if (!empty) {
                BlockState state = t.section.getBlockState(x, y, z);
                if (!state.isAir()) {
                    info = BlockShapes.of(level, cursor, state);
                    if (local != null && (info & (BlockShapes.GLOWING << 8)) != 0) local.add(level, cursor, state);
                }
            }
            int b = t.block == null ? 0 : t.block.get(x, y, z);
            int s = t.sky == null ? level.getBrightness(LightLayer.SKY, cursor) : t.sky.get(x, y, z);
            byte light = (byte) (b | s << 4);
            byte flags = (byte) (info >> 8);
            if (t.data.get(i) != (byte) info || t.data.get(i + 1) != light || t.data.get(i + 2) != flags) {
                t.data.put(i, (byte) info).put(i + 1, light).put(i + 2, flags);
                changed = true;
            }
            i += 3;
        }
        List<StaticLights.Emitter> lights = local == null ? List.of() : local.finish();
        changed |= !lights.equals(t.emitters);
        t.emitters = lights;
        return changed;
    }

    // Снимок для фоновой задачи. Сам мир всегда читается в клиентском потоке.
    void copyGeometry(BlockPos start, int size, int height, byte[] shapes, byte[] flags) {
        int i = 0;
        for (int z = start.getZ(); z < start.getZ() + size; z++) {
            for (int y = start.getY(); y < start.getY() + height; y++) {
                for (int x = start.getX(); x < start.getX() + size; x += SIDE) {
                    Tile t = tile(x >> 4, y >> 4, z >> 4);
                    ByteBuffer data = t.valid ? t.data : unknown;
                    int at = ((z & 15) * 16 + (y & 15)) * 16 * 3;
                    for (int k = 0; k < SIDE; k++, at += 3) {
                        shapes[i] = data.get(at);
                        // Тип растения не должен окрашивать отражённый свет как стекло.
                        byte f = data.get(at + 2);
                        flags[i++] = (f & BlockShapes.FOLIAGE) != 0 ? (byte) BlockShapes.FOLIAGE : f;
                    }
                }
            }
        }
    }
}
