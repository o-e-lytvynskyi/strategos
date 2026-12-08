package dev.strategos.gametest;

import dev.strategos.mod.server.match.MatchSpace;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ThreadedLevelLightEngine;

/**
 * Waits until the light tasks queued for a space's chunks have run. Every light-relevant block write queues a task
 * through the chunk task sorter, and {@code LevelLightEngine.hasLightWork()} does not see those queued tasks, so a map
 * import counts as done while its light still waits. Tests that import many maps back to back wait on this barrier
 * after each one, or the queue grows by millions of tasks per batch and runs the slow suite out of heap (KB
 * minecraft-mod.md). {@code waitForPendingTasks} (ThreadedLevelLightEngine.java:219) completes after the chunk's
 * earlier tasks ran. A chunk no longer loaded counts as settled: its light no longer matters here, and barriers on
 * such chunks were seen never to complete (5 chunks of a mainland seed waited 40,000 ticks).
 */
public final class LightBarrier {
    private record Wait(int chunkX, int chunkZ, CompletableFuture<?> future) {}

    private final ServerLevel level;
    private final List<Wait> pending = new ArrayList<>();

    private LightBarrier(ServerLevel level) {
        this.level = level;
    }

    /** A barrier behind every light task queued so far for the chunks under {@code space}; call while they are loaded. */
    public static LightBarrier of(ServerLevel level, MatchSpace space) {
        LightBarrier barrier = new LightBarrier(level);
        ThreadedLevelLightEngine engine = level.getChunkSource().getLightEngine();
        int minX = space.origin().getX() >> 4;
        int maxX = (space.origin().getX() + space.sizeX() - 1) >> 4;
        int minZ = space.origin().getZ() >> 4;
        int maxZ = (space.origin().getZ() + space.sizeZ() - 1) >> 4;
        for (int cx = minX; cx <= maxX; cx++) {
            for (int cz = minZ; cz <= maxZ; cz++) {
                barrier.pending.add(new Wait(cx, cz, engine.waitForPendingTasks(cx, cz)));
            }
        }
        return barrier;
    }

    /** Whether every chunk's queued light tasks have run or been dropped with the chunk. */
    public boolean done() {
        pending.removeIf(
                w -> w.future().isDone() || level.getChunkSource().getChunkNow(w.chunkX(), w.chunkZ()) == null);
        return pending.isEmpty();
    }

    /** How many chunks still wait, for a failure message. */
    public int waiting() {
        return pending.size();
    }
}
