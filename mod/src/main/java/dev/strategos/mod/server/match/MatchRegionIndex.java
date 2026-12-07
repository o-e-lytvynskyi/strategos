package dev.strategos.mod.server.match;

import dev.strategos.core.shared.MatchId;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.mod.server.area.AreaShape;
import it.unimi.dsi.fastutil.ints.Int2ObjectRBTreeMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.jspecify.annotations.Nullable;

/**
 * One level's matches by chunk: each chunk a match covers lists that match's id, in ascending order, so routing a
 * block to its match is one map lookup and a short scan.
 */
public final class MatchRegionIndex {
    private final Long2ObjectOpenHashMap<int[]> byChunk = new Long2ObjectOpenHashMap<>();
    private final Int2ObjectRBTreeMap<MatchSpace> spaces = new Int2ObjectRBTreeMap<>();
    private final Long2ObjectOpenHashMap<int[]> areasByChunk = new Long2ObjectOpenHashMap<>();
    private final Int2ObjectRBTreeMap<AreaShape> areas = new Int2ObjectRBTreeMap<>();

    public void add(MatchId id, MatchSpace space) {
        if (spaces.containsKey(id.value())) {
            throw new IllegalArgumentException("match " + id + " is already indexed");
        }
        spaces.put(id.value(), space);
        forEachChunk(space, 0, key -> byChunk.put(key, with(byChunk.get(key), id.value())));
    }

    public void remove(MatchId id) {
        MatchSpace space = spaces.remove(id.value());
        if (space == null) {
            return;
        }
        forEachChunk(space, 0, key -> {
            int[] rest = without(byChunk.get(key), id.value());
            if (rest.length == 0) {
                byChunk.remove(key);
            } else {
                byChunk.put(key, rest);
            }
        });
    }

    /** The ids of matches whose space covers chunk {@code (chunkX, chunkZ)}, in ascending order, or null if none. */
    public int @Nullable [] inChunk(int chunkX, int chunkZ) {
        return byChunk.get(ChunkPos.asLong(chunkX, chunkZ));
    }

