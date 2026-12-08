package dev.strategos.mod.server.world;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.econ.TreasureStore;
import dev.strategos.core.sim.world.WriteSite;
import dev.strategos.mod.server.match.MatchRuntime;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * A restored match's world made the core's again (MATCH-04, ADR-0018): the world was saved at another moment than the
 * match's blob, after a crash say, so every block the core owns ({@code worldClaims}: its buildings as built and staged,
 * the blocks its felling and quarrying took, active treasure markers) is put back as the core holds it, at once and
 * outside the writer's budget, before the terrain is captured again; any orphaned marker left behind by a spent treasure
 * whose removal never flushed is cleared back to air unless a building or active pile now claims that column; and a
 * building's blocks are protected again, the index being the server's memory. Every other difference is the world's: the
 * capture that follows publishes it in the match's first tick, journaled as any terrain change.
 *
 * <p>Only currently loaded chunks ({@code ServerChunkCache#getChunkNow}) are read or written; unloaded chunks are
 * reconciled per chunk when {@code ChunkEvent.Load} brings them in (M13 §2.5, PATH-13).
 */
public final class WorldReconciler {
    private WorldReconciler() {}

    /** What a reconcile did: the blocks rewritten (or queued on chunk load) and the blocks protected. */
    public record Result(int rewritten, int protectedBlocks) {}

    /**
     * Per-match chunk index of {@link WorldEffect} claims (M13 T9): built lazily from {@code worldClaims()} and rebuilt
     * only when invalidated by a tick that emitted a non-property {@code WorldEffect} or {@code BuildingDestroyed}, so
     * {@link #reconcileChunk} looks up a chunk's claims in O(1) without scanning every claim.
     */
    public static final class ClaimIndex {
        private final Long2ObjectOpenHashMap<List<WorldEffect>> byChunk = new Long2ObjectOpenHashMap<>();
        private boolean dirty = true;

        public void invalidate() {
            dirty = true;
        }

        public boolean isDirty() {
            return dirty;
        }

        public void rebuild(BlockPos origin, List<WorldEffect> claims) {
            byChunk.clear();
            for (WorldEffect claim : claims) {
                int wx = origin.getX() + claim.x();
                int wz = origin.getZ() + claim.z();
                long key = ChunkPos.asLong(wx >> 4, wz >> 4);
                byChunk.computeIfAbsent(key, k -> new ArrayList<>()).add(claim);
            }
            dirty = false;
        }

        public List<WorldEffect> inChunk(
                BlockPos origin, Supplier<List<WorldEffect>> claimsSupplier, int chunkX, int chunkZ) {
            if (dirty) {
                rebuild(origin, claimsSupplier.get());
            }
            return byChunk.getOrDefault(ChunkPos.asLong(chunkX, chunkZ), List.of());
        }
    }

    public static Result reconcile(BlockWriter writer, ServerLevel level, MatchRuntime rt, MatchCore core) {
        ProtectedBlockIndex index = writer.protectedBlocks(level);
        BlockPos origin = rt.space().origin();
        List<WorldEffect> claims = core.queries().worldClaims();
        rt.claimIndex().rebuild(origin, claims);
        int rewritten = 0;
        int kept = 0;
        for (WorldEffect claim : claims) {
            BlockState want = writer.tryState(claim.state());
            if (want == null) {
                continue;
            }
            BlockPos pos = new BlockPos(origin.getX() + claim.x(), claim.y(), origin.getZ() + claim.z());
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk != null && !chunk.getBlockState(pos).equals(want)) {
                writer.restore(level, pos, want);
                rewritten++;
            }
            if (claim.owner() != 0 && !want.isAir()) {
                WorldEffect.Marker marker = claim.marker();
                int owner = marker == null ? claim.owner() : TreasureWriteGuard.ownerFor(marker.id());
                index.protect(pos, rt.id().value(), owner);
                kept++;
            } else {
                index.release(pos);
            }
        }
        rewritten += clearSpentTreasures(writer, level, core, origin, index, Integer.MIN_VALUE, 0);
        return new Result(rewritten, kept);
    }

    /**
     * Compares the match's claims lying in chunk {@code (chunkX, chunkZ)} against the loaded blocks, queueing any
     * differences through {@code writer} (M13 §2.5).
     */
    public static Result reconcileChunk(
            BlockWriter writer, ServerLevel level, MatchRuntime rt, MatchCore core, int chunkX, int chunkZ) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
        if (chunk == null) {
            return new Result(0, 0);
        }
        BlockPos origin = rt.space().origin();
        List<WorldEffect> claims = rt.claimIndex().inChunk(origin, core.queries()::worldClaims, chunkX, chunkZ);
        if (claims.isEmpty()) {
            return new Result(0, 0);
        }
        ProtectedBlockIndex index = writer.protectedBlocks(level);
        int cx0 = chunkX << 4;
        int cz0 = chunkZ << 4;
        Map<BlockPos, BlockState> pending = writer.pendingIn(
                level,
                rt.id().value(),
                new BlockPos(cx0, rt.space().minY(), cz0),
                new BlockPos(cx0 + 15, rt.space().maxY(), cz0 + 15));
        int queued = 0;
        int kept = 0;
        for (WorldEffect claim : claims) {
            int wx = origin.getX() + claim.x();
            int wz = origin.getZ() + claim.z();
            BlockState want = writer.tryState(claim.state());
            if (want == null) {
                continue;
            }
            BlockPos pos = new BlockPos(wx, claim.y(), wz);
            BlockState alreadyQueued = pending.get(pos);
            boolean matches = alreadyQueued != null
                    ? alreadyQueued.equals(want)
                    : chunk.getBlockState(pos).equals(want);
            if (!matches) {
                writer.enqueue(
                        level,
                        new WriteSite(rt.id().value(), claim.site()),
                        claim.priority(),
                        pos,
                        want,
                        claim.owner());
                queued++;
            }
            if (claim.owner() != 0 && !want.isAir()) {
                WorldEffect.Marker marker = claim.marker();
                int owner = marker == null ? claim.owner() : TreasureWriteGuard.ownerFor(marker.id());
                index.protect(pos, rt.id().value(), owner);
                kept++;
            } else {
                index.release(pos);
            }
        }
        queued += clearSpentTreasures(writer, level, core, origin, index, chunkX, chunkZ);
        return new Result(queued, kept);
    }

    /**
     * Clears the orphaned markers of spent treasures lying in loaded chunks ({@code chunkX == Integer.MIN_VALUE}: every
     * loaded chunk; else only that chunk), unless a building or an active pile claims the column; never loads a chunk.
     */
    private static int clearSpentTreasures(
            BlockWriter writer,
            ServerLevel level,
            MatchCore core,
            BlockPos origin,
            ProtectedBlockIndex index,
            int chunkX,
            int chunkZ) {
        List<TreasureStore.Pile> spentTreasures = core.queries().spentTreasures();
        if (spentTreasures.isEmpty()) {
            return 0;
        }
        int rewritten = 0;
        List<BuildingView> buildings = core.queries().buildings();
        BlockState air = Blocks.AIR.defaultBlockState();
        for (TreasureStore.Pile spent : spentTreasures) {
            BlockPos pos = new BlockPos(origin.getX() + spent.x(), spent.y(), origin.getZ() + spent.z());
            if (chunkX != Integer.MIN_VALUE && ((pos.getX() >> 4) != chunkX || (pos.getZ() >> 4) != chunkZ)) {
                continue;
            }
            if (core.queries().activeTreasureId(spent.x(), spent.z()) != 0
                    || buildingCovers(buildings, spent.x(), spent.z())
                    || index.owner(pos) != 0) {
                continue;
            }
            BlockState marker = writer.tryState(spent.block());
            BlockState now = BlockWriter.loadedState(level, pos);
            if (marker != null && now != null && now.is(marker.getBlock())) {
                writer.restore(level, pos, air);
                rewritten++;
            }
        }
        return rewritten;
    }

    private static boolean buildingCovers(List<BuildingView> buildings, int x, int z) {
        for (BuildingView building : buildings) {
            Footprint fp = building.footprint();
            if (x >= fp.anchorX()
                    && x < fp.anchorX() + fp.spanX()
                    && z >= fp.anchorZ()
                    && z < fp.anchorZ() + fp.spanZ()) {
                return true;
            }
        }
        return false;
    }
}
