package com.cardejibka.lighton.client.engine;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;
import org.lwjgl.BufferUtils;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

final class BounceLight {
    private static final Logger LOGGER = LogUtils.getLogger();

    record Seed(Vec3 at, float r, float g, float b) {
    }

    static final int SIZE = 64;
    static final int HEIGHT = 48;
    private static final int OFF_X = (VoxelGrid.SIZE - SIZE) / 2;
    private static final int OFF_Y = (VoxelGrid.HEIGHT - HEIGHT) / 2;
    private static final int LAYER = SIZE * HEIGHT;
    private static final int CELLS = LAYER * SIZE;
    private static final float KEEP = 0.72F;
    private static final float AT_SOURCE = 0.14F;

    private static final float[][] GLASS = {
            {1.00F, 1.00F, 1.00F}, {1.00F, 0.55F, 0.15F}, {0.85F, 0.35F, 0.90F}, {0.45F, 0.70F, 1.00F},
            {1.00F, 0.92F, 0.25F}, {0.55F, 0.95F, 0.20F}, {1.00F, 0.55F, 0.70F}, {0.40F, 0.40F, 0.40F},
            {0.65F, 0.65F, 0.65F}, {0.20F, 0.75F, 0.80F}, {0.60F, 0.25F, 0.90F}, {0.22F, 0.30F, 0.95F},
            {0.60F, 0.40F, 0.22F}, {0.40F, 0.70F, 0.18F}, {0.95F, 0.18F, 0.15F}, {0.12F, 0.12F, 0.12F}};

