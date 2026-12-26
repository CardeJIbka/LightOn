package com.cardejibka.lighton.client.light;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

public final class DynamicLight {
    private static ClientLevel world;
    private static final Map<BlockPos, Integer> placed = new HashMap<>();

    private static final Map<String, Map<BlockPos, Integer>> requests = new HashMap<>();

    private DynamicLight() {
    }

    public static void clear(String owner, ClientLevel level) {
        if (requests.remove(owner) != null) {
            rebuild(level);
        }
    }

    public static void apply(String owner, ClientLevel level, Map<BlockPos, Integer> cells) {
        if (world != level) {
            requests.clear();
        }
        requests.put(owner, new HashMap<>(cells));
        rebuild(level);
    }

    private static void rebuild(ClientLevel level) {
        Map<BlockPos, Integer> merged = new HashMap<>();
        for (Map<BlockPos, Integer> cells : requests.values()) {
            cells.forEach((pos, value) -> merged.merge(pos, value, Math::max));
        }
        set(level, merged);
    }

    public static void clear() {
        requests.clear();
        if (world != null) {
            for (BlockPos pos : placed.keySet()) {
                removeAt(world, pos);
            }
        }
        placed.clear();
        world = null;
    }

    private static void set(ClientLevel level, Map<BlockPos, Integer> cells) {
        if (world != level) {
            world = level;
            placed.clear();
            if (level == null) {
                return;
            }
        }
        if (level == null) {
            return;
        }

        Iterator<Map.Entry<BlockPos, Integer>> it = placed.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<BlockPos, Integer> entry = it.next();
            if (!cells.containsKey(entry.getKey())) {
                removeAt(level, entry.getKey());
                it.remove();
            }
        }

        for (Map.Entry<BlockPos, Integer> entry : cells.entrySet()) {
            BlockPos pos = entry.getKey().immutable();
            int value = Math.max(1, Math.min(15, entry.getValue()));
            Integer was = placed.get(pos);
            BlockState current = level.getBlockState(pos);
            boolean isLight = current.is(Blocks.LIGHT);

            if (isLight && was == null) {
                continue;
            }
            if (!isLight && !current.isAir()) {
                placed.remove(pos);
                continue;
            }
            if (isLight && was != null && was == value && current.getValue(LightBlock.LEVEL) == value) {
                continue;
            }
            level.setBlock(pos, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, value),
                    Block.UPDATE_CLIENTS);
            placed.put(pos, value);
        }
    }

    private static void removeAt(ClientLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.is(Blocks.LIGHT)) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }
}