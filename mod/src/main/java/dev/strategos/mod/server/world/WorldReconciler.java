package dev.strategos.mod.server.world;

import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.world.WriteSite;
import dev.strategos.mod.server.match.MatchRuntime;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * A restored match's world made the core's again (MATCH-04, ADR-0018): the world was saved at another moment than the
 * match's blob, after a crash say, so every block the core owns ({@code worldClaims}: its buildings as built and staged,
 * the blocks its felling and quarrying took) is put back as the core holds it, at once and outside the writer's
 * budget, before the terrain is captured again; and a building's blocks are protected again, the index being the
 * server's memory. Every other difference is the world's: the capture that follows publishes it in the match's first
 * tick, journaled as any terrain change.
 *
 * <p>Only currently loaded chunks ({@code ServerChunkCache#getChunkNow}) are read or written; unloaded chunks are
 * reconciled per chunk when {@code ChunkEvent.Load} brings them in (M13 §2.5, PATH-13).
 */
public final class WorldReconciler {
    private WorldReconciler() {}

    /** What a reconcile did: the blocks rewritten (or queued on chunk load) and the blocks protected. */
    public record Result(int rewritten, int protectedBlocks) {}

    public static Result reconcile(BlockWriter writer, ServerLevel level, MatchRuntime rt, MatchCore core) {
        ProtectedBlockIndex index = writer.protectedBlocks(level);
        BlockPos origin = rt.space().origin();
        int rewritten = 0;
        int kept = 0;
        for (WorldEffect claim : core.queries().worldClaims()) {
            BlockState want = writer.state(claim.state());
            BlockPos pos = new BlockPos(origin.getX() + claim.x(), claim.y(), origin.getZ() + claim.z());
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk != null && !chunk.getBlockState(pos).equals(want)) {
                writer.restore(level, pos, want);
                rewritten++;
            }
            if (claim.owner() != 0 && !want.isAir()) {
                index.protect(pos, rt.id().value(), claim.owner());
                kept++;
            } else {
                index.release(pos);
            }
        }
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
        List<WorldEffect> claims = core.queries().worldClaims();
        if (claims.isEmpty()) {
            return new Result(0, 0);
        }
        ProtectedBlockIndex index = writer.protectedBlocks(level);
        BlockPos origin = rt.space().origin();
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
            if ((wx >> 4) != chunkX || (wz >> 4) != chunkZ) {
                continue;
            }
            BlockState want = writer.state(claim.state());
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
                index.protect(pos, rt.id().value(), claim.owner());
                kept++;
            } else {
                index.release(pos);
            }
        }
        return new Result(queued, kept);
    }
}