    final ByteBuffer data = BufferUtils.createByteBuffer(CELLS * 3);
    BlockPos origin = BlockPos.ZERO;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "lighton-bounce");
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    });
    private final byte[] flags = new byte[CELLS];
    private final byte[] shapes = new byte[CELLS];
    private Future<?> job;
    private long copiedRevision = -1;
    private boolean discard;
    private boolean resetFilter;
    private BlockPos jobOrigin = BlockPos.ZERO;
    private BlockPos lastOrigin = BlockPos.ZERO;

    private final float[] value = new float[CELLS * 3];
    private final int[] queue = new int[CELLS];
    private final boolean[] queued = new boolean[CELLS];
    private final int[] used = new int[CELLS];
    private final int[] old = new int[CELLS];
    private int usedCount;
    private final boolean[] isUsed = new boolean[CELLS];
    private final byte[] previous = new byte[CELLS * 3];
    private int head;
    private int tail;
    private int size;

    boolean start(VoxelGrid grid, List<Seed> seeds) {
        if (job != null) {
            return false;
        }
        BlockPos at = grid.origin.offset(OFF_X, OFF_Y, OFF_X);
        if (grid.revision != copiedRevision) {
            grid.copyGeometry(at, SIZE, HEIGHT, shapes, flags);
            copiedRevision = grid.revision;
        }
        discard = false;
        List<Seed> copy = List.copyOf(seeds);
        jobOrigin = at;
        boolean restart = resetFilter;
        resetFilter = false;
        job = WORKER.submit(() -> compute(at, copy, restart));
        return true;
    }

    void reset() {
        // Не перезаписываем буферы, пока старый расчёт не завершился.
        discard = true;
        resetFilter = true;
        copiedRevision = -1;
    }

    boolean collect() {
        if (job == null || !job.isDone()) {
            return false;
        }
        boolean ok = !discard;
        try {
            job.get();
        } catch (InterruptedException | ExecutionException e) {
            LOGGER.error("[Light On] отражённый свет не посчитался", e);
            ok = false;
        }
        job = null;
        if (ok) {
            origin = jobOrigin;
        }
        return ok;
    }

    private void compute(BlockPos at, List<Seed> seeds, boolean restart) {
        boolean moved = restart || !lastOrigin.equals(at);
        lastOrigin = at;
        for (int n = 0; n < usedCount; n++) {
            int c = used[n];
            for (int k = 0; k < 3; k++) {
                previous[c * 3 + k] = moved ? 0 : data.get(c * 3 + k);
                data.put(c * 3 + k, (byte) 0);
                value[c * 3 + k] = 0.0F;
            }
            isUsed[c] = false;
        }
        int oldCount = usedCount;
        System.arraycopy(used, 0, old, 0, oldCount);
        usedCount = 0;
        head = tail = size = 0;

        for (Seed s : seeds) {
            int x = (int) Math.floor(s.at.x) - at.getX();
            int y = (int) Math.floor(s.at.y) - at.getY();
            int z = (int) Math.floor(s.at.z) - at.getZ();
            if (x >= 0 && y >= 0 && z >= 0 && x < SIZE && y < HEIGHT && z < SIZE) {
                offer((z * HEIGHT + y) * SIZE + x, s.r * AT_SOURCE, s.g * AT_SOURCE, s.b * AT_SOURCE);
            }
        }
        int steps = 0;
        while (size > 0 && steps++ < 400000) {
            int c = queue[head];
            head = (head + 1) % CELLS;
            size--;
            queued[c] = false;
            float r = value[c * 3] * KEEP, g = value[c * 3 + 1] * KEEP, b = value[c * 3 + 2] * KEEP;
            if (Math.max(r, Math.max(g, b)) < 0.006F) {
                continue;
            }
            int x = c % SIZE, y = c / SIZE % HEIGHT, z = c / LAYER;
            if (x > 0) spread(c, c - 1, 0, r, g, b);
            if (x < SIZE - 1) spread(c, c + 1, 1, r, g, b);
            if (y > 0) spread(c, c - SIZE, 2, r, g, b);
            if (y < HEIGHT - 1) spread(c, c + SIZE, 3, r, g, b);
            if (z > 0) spread(c, c - LAYER, 4, r, g, b);
            if (z < SIZE - 1) spread(c, c + LAYER, 5, r, g, b);
        }

        for (int n = 0; n < usedCount; n++) {
            int c = used[n];
            int x = c % SIZE, y = c / SIZE % HEIGHT, z = c / LAYER;
            for (int k = 0; k < 3; k++) {
                float sum = value[c * 3 + k] * 2.0F;
                float weight = 2.0F;
                for (int d = 0; d < 6; d++) {
                    int axis = d >> 1, step = (d & 1) * 2 - 1;
                    int next = (axis == 0 ? x : axis == 1 ? y : z) + step;
                    if (next < 0 || next >= (axis == 1 ? HEIGHT : SIZE)) {
                        continue;
                    }
                    int o = c + step * (axis == 0 ? 1 : axis == 1 ? SIZE : LAYER);
                    if (open(c, o, d)) {
                        sum += value[o * 3 + k];
                        weight += 1.0F;
                    }
                }
                int now = Math.min(255, Math.round(sum / weight * 510.0F));
                int was = previous[c * 3 + k] & 255;
                data.put(c * 3 + k, (byte) (moved ? now : (now + was + 1) / 2));
            }
        }
        // Если достигнут лимит обхода, не переносим признаки очереди в следующий расчёт.
        while (size > 0) {
            queued[queue[head]] = false;
            head = (head + 1) % CELLS;
            size--;
        }
        for (int i = 0; i < oldCount; i++) {
            int c = old[i];
            previous[c * 3] = previous[c * 3 + 1] = previous[c * 3 + 2] = 0;
        }
    }

    private boolean open(int from, int to, int dir) {
        int a = flags[from] & 255, b = flags[to] & 255;
        if ((b & BlockShapes.SOLID) != 0) {
            return false;
        }
        if ((a & BlockShapes.TINT) == 0 && (BlockShapes.faces[shapes[from] & 255] & 1 << dir) != 0) {
            return false;
        }
        return (b & BlockShapes.TINT) != 0 || (BlockShapes.faces[shapes[to] & 255] & 1 << (dir ^ 1)) == 0;
    }

    private void spread(int from, int c, int dir, float r, float g, float b) {
        if (!open(from, c, dir)) {
            return;
        }
        int tint = flags[c] & BlockShapes.TINT;
        if (tint != 0) {
            float[] t = GLASS[(tint - 1) & 15];
            r *= t[0];
            g *= t[1];
            b *= t[2];
        }
        offer(c, r, g, b);
    }

    private void offer(int c, float r, float g, float b) {
        if (r <= value[c * 3] + 0.004F && g <= value[c * 3 + 1] + 0.004F && b <= value[c * 3 + 2] + 0.004F) {
            return;
        }
        value[c * 3] = Math.max(value[c * 3], r);
        value[c * 3 + 1] = Math.max(value[c * 3 + 1], g);
        value[c * 3 + 2] = Math.max(value[c * 3 + 2], b);
        if (!isUsed[c]) {
            isUsed[c] = true;
            used[usedCount++] = c;
        }
        if (!queued[c] && size < CELLS) {
            queued[c] = true;
            queue[tail] = c;
            tail = (tail + 1) % CELLS;
            size++;
        }
    }
}
