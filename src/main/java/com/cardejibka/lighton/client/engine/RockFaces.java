package com.cardejibka.lighton.client.engine;

import com.cardejibka.lighton.LightOn;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.HashMap;
import java.util.IdentityHashMap;

/** Локальная таблица открытых граней. Читаем UV из выбранного игрой варианта
 * куба и берём исходный цвет из текущего атласа, в том числе из ресурспака. */
final class RockFaces {
    // 32 блока при максимальной фокусировке плюс запас на движение.
    private static final int SIDE = 72, ROWS = 4096;
    private static final short[] EMPTY_SLICE = new short[SIDE * SIDE * 6];
    // В строке RG32F храним два набора по 3 UV и пару цветов RGB24.
    // Старший бит в R16UI позволяет простым граням пропустить чтение цветов.
    private static final int WIDTH = 7, EXTENDED = 0x8000;
    private record Layers(BakedQuad base, BakedQuad overlay, int baseRGB, int overlayRGB) {}
    private static final Direction[] DIR = {Direction.EAST, Direction.WEST, Direction.UP,
            Direction.DOWN, Direction.SOUTH, Direction.NORTH};
    private final ShortBuffer faces = BufferUtils.createShortBuffer(SIDE * SIDE * SIDE * 6);
    private final FloatBuffer uv = BufferUtils.createFloatBuffer(ROWS * WIDTH * 2);
    private final IdentityHashMap<BakedQuad, Integer> rows = new IdentityHashMap<>();
    private final HashMap<Layers, Integer> layered = new HashMap<>();
    private int rowCount;
    private final RandomSource random = RandomSource.create(0L);
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    private final ModelSurfaces models = new ModelSurfaces(ROWS);
    private boolean includeModels;
    private Object generation;
    private BlockPos origin;
    private int faceTex, uvTex, atlas;
    private boolean dirty, warming, disabled, ready;
    private BlockPos next;
    private int slice, step, warmTicks;

    private void clearRows() {
        rows.clear();
        layered.clear();
        rowCount = 0;
        models.clear();
    }

    void reset() {
        origin = null;
        warmTicks = 0;
        clearRows();
        generation = null;
        next = null;
        ready = disabled = false;
    }

    void changed(BlockPos p) {
        if (inside(origin, p) || inside(next, p)) dirty = true;
    }

    private static boolean inside(BlockPos o, BlockPos p) {
        return o != null && Math.abs(p.getX() - o.getX() - SIDE / 2) <= SIDE / 2 + 1
                && Math.abs(p.getY() - o.getY() - SIDE / 2) <= SIDE / 2 + 1
                && Math.abs(p.getZ() - o.getZ() - SIDE / 2) <= SIDE / 2 + 1;
    }

    boolean needsModels() {
        return !disabled && !includeModels && LightEngine.darknessMaterials();
    }

