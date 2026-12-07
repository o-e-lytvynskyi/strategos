package dev.strategos.mod.server.world;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.econ.TreasureStore;
import dev.strategos.mod.server.match.MatchRuntime;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A restored match's world made the core's again (MATCH-04, ADR-0018): the world was saved at another moment than the
 * match's blob, after a crash say, so every block the core owns ({@code worldClaims}: its buildings as built and staged,
 * the blocks its felling and quarrying took, active treasure markers) is put back as the core holds it, at once and
 * outside the writer's budget, before the terrain is captured again; any orphaned marker left behind by a spent treasure
 * whose removal never flushed is cleared back to air unless a building or active pile now claims that column; and a
 * building's blocks are protected again, the index being the server's memory. Every other difference is the world's: the
 * capture that follows publishes it in the match's first tick, journaled as any terrain change.
 */
public final class WorldReconciler {
    private WorldReconciler() {}

    /** What a reconcile did: the blocks rewritten and the blocks protected. */
    public record Result(int rewritten, int protectedBlocks) {}

    public static Result reconcile(BlockWriter writer, ServerLevel level, MatchRuntime rt, MatchCore core) {
        ProtectedBlockIndex index = writer.protectedBlocks(level);
        BlockPos origin = rt.space().origin();
        int rewritten = 0;
        int kept = 0;
        for (WorldEffect claim : core.queries().worldClaims()) {
            BlockState want = writer.tryState(claim.state());
            if (want == null) {
                continue;
            }
            BlockPos pos = new BlockPos(origin.getX() + claim.x(), claim.y(), origin.getZ() + claim.z());
            if (!level.getBlockState(pos).equals(want)) {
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
        List<TreasureStore.Pile> spentTreasures = core.queries().spentTreasures();
        if (!spentTreasures.isEmpty()) {
            List<BuildingView> buildings = core.queries().buildings();
            BlockState air = Blocks.AIR.defaultBlockState();
            for (TreasureStore.Pile spent : spentTreasures) {
                if (core.queries().activeTreasureId(spent.x(), spent.z()) != 0
                        || buildingCovers(buildings, spent.x(), spent.z())) {
                    continue;
                }
                BlockPos pos = new BlockPos(origin.getX() + spent.x(), spent.y(), origin.getZ() + spent.z());
                if (index.owner(pos) != 0) {
                    continue;
                }
                BlockState marker = writer.tryState(spent.block());
                if (marker == null) {
                    continue;
                }
                if (level.getBlockState(pos).is(marker.getBlock())) {
                    writer.restore(level, pos, air);
                    rewritten++;
                }
            }
        }
        return new Result(rewritten, kept);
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
