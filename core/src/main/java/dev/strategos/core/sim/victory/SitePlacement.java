package dev.strategos.core.sim.victory;

import dev.strategos.core.content.StartSlot;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchState;
import java.util.BitSet;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Where a match's sacred sites stand (MATCH-15, M14 T13), on the model of {@link RelicPlacement}. An authored map names
 * columns, taken as they are when a 3 by 3 pad fits there. For the rest the match's seed decides: the Nth candidate is a
 * SplitMix64 draw over the seed (a stream of its own, apart from the relics'), taken when its pad fits on land a unit can
 * reach from a start slot, at least {@link #START_CLEAR} columns (Chebyshev) from every start slot and {@link #SPREAD}
 * from every site before it. When {@link #TRIES} draws find none the two distances are halved, up to {@link
 * #RELAXATIONS} times and then dropped, so a small or crowded map still gets its sites.
 */
final class SitePlacement {
    /** Columns from the edge of the match no seeded site lies within. */
    static final int MARGIN = 12;

    /** How far a seeded site keeps from every start slot, in columns. */
    static final int START_CLEAR = 20;

    /** How far a seeded site keeps from the sites before it, in columns. */
    static final int SPREAD = 32;

    /** Draws per distance setting. */
    static final int TRIES = 128;

    /** How many times the distances are halved before they are dropped. */
    static final int RELAXATIONS = 3;

    /** How much the pad's columns may differ in floor from the beacon's: a pad on a cliff is no pad. */
    static final double FLATNESS = 1.0;

    /** Separates the sites' draws from the relics' over the same seed. */
    private static final long SALT = 0x5349544553L;

    private SitePlacement() {}

    /** Puts a site on each of {@code cells} ({@code {x, z}} pairs) where a pad fits, and {@code seeded} more by the seed; how many. */
    static int place(MatchState s, List<int[]> cells, int seeded) {
        BitSet reach = RelicPlacement.reachFromStarts(s);
        int placed = 0;
        for (int[] cell : cells) {
            if (add(s, cell[0], cell[1], reach)) {
                placed++;
            }
        }
        long seed = s.config().seed() + SALT;
        int draw = 0;
        for (int k = 0; k < seeded && s.play().sites().count() < SiteStore.MAX; k++) {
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

    /** Adds a site whose beacon stands on column ({@code x}, {@code z}) when its whole pad is free, flat land a unit can reach. */
    private static boolean add(MatchState s, int x, int z, @Nullable BitSet reach) {
        MatchBounds bounds = s.config().bounds();
        double centre = Relics.floor(s, x, z);
        if (Double.isNaN(centre) || !RelicPlacement.reached(s.surfaces(), reach, x, z)) {
            return false;
        }
        for (int dx = -SiteStore.REACH; dx <= SiteStore.REACH; dx++) {
            for (int dz = -SiteStore.REACH; dz <= SiteStore.REACH; dz++) {
                int px = x + dx;
                int pz = z + dz;
                if (!bounds.contains(px + 0.5, pz + 0.5)
                        || s.footprintAt(px, pz)
                        || s.nodes().occupiesColumn(px, pz)
                        || s.play().treasures().occupied(px, pz)
                        || s.play().relics().groundAt(px, pz)
                        || s.play().sites().occupies(px, pz)) {
                    return false;
                }
                double floor = Relics.floor(s, px, pz);
                if (Double.isNaN(floor) || Math.abs(floor - centre) > FLATNESS) {
                    return false;
                }
            }
        }
        for (int id = 0; id < s.play().sites().count(); id++) { // two pads never touch
            if (Math.abs(s.play().sites().x(id) - x) <= 2 * SiteStore.REACH + 1
                    && Math.abs(s.play().sites().z(id) - z) <= 2 * SiteStore.REACH + 1) {
                return false;
            }
        }
        return s.play().sites().add(x, (int) Math.floor(centre), z) >= 0;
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
        return new int[] {
            marginX + RelicPlacement.sample(seed, 2 * draw, spanX),
            marginZ + RelicPlacement.sample(seed, 2 * draw + 1, spanZ)
        };
    }

    private static boolean clearOf(MatchState s, int x, int z, int clear, int spread) {
        for (StartSlot start : s.config().starts()) {
            if (Math.max(Math.abs(start.x() - x), Math.abs(start.z() - z)) < clear) {
                return false;
            }
        }
        SiteStore sites = s.play().sites();
        for (int id = 0; id < sites.count(); id++) {
            if (Math.max(Math.abs(sites.x(id) - x), Math.abs(sites.z(id) - z)) < spread) {
                return false;
            }
        }
        return true;
    }
}
