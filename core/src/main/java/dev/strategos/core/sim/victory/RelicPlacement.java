package dev.strategos.core.sim.victory;

import dev.strategos.core.content.StartSlot;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import java.util.BitSet;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Where a match's relics start (MATCH-10, M14 T12). An authored map names columns, which are taken as they are when
 * they are land. For the rest the match's seed decides: the Nth candidate column is a SplitMix64 draw over the seed, so
 * the same match always puts its relics in the same places, and one is taken when it is land a unit can stand on, not
 * under a building, a deposit or a treasure, at least {@link #START_CLEAR} columns (Chebyshev) from every start slot and {@link
 * #SPREAD} from every relic already placed. When {@link #TRIES} draws find none the two distances are halved, up to
 * {@link #RELAXATIONS} times and then dropped, so a small or crowded map still gets its relics.
 */
final class RelicPlacement {
    /** Columns from the edge of the match no seeded relic lies within. */
    static final int MARGIN = 8;

    /** How far a seeded relic keeps from every start slot, in columns. */
    static final int START_CLEAR = 24;

    /** How far a seeded relic keeps from the relics before it, in columns. */
    static final int SPREAD = 20;

    /** Draws per distance setting. */
    static final int TRIES = 128;

    /** How many times the distances are halved before they are dropped. */
    static final int RELAXATIONS = 3;

    private RelicPlacement() {}

    /** Puts a relic on each of {@code cells} that is land ({@code {x, z}} pairs), and {@code seeded} more by the seed; how many were placed. */
    static int place(MatchState s, List<int[]> cells, int seeded) {
        BitSet reach = reachFromStarts(s);
        int placed = 0;
        for (int[] cell : cells) {
            if (add(s, cell[0], cell[1], reach)) {
                placed++;
            }
        }
        long seed = s.config().seed();
        int draw = 0;
        for (int k = 0; k < seeded && s.play().relics().count() < RelicStore.MAX; k++) {
            boolean done = false;
            for (int stage = 0; stage <= RELAXATIONS + 1 && !done; stage++) {
                int clear = stage > RELAXATIONS ? 0 : START_CLEAR >> stage;
                int spread = stage > RELAXATIONS ? 0 : SPREAD >> stage;
                for (int t = 0; t < TRIES && !done; t++) {
                    int[] at = candidate(s, seed, draw++);
                    if (at != null && clearOf(s, at[0], at[1], clear, spread)) {
                        done = add(s, at[0], at[1], reach);
                    }
                }
            }
            if (!done) {
                break; // nothing more fits
            }
            placed++;
        }
        return placed;
    }

    /** Adds a relic on column ({@code x}, {@code z}) when that is land a unit can stand on and nothing stands on it. */
    private static boolean add(MatchState s, int x, int z, @Nullable BitSet reach) {
        MatchBounds bounds = s.config().bounds();
        if (!bounds.contains(x + 0.5, z + 0.5)
                || s.footprintAt(x, z)
                || s.nodes().occupiesColumn(x, z)
                || s.play().treasures().occupied(x, z) // a treasure's column is its own
                || s.play().sites().occupies(x, z)) { // so is a sacred site's pad
            return false;
        }
        double floor = Relics.floor(s, x, z);
        if (Double.isNaN(floor) || !reached(s.surfaces(), reach, x, z)) {
            return false;
        }
        return s.play().relics().add(x, (int) Math.floor(floor), z) >= 0;
    }

    /** The columns' components a unit from any start slot reaches, or null when no slot stands on the surface grid. */
    static @Nullable BitSet reachFromStarts(MatchState s) {
        SurfaceGrid grid = s.surfaces();
        BitSet reach = null;
        for (StartSlot start : s.config().starts()) {
            int node = startNode(grid, start);
            if (node >= 0) {
                if (reach == null) {
                    reach = new BitSet();
                }
                reach.or(grid.reachableFrom(node));
            }
        }
        return reach;
    }

    /** The node of the passable surface in a start's column whose floor is nearest its height, or -1. */
    private static int startNode(SurfaceGrid grid, StartSlot start) {
        if (!grid.inside(start.x(), start.z())) {
            return -1;
        }
        int best = -1;
        long bestGap = Long.MAX_VALUE;
        for (int layer = 0; layer < grid.count(start.x(), start.z()); layer++) {
            int surface = grid.surface(start.x(), start.z(), layer);
            long gap = Math.abs(Surface.floor(surface) - (long) start.y() * 16);
            if (Surface.passable(surface) && gap < bestGap) {
                bestGap = gap;
                best = layer;
            }
        }
        return best < 0 ? -1 : grid.node(start.x(), start.z(), best);
    }

    /** Whether the top surface of column ({@code x}, {@code z}) is reached from a start slot; true when there is no reach to test. */
    static boolean reached(SurfaceGrid grid, @Nullable BitSet reach, int x, int z) {
        if (reach == null || !grid.inside(x, z) || grid.count(x, z) == 0) {
            return true;
        }
        return reach.get(grid.component(grid.node(x, z, grid.count(x, z) - 1)));
    }

    private static int @Nullable [] candidate(MatchState s, long seed, int draw) {
        MatchBounds bounds = s.config().bounds();
        int marginX =
                bounds.sizeX() > 2 * MARGIN ? MARGIN : 0; // a map too narrow to keep the margin draws over all of it
        int marginZ = bounds.sizeZ() > 2 * MARGIN ? MARGIN : 0;
        int spanX = bounds.sizeX() - 2 * marginX;
        int spanZ = bounds.sizeZ() - 2 * marginZ;
        if (spanX < 1 || spanZ < 1) {
            return null;
        }
        return new int[] {marginX + sample(seed, 2 * draw, spanX), marginZ + sample(seed, 2 * draw + 1, spanZ)};
    }

    private static boolean clearOf(MatchState s, int x, int z, int clear, int spread) {
        for (StartSlot start : s.config().starts()) {
            if (Math.max(Math.abs(start.x() - x), Math.abs(start.z() - z)) < clear) {
                return false;
            }
        }
        RelicStore relics = s.play().relics();
        for (int id = 0; id < relics.count(); id++) {
            if (relics.kind(id) == RelicStore.GROUND
                    && Math.max(Math.abs(relics.a(id) - x), Math.abs(relics.c(id) - z)) < spread) {
                return false;
            }
        }
        return true;
    }

    /** SplitMix64 finalizer over the seed and a separate position in its Weyl sequence. */
    static int sample(long seed, int index, int bound) {
        long mixed = seed + (index + 1L) * 0x9e3779b97f4a7c15L;
        mixed = (mixed ^ (mixed >>> 30)) * 0xbf58476d1ce4e5b9L;
        mixed = (mixed ^ (mixed >>> 27)) * 0x94d049bb133111ebL;
        return (int) Long.remainderUnsigned(mixed ^ (mixed >>> 31), bound);
    }
}
