package dev.strategos.core.sim;

import dev.strategos.core.sim.build.Construction;
import dev.strategos.core.sim.econ.NodeStore;
import dev.strategos.core.sim.move.FollowRanking;
import dev.strategos.core.sim.nav.PathRequest;
import dev.strategos.core.sim.nav.PathService;
import dev.strategos.core.sim.nav.PathStore;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.order.OrderQueues;
import java.util.BitSet;
import java.util.function.IntPredicate;

/**
 * P7, WORLD: the pages the core edited are rebuilt from their slices with its edits and footprints (M3 spec §1.6 row 5)
 * every {@code pageK} ticks, all in one publication, so no page job of the adapter is needed. A publication joins the
 * grid's components again, which costs most of a rebuild (spec §5: 0.31 ms for one page of a 4 x 4 grid against 0.04 ms
 * for its build), so edits wait for the next multiple of {@code pageK}, at most 4 ticks by default. A unit on a
 * footprint's column at the end of a tick, one that walked in during that wait, is put outside.
 *
 * <p>In a masked (open-world) match, updates {@link PageResidency} last-occupied ticks, evicts excess resident pages
 * that hold no unit, footprint, resource node, pending/waiting path request, or live stored route, and emits {@link
 * PageEvicted} and {@link PageWanted} in ascending page order.
 */
final class TerrainSystem implements MatchSystem {
    private final FollowRanking ranking = new FollowRanking();
    private final BitSet followed = new BitSet();

    @Override
    public Phase phase() {
        return Phase.WORLD;
    }

    @Override
    public void run(MatchState state) {
        if (state.tick() % state.config().rules().pageK() == 0) {
            state.rebuildEdited();
        }
        Construction.evictBlocked(state);

        PageResidency residency = state.terrain().residency();
        if (residency == null) {
            return;
        }
        int pagesX = residency.pagesX();
        int pagesZ = residency.pagesZ();
        long tick = state.tick();
        EntityStore entities = state.entities();
        MotionStore motion = state.motion();
        for (int i = 0; i < entities.highWater(); i++) {
            if (!entities.aliveAt(i) || state.abstractTravel().active(i)) {
                continue; // an abstract unit stands on no page the core holds; FollowRanking wants the pages it needs
            }
            int page = pageOf(motion.x(i), motion.z(i), pagesX, pagesZ);
            residency.touchOccupied(page, tick);
            if (residency.isSummary(page)) {
                state.wantPage(page);
            }
        }

        int cap = state.config().rules().residentPages();
        if (residency.residentCount() > cap) {
            BitSet excluded = exclusions(state, residency.totalPages(), pagesX, pagesZ);
            int[] victims = residency.pickVictims(cap, excluded);
            if (victims.length > 0) {
                state.terrain().evict(victims);
                for (int v : victims) {
                    state.outputs().add(new PageEvicted(v % pagesX, v / pagesX));
                }
            }
        }

        BitSet wanted = new BitSet();
        state.terrain().drainWantedPages(wanted);
        for (int p = wanted.nextSetBit(0); p >= 0; p = wanted.nextSetBit(p + 1)) {
            if (residency.isSummary(p)) {
                state.outputs().add(new PageWanted(p % pagesX, p / pagesX));
            }
        }
        ranking.rank(state); // CORE-09: the groups across summary pages, capped; after this tick's moves
        state.terrain().drainFollowPages(followed);
        for (int p = followed.nextSetBit(0); p >= 0; p = followed.nextSetBit(p + 1)) {
            state.outputs().add(new PageWanted(p % pagesX, p / pagesX, true));
        }
        followed.clear();
    }

    private static BitSet exclusions(MatchState state, int totalPages, int pagesX, int pagesZ) {
        BitSet excluded = new BitSet(totalPages);
        EntityStore entities = state.entities();
        MotionStore motion = state.motion();
        OrderQueues orders = state.orders();
        PathStore paths = state.paths();
        IntPredicate markExcluded = p -> {
            excluded.set(p);
            return false;
        };
        for (int i = 0; i < entities.highWater(); i++) {
            if (!entities.aliveAt(i)) {
                continue;
            }
            excluded.set(pageOf(motion.x(i), motion.z(i), pagesX, pagesZ));
            if (paths.request(i) != 0 || orders.kind(i) != OrderKind.NONE) {
                excluded.set(pageOf(orders.targetX(i), orders.targetZ(i), pagesX, pagesZ));
            }
            PathStore.Waypoints w = paths.path(i);
            int cursor = paths.cursor(i);
            if (cursor < w.count()) {
                double prevX = motion.x(i);
                double prevZ = motion.z(i);
                for (int k = cursor; k < w.count(); k++) {
                    double nextX = w.x(k);
                    double nextZ = w.z(k);
                    PathService.walkSegmentPages(prevX, prevZ, nextX, nextZ, pagesX, pagesZ, markExcluded);
                    prevX = nextX;
                    prevZ = nextZ;
                }
            }
        }
        state.terrain().markPendingRebuilds(excluded);
        for (int p = 0; p < totalPages; p++) {
            if (state.terrain().hasFootprintOnPage(p)) {
                excluded.set(p);
            }
        }
        NodeStore nodes = state.nodes();
        for (int id = 1; id <= nodes.count(); id++) {
            if (nodes.exhausted(id)) {
                continue;
            }
            excluded.set(pageOf(nodes.anchorX(id), nodes.anchorZ(id), pagesX, pagesZ));
            long[] blocks = nodes.blocks(id);
            for (int k = nodes.gone(id); k < blocks.length; k++) {
                int bx = NodeStore.x(blocks[k]);
                int bz = NodeStore.z(blocks[k]);
                excluded.set(pageOfBlock(bx, bz, pagesX, pagesZ));
            }
            int slotCount = nodes.slotCount(id);
            for (int s = 0; s < slotCount; s++) {
                int cell = nodes.slot(id, s);
                excluded.set(pageOfBlock(cell >>> 16, cell & 0xFFFF, pagesX, pagesZ));
            }
        }
        SurfaceGrid grid = state.surfaces();
        for (PathStore.Pending pending : paths.pending()) {
            PathRequest r = pending.request();
            excluded.set(pageOfBlock(grid.nodeX(r.fromNode()), grid.nodeZ(r.fromNode()), pagesX, pagesZ));
            if (!Double.isNaN(r.fromX()) && !Double.isNaN(r.fromZ())) {
                excluded.set(pageOf(r.fromX(), r.fromZ(), pagesX, pagesZ));
            }
            excluded.set(pageOf(r.goalX(), r.goalZ(), pagesX, pagesZ));
        }
        return excluded;
    }

    private static int pageOf(double x, double z, int pagesX, int pagesZ) {
        int px = clamp((int) Math.floor(x) >> 4, pagesX);
        int pz = clamp((int) Math.floor(z) >> 4, pagesZ);
        return pz * pagesX + px;
    }

    private static int pageOfBlock(int x, int z, int pagesX, int pagesZ) {
        int px = clamp(x >> 4, pagesX);
        int pz = clamp(z >> 4, pagesZ);
        return pz * pagesX + px;
    }

    private static int clamp(int p, int limit) {
        return Math.max(0, Math.min(limit - 1, p));
    }
}
