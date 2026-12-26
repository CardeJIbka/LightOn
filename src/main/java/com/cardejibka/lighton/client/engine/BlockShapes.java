package com.cardejibka.lighton.client.engine;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.FlowerBlock;
import net.minecraft.world.level.block.HalfTransparentBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.BambooStalkBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.StainedGlassBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.TintedGlassBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.lwjgl.BufferUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

final class BlockShapes {
    static final int NONE = 0;
    static final int FULL = 1;
    static final int TINT = 31;
    static final int FOLIAGE = 32;
    // Для растений вместо цвета стекла храним тип растения.
    // У прочей листвы младшие биты нулевые.
    static final int GRASS = FOLIAGE | 1;
    static final int FLOWER = FOLIAGE | 3;
    static final int SOLID = 64;
    static final int GLOWING = 128;

    static final int WIDTH = 33;
    private static final int MAX_BOXES = 16;
    static final int ROWS = 256;

    static final ByteBuffer table = BufferUtils.createByteBuffer(WIDTH * ROWS * 3);
    static boolean dirty = true;
    static final int[] faces = new int[ROWS];
    static {
        faces[FULL] = 63;
    }

    private static final Map<String, Integer> ids = new HashMap<>();
    private static final IdentityHashMap<BlockState, Integer> cache = new IdentityHashMap<>();

    private BlockShapes() {
    }

    static int of(ClientLevel level, BlockPos pos, BlockState state) {
        Integer known = cache.get(state);
        if (known == null) {
            known = compute(level, pos, state);
            cache.put(state, known);
        }
        return known;
    }

    private static int compute(ClientLevel level, BlockPos pos, BlockState state) {
        if (state.isAir()) {
            return NONE;
        }
        if (state.getLightEmission(level, pos) >= StaticLights.MIN_EMISSION) {
            return GLOWING << 8;
        }
        if (state.getBlock() instanceof StainedGlassBlock glass) {
            return FULL | (1 + glass.getColor().getId()) << 8;
        }
        if (state.getBlock() instanceof StainedGlassPaneBlock pane) {
            return register(state.getShape(level, pos)) | (1 + pane.getColor().getId()) << 8;
        }
        // Коллизия рыхлого снега зависит от сущности. Для света это
        // непрозрачный куб. Один слой обычного снега тоже видим при
        // пустой коллизии, но сохраняет свою реальную высоту.
        if (state.is(Blocks.POWDER_SNOW) || state.getBlock() instanceof TintedGlassBlock) {
            return FULL | SOLID << 8;
        }
        if (state.getBlock() instanceof PointedDripstoneBlock || state.getBlock() instanceof BambooStalkBlock) {
            return FOLIAGE << 8;
        }
        if (state.getBlock() instanceof FlowerBlock) return FLOWER << 8;
        if (state.is(Blocks.SHORT_GRASS) || state.is(Blocks.TALL_GRASS)) return GRASS << 8;
        if (state.getBlock() instanceof LeavesBlock) {
            return FOLIAGE << 8;
        }
        if (state.getBlock() instanceof FenceBlock) {
            return register(fence(state));
        }
        if (state.getBlock() instanceof FenceGateBlock) {
            return register(gate(state));
        }
        if (state.getBlock() instanceof HalfTransparentBlock
                || state.getBlock() instanceof IronBarsBlock && !state.is(Blocks.IRON_BARS)) {
            return NONE;
        }
        VoxelShape shape = state.getShape(level, pos);
        if ((state.getBlock() instanceof DoorBlock || state.getBlock() instanceof TrapDoorBlock) && !shape.isEmpty()) {
            return register(cutout(state, shape.bounds()));
        }
        if (shape.isEmpty()) {
            return NONE;
        }
        if (!state.is(Blocks.SNOW) && state.getCollisionShape(level, pos).isEmpty()) {
            return FOLIAGE << 8;
        }
        double volume = 0.0D;
        for (AABB b : shape.toAabbs()) {
            volume += b.getXsize() * b.getYsize() * b.getZsize();
        }
        if (volume > 0.999D) {
            return state.canOcclude() ? FULL | SOLID << 8 : NONE;
        }
        return register(shape);
    }