    void update(VoxelGrid grid, Vec3 cam) {
        if (!grid.ready || disabled) return;
        if (DeepColor.active && !LightEngine.darknessMaterials()) {
            ready = includeModels = false;
            next = origin = null;
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Object model = mc.getModelManager().getMissingModel();
        boolean wantModels = LightEngine.shaderPackInUse() || LightEngine.darknessMaterials();
        if (generation != model || includeModels != wantModels) {
            includeModels = wantModels;
            generation = model;
            next = null;
            origin = null;
            ready = false;
        }
        double drift = origin == null ? Double.MAX_VALUE : Math.max(Math.abs(cam.x - origin.getX() - SIDE / 2),
                Math.max(Math.abs(cam.y - origin.getY() - SIDE / 2), Math.abs(cam.z - origin.getZ() - SIDE / 2)));
        if (drift > 20) {
            origin = null;
            ready = false;
        }
        // Ближние секции загружаются первыми. Не ждём готовности
        // всех дальних чанков, чтобы окрасить конец луча после входа в мир.
        if (warming && grid.warming && ++warmTicks == 5) dirty = true;
        if (!grid.warming) warmTicks = 0;
        if (next == null) {
            if (origin != null && !dirty && !(warming && !grid.warming) && drift < 5) return;
            // Цвет одного и того же квада зависит от биома. Не копим цвета
            // пройденных участков. На GPU до конца сканирования остаётся старая пара таблиц.
            clearRows();
            step = dirty ? 12 : 8;
            warming = grid.warming;
            dirty = false;
            slice = 0;
            next = BlockPos.containing(cam).offset(-SIDE / 2, -SIDE / 2, -SIDE / 2);
        }
        try {
            int end = origin == null ? SIDE : Math.min(SIDE, slice + step);
            for (; slice < end; slice++) scan(mc, grid, slice);
            if (slice < SIDE) return;
            origin = next;
            next = null;
            ready = rowCount > 0 || models.rows() > 0;
            if (ready) {
                atlas = mc.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getId();
                upload();
            }
        } catch (RuntimeException e) {
            disabled = true;
            ready = false;
            LightOn.LOGGER.warn("LightOn: block UVs unavailable, using frame color", e);
        }
    }

    private void scan(Minecraft mc, VoxelGrid grid, int z) {
        // Обнуляем слой одной копией. Не опрашиваем модели в дальних углах куба.
        int start = z * EMPTY_SLICE.length;
        faces.put(start, EMPTY_SLICE);
        double dz = z + 0.5 - SIDE / 2;
        for (int y = 0; y < SIDE; y++) {
            double dy = y + 0.5 - SIDE / 2;
            double remaining = SIDE * SIDE * 0.25 - dz * dz - dy * dy;
            if (remaining <= 0.0) continue;
            int span = (int) Math.ceil(Math.sqrt(remaining));
            int left = SIDE / 2 - span;
            int idx = start + (y * SIDE + left) * 6;
            for (int x = left; x < SIDE - left; x++, idx += 6) {
                int wx = next.getX() + x, wy = next.getY() + y, wz = next.getZ() + z;
                VoxelGrid.SurfaceType type = grid.surfaceType(wx, wy, wz);
                if (type == VoxelGrid.SurfaceType.CUBE) {
                    BlockState state = null;
                    for (int side = 0; side < 6; side++) {
                        Direction d = DIR[side];
                        if (grid.full(wx + d.getStepX(), wy + d.getStepY(), wz + d.getStepZ())) continue;
                        if (state == null) {
                            pos.set(wx, wy, wz);
                            state = mc.level.getBlockState(pos);
                        }
                        random.setSeed(state.getSeed(pos));
                        var baked = mc.getBlockRenderer().getBlockModel(state);
                        var quads = baked.getQuads(state, d, random);
                        if (quads.size() > 2) continue;
                        BakedQuad base = quads.isEmpty() ? null : quads.get(0);
                        BakedQuad overlay = quads.size() == 2 ? quads.get(1) : null;
                        // У модели без cullface квады лежат в общем списке.
                        if (base == null) {
                            random.setSeed(state.getSeed(pos));
                            for (var q : baked.getQuads(state, null, random)) {
                                if (q.getDirection() != d) continue;
                                if (base == null) base = q;
                                else if (overlay == null) overlay = q;
                                else { base = null; break; }
                            }
                            if (base == null) continue;
                        }
                        int row = overlay == null && !base.isTinted()
                                ? plainRow(base, side) : layeredRow(mc, state, side, base, overlay);
                        faces.put(idx + side, (short) row);
                    }
                } else if (includeModels && type != VoxelGrid.SurfaceType.NONE) {
                    pos.set(wx, wy, wz);
                    models.write(mc, pos, random, faces, idx, type == VoxelGrid.SurfaceType.PLANT);
                }
            }
        }
    }

    private int plainRow(BakedQuad base, int side) {
        Integer known = rows.get(base);
        if (known != null) return known;
        if (rowCount >= ROWS - 1) return 0;
        int row = encode(base, side, (rowCount + 1) * WIDTH * 2) ? ++rowCount : 0;
        rows.put(base, row);
        return row;
    }

    private int tint(Minecraft mc, BlockState state, BakedQuad quad) {
        if (!quad.isTinted()) return 0xFFFFFF;
        return mc.getBlockColors().getColor(state, mc.level, pos, quad.getTintIndex()) & 0xFFFFFF;
    }

    private int layeredRow(Minecraft mc, BlockState state, int side, BakedQuad base, BakedQuad overlay) {
        int first, second;
        try {
            first = tint(mc, state, base);
            second = overlay == null ? -1 : tint(mc, state, overlay);
        } catch (RuntimeException unsupportedTint) {
            // Ошибка обработчика цвета стороннего блока не отключает остальные грани.
            return 0;
        }
        Layers key = new Layers(base, overlay, first, second);
        Integer known = layered.get(key);
        if (known != null) return known;
        if (rowCount >= ROWS - 1) return 0;
        int at = (rowCount + 1) * WIDTH * 2;
        int row = 0;
        if (encode(base, side, at) && (overlay == null || encode(overlay, side, at + 6))) {
            uv.put(at + 12, first);
            uv.put(at + 13, second);
            row = EXTENDED | ++rowCount;
        }
        layered.put(key, row);
        return row;
    }

    private boolean encode(BakedQuad quad, int side, int at) {
        int[] v = quad.getVertices();
        if (v.length != 32) return false;
        int axis = side / 2, s = axis == 0 ? 1 : 0, t = axis == 2 ? 1 : 2;
        int mask = 0;
        for (int i = 0; i < v.length; i += 8) {
            float x = Float.intBitsToFloat(v[i + s]), y = Float.intBitsToFloat(v[i + t]);
            float h = Float.intBitsToFloat(v[i + axis]);
            if (Math.abs(h - (1 - side % 2)) > 0.0001F || Math.abs(Math.abs(x - 0.5F) - 0.5F) > 0.0001F
                    || Math.abs(Math.abs(y - 0.5F) - 0.5F) > 0.0001F) return false;
            int corner = (x > 0.5F ? 1 : 0) + (y > 0.5F ? 2 : 0);
            mask |= 1 << corner;
            if (corner != 3) {
                uv.put(at + corner * 2, Float.intBitsToFloat(v[i + 4]));
                uv.put(at + corner * 2 + 1, Float.intBitsToFloat(v[i + 5]));
            }
        }
        return mask == 15;
    }

    private void upload() {
        int old2d = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try (GlScope.Upload ignored = new GlScope.Upload()) {
            if (uvTex == 0) uvTex = LightEngine.texture2d(WIDTH + ModelSurfaces.WIDTH, ROWS, GL30.GL_RG32F, GL30.GL_RG,
                    GL11.GL_FLOAT, GL11.GL_NEAREST);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, uvTex);
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, WIDTH, rowCount + 1, GL30.GL_RG, GL11.GL_FLOAT, uv);
            if (models.rows() > 0)
                GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, WIDTH, 0, ModelSurfaces.WIDTH,
                        models.rows(), GL30.GL_RG, GL11.GL_FLOAT, models.data);
            if (faceTex == 0) {
                faceTex = LightEngine.volume(GL11.GL_NEAREST);
                GL12.glTexImage3D(GL12.GL_TEXTURE_3D, 0, GL30.GL_R16UI, SIDE * 6, SIDE, SIDE,
                        0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_SHORT, 0L);
            }
            GL11.glBindTexture(GL12.GL_TEXTURE_3D, faceTex);
            GL12.glTexSubImage3D(GL12.GL_TEXTURE_3D, 0, 0, 0, 0, SIDE * 6, SIDE, SIDE,
                    GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_SHORT, faces);
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, old2d);
        }
    }

    void bind() {
        if (!ready) return;
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + 11);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, faceTex);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + 12);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, uvTex);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + 13);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, atlas);
    }

    void uniform(int loc, Vec3 cam) {
        if (!ready || (DeepColor.active && !LightEngine.darknessMaterials())) GL20.glUniform4f(loc, 0, 0, 0, 0);
        else GL20.glUniform4f(loc, (float) (origin.getX() - cam.x), (float) (origin.getY() - cam.y),
                (float) (origin.getZ() - cam.z), SIDE);
    }
}