    /** The match whose space holds {@code pos}; the lowest id when two share it. */
    public @Nullable MatchId at(BlockPos pos) {
        int[] ids = byChunk.get(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
        if (ids == null) {
            return null;
        }
        for (int id : ids) {
            if (spaces.get(id).contains(pos)) {
                return new MatchId(id);
            }
        }
        return null;
    }

    /** The lowest-id match closer than {@code margin} blocks to {@code space}, or null. */
    public @Nullable MatchId overlapping(MatchSpace space, int margin) {
        int[] best = {Integer.MAX_VALUE};
        forEachChunk(space, margin, key -> {
            int[] ids = byChunk.get(key);
            if (ids != null) {
                for (int id : ids) {
                    if (id < best[0] && spaces.get(id).overlaps(space, margin)) {
                        best[0] = id;
                    }
                }
            }
        });
        return best[0] == Integer.MAX_VALUE ? null : new MatchId(best[0]);
    }

    /** Indexes a live area by the chunks inside its mask (M13 §2.1, MAP-06). */
    public void addArea(int areaId, AreaShape shape) {
        if (areas.containsKey(areaId)) {
            throw new IllegalArgumentException("area #" + areaId + " is already indexed");
        }
        areas.put(areaId, shape);
        forEachMaskChunk(shape, key -> areasByChunk.put(key, with(areasByChunk.get(key), areaId)));
    }

    /** Removes a released or disposed area from the chunk index. */
    public void removeArea(int areaId) {
        AreaShape shape = areas.remove(areaId);
        if (shape == null) {
            return;
        }
        forEachMaskChunk(shape, key -> {
            int[] rest = without(areasByChunk.get(key), areaId);
            if (rest.length == 0) {
                areasByChunk.remove(key);
            } else {
                areasByChunk.put(key, rest);
            }
        });
    }

    /** The live area ids covering chunk {@code (chunkX, chunkZ)}, in ascending order, or null if none. */
    public int @Nullable [] areasInChunk(int chunkX, int chunkZ) {
        return areasByChunk.get(ChunkPos.asLong(chunkX, chunkZ));
    }

    /** The lowest-id live area whose mask covers chunk {@code (chunkX, chunkZ)}, or null. */
    public @Nullable Integer areaAt(int chunkX, int chunkZ) {
        int[] ids = areasByChunk.get(ChunkPos.asLong(chunkX, chunkZ));
        return ids == null || ids.length == 0 ? null : ids[0];
    }

    /**
     * The lowest-id live area whose mask comes within {@code chunkMargin} chunks of {@code candidate}'s mask on both
     * axes (a gap of {@code chunkMargin} chunks is apart), or null.
     */
    public @Nullable Integer overlappingArea(AreaShape candidate, int chunkMargin) {
        int best = Integer.MAX_VALUE;
        ChunkMask mask = candidate.mask();
        int ox = candidate.originChunkX();
        int oz = candidate.originChunkZ();
        for (int cx = 0; cx < mask.chunksX(); cx++) {
            for (int cz = 0; cz < mask.chunksZ(); cz++) {
                if (!mask.contains(cx, cz)) {
                    continue;
                }
                int wx = ox + cx;
                int wz = oz + cz;
                for (int dx = -chunkMargin; dx <= chunkMargin; dx++) {
                    for (int dz = -chunkMargin; dz <= chunkMargin; dz++) {
                        int[] ids = areasByChunk.get(ChunkPos.asLong(wx + dx, wz + dz));
                        if (ids != null) {
                            for (int id : ids) {
                                if (id < best) {
                                    best = id;
                                }
                            }
                        }
                    }
                }
            }
        }
        return best == Integer.MAX_VALUE ? null : best;
    }

    /** The lowest-id indexed match whose space intersects any chunk in {@code candidate}'s mask, or null. */
    public @Nullable MatchId overlappingMatch(AreaShape candidate) {
        int[] best = {Integer.MAX_VALUE};
        forEachMaskChunk(candidate, key -> {
            int[] ids = byChunk.get(key);
            if (ids != null) {
                for (int id : ids) {
                    if (id < best[0]) {
                        best[0] = id;
                    }
                }
            }
        });
        return best[0] == Integer.MAX_VALUE ? null : new MatchId(best[0]);
    }

    /** The lowest-id live area closer than {@code margin} blocks to {@code space}, or null. */
    public @Nullable Integer overlappingArea(MatchSpace space, int margin) {
        return overlappingArea(space, margin, -1);
    }

    /**
     * The lowest-id live area (other than {@code ignoreAreaId}) closer than {@code margin} blocks to {@code space}, or
     * null.
     */
    public @Nullable Integer overlappingArea(MatchSpace space, int margin, int ignoreAreaId) {
        int[] best = {Integer.MAX_VALUE};
        forEachChunk(space, margin, key -> {
            int[] ids = areasByChunk.get(key);
            if (ids != null) {
                for (int id : ids) {
                    if (id != ignoreAreaId && id < best[0]) {
                        best[0] = id;
                    }
                }
            }
        });
        return best[0] == Integer.MAX_VALUE ? null : best[0];
    }

    private static void forEachMaskChunk(AreaShape shape, ChunkKeyConsumer action) {
        ChunkMask mask = shape.mask();
        int ox = shape.originChunkX();
        int oz = shape.originChunkZ();
        for (int cx = 0; cx < mask.chunksX(); cx++) {
            for (int cz = 0; cz < mask.chunksZ(); cz++) {
                if (mask.contains(cx, cz)) {
                    action.accept(ChunkPos.asLong(ox + cx, oz + cz));
                }
            }
        }
    }

    /** Every chunk of {@code space} (respecting its mask when present) grown by {@code margin} blocks on each side. */
    private static void forEachChunk(MatchSpace space, int margin, ChunkKeyConsumer action) {
        ChunkMask mask = space.mask();
        if (mask != null) {
            int ox = space.origin().getX() >> 4;
            int oz = space.origin().getZ() >> 4;
            if (margin == 0) {
                for (int cx = 0; cx < mask.chunksX(); cx++) {
                    for (int cz = 0; cz < mask.chunksZ(); cz++) {
                        if (mask.contains(cx, cz)) {
                            action.accept(ChunkPos.asLong(ox + cx, oz + cz));
                        }
                    }
                }
                return;
            }
            int chunkReach = (margin + ChunkMask.CHUNK - 1) >> 4;
            it.unimi.dsi.fastutil.longs.LongOpenHashSet seen = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
            for (int cx = 0; cx < mask.chunksX(); cx++) {
                for (int cz = 0; cz < mask.chunksZ(); cz++) {
                    if (!mask.contains(cx, cz)) {
                        continue;
                    }
                    int wx = ox + cx;
                    int wz = oz + cz;
                    for (int dx = -chunkReach; dx <= chunkReach; dx++) {
                        for (int dz = -chunkReach; dz <= chunkReach; dz++) {
                            long key = ChunkPos.asLong(wx + dx, wz + dz);
                            if (seen.add(key)) {
                                action.accept(key);
                            }
                        }
                    }
                }
            }
            return;
        }
        int minX = (space.origin().getX() - margin) >> 4;
        int minZ = (space.origin().getZ() - margin) >> 4;
        int maxX = (space.origin().getX() + space.sizeX() - 1 + margin) >> 4;
        int maxZ = (space.origin().getZ() + space.sizeZ() - 1 + margin) >> 4;
        for (int cx = minX; cx <= maxX; cx++) {
            for (int cz = minZ; cz <= maxZ; cz++) {
                action.accept(ChunkPos.asLong(cx, cz));
            }
        }
    }

    private static int[] with(int @Nullable [] ids, int id) {
        if (ids == null) {
            return new int[] {id};
        }
        int[] grown = Arrays.copyOf(ids, ids.length + 1);
        grown[ids.length] = id;
        Arrays.sort(grown);
        return grown;
    }

    private static int[] without(int @Nullable [] ids, int id) {
        if (ids == null) {
            return new int[0];
        }
        return Arrays.stream(ids).filter(i -> i != id).toArray();
    }

    @FunctionalInterface
    private interface ChunkKeyConsumer {
        void accept(long chunkKey);
    }
}
