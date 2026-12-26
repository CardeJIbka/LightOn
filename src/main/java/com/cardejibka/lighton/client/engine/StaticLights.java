package com.cardejibka.lighton.client.engine;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class StaticLights {
    static final int MIN_EMISSION = 5;

    record Emitter(BlockPos pos, Block block, Vec3 at, LightColors.Glow glow) {
    }

    private record Key(Block block, int x, int y, int z) {
    }

    private final List<Emitter> single = new ArrayList<>();
    private final Map<Key, List<Emitter>> groups = new HashMap<>();

    void add(ClientLevel level, BlockPos pos, BlockState state) {
        if (state.isAir()) {
            return;
        }
        int light = state.getLightEmission(level, pos);
        if (light < MIN_EMISSION || !exposed(level, pos, state)) {
            return;
        }
        double x = 0.5D, y = 0.5D, z = 0.5D;
        boolean big = state.canOcclude() || !state.getFluidState().isEmpty()
                || state.is(Blocks.GLOW_LICHEN) || state.is(Blocks.CAVE_VINES) || state.is(Blocks.CAVE_VINES_PLANT)
                || state.is(Blocks.FIRE) || state.is(Blocks.NETHER_PORTAL);
        Block block = state.getBlock();
        if (block == Blocks.WALL_TORCH || block == Blocks.SOUL_WALL_TORCH || block == Blocks.REDSTONE_WALL_TORCH) {
            Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            x -= facing.getStepX() * 0.23D;
            z -= facing.getStepZ() * 0.23D;
            y = 0.90D;
        } else if (block == Blocks.TORCH || block == Blocks.SOUL_TORCH || block == Blocks.REDSTONE_TORCH) {
            y = 0.72D;
        } else if (state.hasProperty(BlockStateProperties.HANGING)) {
            y = state.getValue(BlockStateProperties.HANGING) ? 0.35D : 0.28D;
        } else if (!state.getFluidState().isEmpty()) {
            y = 1.15D;
        } else if (!state.canOcclude()) {
            y = 0.55D;
        }
        BlockPos at = pos.immutable();
        Emitter e = new Emitter(at, block, new Vec3(at.getX() + x, at.getY() + y, at.getZ() + z),
                LightColors.of(block, light));
        if (big) {
            groups.computeIfAbsent(new Key(block, at.getX() >> 2, at.getY() >> 2, at.getZ() >> 2),
                    k -> new ArrayList<>()).add(e);
        } else {
            single.add(e);
        }
    }

    private static boolean exposed(ClientLevel level, BlockPos pos, BlockState state) {
        if (!state.getFluidState().isEmpty()) {
            BlockState above = level.getBlockState(pos.above());
            return above.getFluidState().isEmpty() && !above.canOcclude();
        }
        if (!state.canOcclude()) {
            return true;
        }
        for (Direction d : Direction.values()) {
            if (!level.getBlockState(pos.relative(d)).canOcclude()) {
                return true;
            }
        }
        return false;
    }

    List<Emitter> finish() {
        for (List<Emitter> group : groups.values()) {
            Vec3 middle = Vec3.ZERO;
            for (Emitter e : group) {
                middle = middle.add(e.at);
            }
            middle = middle.scale(1.0D / group.size());
            Emitter best = group.get(0);
            for (Emitter e : group) {
                if (e.at.distanceToSqr(middle) < best.at.distanceToSqr(middle)) {
                    best = e;
                }
            }
            LightColors.Glow g = best.glow;
            float more = Math.min(1.7F, (float) Math.pow(group.size(), 0.25D));
            single.add(new Emitter(best.pos, best.block, best.at,
                    new LightColors.Glow(g.r(), g.g(), g.b(), g.range(), g.power() * more, g.flicker())));
        }
        return single;
    }
}