    private static List<AABB> cutout(BlockState state, AABB slab) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        String name = id.getPath().replace("waxed_", "");
        if (state.getBlock() instanceof DoorBlock) {
            name += state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER ? "_top" : "_bottom";
        }
        ResourceLocation texture = ResourceLocation.fromNamespaceAndPath(id.getNamespace(), "textures/block/" + name + ".png");
        boolean[][] solid = new boolean[16][16];
        boolean holes = false;
        Optional<Resource> resource = Minecraft.getInstance().getResourceManager().getResource(texture);
        if (resource.isEmpty()) {
            return List.of(slab);
        }
        try (InputStream in = resource.get().open(); NativeImage image = NativeImage.read(in)) {
            int w = image.getWidth();
            for (int v = 0; v < 16; v++) {
                for (int u = 0; u < 16; u++) {
                    int x = Math.min(w - 1, (u * w + w / 2) / 16);
                    int y = Math.min(image.getHeight() - 1, (v * w + w / 2) / 16);
                    solid[v][u] = (image.getPixelRGBA(x, y) >>> 24) > 127;
                    holes |= !solid[v][u];
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            return List.of(slab);
        }
        if (!holes) {
            return List.of(slab);
        }
        boolean flat = slab.getYsize() < 0.5D;
        boolean alongX = slab.getXsize() >= slab.getZsize();
        List<AABB> out = new ArrayList<>();
        for (int v = 0; v < 16; v++) {
            for (int u = 0; u < 16; u++) {
                if (!solid[v][u]) {
                    continue;
                }
                int u1 = u;
                while (u1 < 16 && solid[v][u1]) u1++;
                int v1 = v + 1;
                boolean full = true;
                while (v1 < 16 && full) {
                    for (int k = u; k < u1; k++) full &= solid[v1][k];
                    if (full) v1++;
                }
                for (int b = v; b < v1; b++) {
                    for (int a = u; a < u1; a++) solid[b][a] = false;
                }
                double a0 = u / 16.0D, a1 = u1 / 16.0D;
                if (flat) {
                    out.add(new AABB(a0, slab.minY, v / 16.0D, a1, slab.maxY, v1 / 16.0D));
                } else if (alongX) {
                    out.add(new AABB(a0, 1.0D - v1 / 16.0D, slab.minZ, a1, 1.0D - v / 16.0D, slab.maxZ));
                } else {
                    out.add(new AABB(slab.minX, 1.0D - v1 / 16.0D, a0, slab.maxX, 1.0D - v / 16.0D, a1));
                }
            }
        }
        return out.isEmpty() || out.size() > MAX_BOXES ? List.of(slab) : out;
    }

    private static List<AABB> fence(BlockState state) {
        List<AABB> out = new ArrayList<>();
        out.add(box(6, 0, 6, 10, 16, 10));
        for (int y : new int[]{6, 12}) {
            if (state.getValue(BlockStateProperties.NORTH)) out.add(box(7, y, 0, 9, y + 3, 6));
            if (state.getValue(BlockStateProperties.SOUTH)) out.add(box(7, y, 10, 9, y + 3, 16));
            if (state.getValue(BlockStateProperties.WEST)) out.add(box(0, y, 7, 6, y + 3, 9));
            if (state.getValue(BlockStateProperties.EAST)) out.add(box(10, y, 7, 16, y + 3, 9));
        }
        return out;
    }

    private static List<AABB> gate(BlockState state) {
        boolean alongX = state.getValue(BlockStateProperties.HORIZONTAL_FACING).getStepX() == 0;
        List<AABB> out = new ArrayList<>();
        out.add(gatePart(alongX, 0, 5, 2, 16));
        out.add(gatePart(alongX, 14, 5, 16, 16));
        if (!state.getValue(BlockStateProperties.OPEN)) {
            out.add(gatePart(alongX, 6, 6, 10, 15));
            out.add(gatePart(alongX, 2, 6, 14, 9));
            out.add(gatePart(alongX, 2, 12, 14, 15));
        }
        return out;
    }

    private static AABB gatePart(boolean alongX, int from, int y0, int to, int y1) {
        return alongX ? box(from, y0, 7, to, y1, 9) : box(7, y0, from, 9, y1, to);
    }

    private static AABB box(int x0, int y0, int z0, int x1, int y1, int z1) {
        return new AABB(x0 / 16.0D, y0 / 16.0D, z0 / 16.0D, x1 / 16.0D, y1 / 16.0D, z1 / 16.0D);
    }

    private static int coveredFaces(byte[] row, int count) {
        int result = 0;
        for (int face = 0; face < 6; face++) {
            int axis = face >> 1;
            int side = (face & 1) == 0 ? 0 : 16;
            int u = (axis + 1) % 3, v = (axis + 2) % 3;
            boolean[] cover = new boolean[256];
            for (int i = 0; i < count; i++) {
                int o = 3 + i * 6;
                if (row[o + axis + (side == 0 ? 0 : 3)] != side) {
                    continue;
                }
                for (int a = row[o + u]; a < row[o + u + 3]; a++) {
                    for (int b = row[o + v]; b < row[o + v + 3]; b++) {
                        cover[a * 16 + b] = true;
                    }
                }
            }
            boolean all = true;
            for (boolean c : cover) {
                all &= c;
            }
            if (all) {
                result |= 1 << face;
            }
        }
        return result;
    }

    private static int register(VoxelShape shape) {
        return register(shape.toAabbs());
    }

    private static int register(List<AABB> boxes) {
        int count = Math.min(MAX_BOXES, boxes.size());
        if (count == 0) {
            return NONE;
        }
        byte[] row = new byte[WIDTH * 3];
        row[0] = (byte) count;
        for (int i = 0; i < count; i++) {
            AABB b = boxes.get(i);
            double[] v = {b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ};
            for (int k = 0; k < 6; k++) {
                row[3 + i * 6 + k] = (byte) Math.max(0, Math.min(16, Math.round(v[k] * 16.0D)));
            }
        }
        String key = java.util.Arrays.toString(row);
        Integer id = ids.get(key);
        if (id == null) {
            id = ids.size() + 2;
            if (id >= ROWS) {
                return FULL;
            }
            ids.put(key, id);
            faces[id] = coveredFaces(row, count);
            for (int i = 0; i < row.length; i++) {
                table.put(id * WIDTH * 3 + i, row[i]);
            }
            dirty = true;
        }
        return id;
    }
}
