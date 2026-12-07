package dev.strategos.mod.server.world;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.Iterator;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;

/**
 * Per-chunk queue of block writes waiting for an unloaded chunk (M13 §2.5, PATH-13). Keyed by chunk, and inside each
 * chunk by block position so a later write to the same position replaces the earlier one. Server thread only.
 *
 * @param <W> what a waiting write carries
 */
final class ChunkWriteQueue<W> {
    private record Entry<W>(int match, BlockPos pos, W write) {}

    private final Long2ObjectOpenHashMap<Long2ObjectLinkedOpenHashMap<Entry<W>>> byChunk =
            new Long2ObjectOpenHashMap<>();
    private int pending;

    void enqueue(int match, BlockPos pos, W write) {
        long chunkKey = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
        Long2ObjectLinkedOpenHashMap<Entry<W>> chunk = byChunk.get(chunkKey);
        if (chunk == null) {
            chunk = new Long2ObjectLinkedOpenHashMap<>();
            byChunk.put(chunkKey, chunk);
        }
        Entry<W> prev = chunk.put(pos.asLong(), new Entry<>(match, pos, write));
        if (prev == null) {
            pending++;
        }
    }

    /** Whether a write waits for {@code pos}. */
    boolean contains(BlockPos pos) {
        Long2ObjectLinkedOpenHashMap<Entry<W>> chunk = byChunk.get(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
        return chunk != null && chunk.containsKey(pos.asLong());
    }

    void drainChunk(int chunkX, int chunkZ, Consumer<W> out) {
        Long2ObjectLinkedOpenHashMap<Entry<W>> chunk = byChunk.remove(ChunkPos.asLong(chunkX, chunkZ));
        if (chunk == null) {
            return;
        }
        pending -= chunk.size();
        for (Entry<W> entry : chunk.values()) {
            out.accept(entry.write());
        }
    }

    void dropMatch(int match) {
        Iterator<Long2ObjectLinkedOpenHashMap<Entry<W>>> chunks =
                byChunk.values().iterator();
        while (chunks.hasNext()) {
            Long2ObjectLinkedOpenHashMap<Entry<W>> chunk = chunks.next();
            Iterator<Entry<W>> entries = chunk.values().iterator();
            while (entries.hasNext()) {
                if (entries.next().match() == match) {
                    entries.remove();
                    pending--;
                }
            }
            if (chunk.isEmpty()) {
                chunks.remove();
            }
        }
    }

    void forEachIn(int match, BlockPos min, BlockPos max, Consumer<W> out) {
        if (pending == 0) {
            return;
        }
        int minCx = min.getX() >> 4;
        int maxCx = max.getX() >> 4;
        int minCz = min.getZ() >> 4;
        int maxCz = max.getZ() >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                Long2ObjectLinkedOpenHashMap<Entry<W>> chunk = byChunk.get(ChunkPos.asLong(cx, cz));
                if (chunk == null) {
                    continue;
                }
                for (Entry<W> entry : chunk.values()) {
                    if (entry.match() != match) {
                        continue;
                    }
                    BlockPos p = entry.pos();
                    if (p.getX() >= min.getX()
                            && p.getX() <= max.getX()
                            && p.getY() >= min.getY()
                            && p.getY() <= max.getY()
                            && p.getZ() >= min.getZ()
                            && p.getZ() <= max.getZ()) {
                        out.accept(entry.write());
                    }
                }
            }
        }
    }

    int countMatching(Predicate<W> filter) {
        if (pending == 0) {
            return 0;
        }
        int count = 0;
        for (Long2ObjectLinkedOpenHashMap<Entry<W>> chunk : byChunk.values()) {
            for (Entry<W> entry : chunk.values()) {
                if (filter.test(entry.write())) {
                    count++;
                }
            }
        }
        return count;
    }

    int pending() {
        return pending;
    }

    int pendingInChunk(int chunkX, int chunkZ) {
        Long2ObjectLinkedOpenHashMap<Entry<W>> chunk = byChunk.get(ChunkPos.asLong(chunkX, chunkZ));
        return chunk == null ? 0 : chunk.size();
    }
}
