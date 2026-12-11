package dev.strategos.core.sim.econ;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.Placing;
import dev.strategos.core.sim.nav.GridAStar;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PathStatus;
import dev.strategos.core.sim.nav.SurfaceGrid;
import org.jspecify.annotations.Nullable;

/**
 * Where a ship delivers (UNIT-08, ADR-0035): the water side of a dropsite, and the dropsite nearest by water.
 *
 * <p>A dock's water side is the cell of the water grid beside its footprint, corners too, nearest the ship, the lower X
 * and then Z on a tie: a function of the two grids and the ship's place. The dropsite a ship goes to is the faction's
 * nearest that takes the load, by the cost of the water path to that cell ({@link GridAStar}, within {@value
 * #SEARCH_CAP} expansions) and not by the straight line, so a dock across a peninsula or on another lake is not
 * chosen over one a short sail away; a dropsite whose water side the ship cannot reach is not a candidate, and a
 * handle breaks a tie. A choice is made once a trip, never a tick.
 */
@CoreApi
public final class Docks {
    /** The most nodes one search expands. */
    public static final int SEARCH_CAP = 60_000;

    private Docks() {}

    /** The centre of dock {@code building}'s water-side cell nearest (x, z) as {@code {x, z}}, or null when it has none. */
    public static double @Nullable [] waterSide(MatchState s, int building, double x, double z) {
        int[] cell = s.scratch().cell();
        return waterCell(s, building, x, z, cell) ? new double[] {cell[0] + 0.5, cell[1] + 0.5} : null;
    }

    /** As {@link #waterSide}, the cell's column written to {@code out} as {x, z}; whether the building has one. */
    private static boolean waterCell(MatchState s, int building, double x, double z, int[] out) {
        Footprint at = s.footprintOf(building);
        SurfaceGrid water = s.surfaces(MobilityClass.NAVAL);
        MatchBounds bounds = s.config().bounds();
        double bestD = Double.POSITIVE_INFINITY;
        for (int cx = at.anchorX() - 1; cx <= at.anchorX() + at.spanX(); cx++) {
            for (int cz = at.anchorZ() - 1; cz <= at.anchorZ() + at.spanZ(); cz++) {
                boolean ring = cx < at.anchorX()
                        || cz < at.anchorZ()
                        || cx >= at.anchorX() + at.spanX()
                        || cz >= at.anchorZ() + at.spanZ();
                if (!ring
                        || cx < 0
                        || cz < 0
                        || cx >= bounds.sizeX()
                        || cz >= bounds.sizeZ()
                        || s.footprintAt(cx, cz)
                        || Double.isNaN(Placing.standFloor(water, bounds, cx, cz))) {
                    continue;
                }
                double d = DetMath.length(cx + 0.5 - x, cz + 0.5 - z);
                if (d < bestD) { // cells ascend by x and then z: the first of equals wins
                    bestD = d;
                    out[0] = cx;
                    out[1] = cz;
                }
            }
        }
        return bestD != Double.POSITIVE_INFINITY;
    }

    /**
     * Faction {@code faction}'s dropsite taking {@code resource} nearest ship {@code unit} by water, or 0 when it has
     * none the ship can sail to.
     */
    public static int nearest(MatchState s, int faction, int resource, int unit) {
        long start = s.scratch().economyTimes().start();
        int found = search(s, faction, resource, unit);
        s.scratch().economyTimes().dropsite(start);
        return found;
    }

    private static int search(MatchState s, int faction, int resource, int unit) {
        BuildingStore b = s.buildings();
        if (b.empty()) {
            return 0;
        }
        double x = s.motion().x(unit);
        double z = s.motion().z(unit);
        SurfaceGrid water = s.surfaces(MobilityClass.NAVAL);
        int from = nodeOf(s, water, unit);
        if (from < 0) {
            return 0;
        }
        GridAStar astar = s.scratch().gridSearch();
        int[] cell = s.scratch().cell();
        int tokens = Dropsites.tokenPath(s);
        if (tokens < 0) {
            return 0;
        }
        String id = s.config().rules().economy().resources().get(resource).id();
        int best = 0;
        double bestCost = Double.POSITIVE_INFINITY;
        for (int k = 0; k < b.capacity(); k++) { // by slot, as handles() lists them: the lower wins a tie
            int handle = b.handleAt(k);
            if (handle == Handle.NONE
                    || !Dropsites.takes(s, handle, faction, id, tokens)
                    || !waterCell(s, handle, x, z, cell)) {
                continue;
            }
            int gx = cell[0];
            int gz = cell[1];
            if (!reachable(water, from, gx, gz)) {
                continue;
            }
            GridAStar.Result r = astar.searchBelow(water, from, gx, gz, SEARCH_CAP, bestCost);
            if (r.status() == PathStatus.OK && r.cost() < bestCost) {
                bestCost = r.cost();
                best = handle;
            }
        }
        return best;
    }

    /** Whether a surface of column ({@code x}, {@code z}) lies in the component of node {@code from}. */
    private static boolean reachable(SurfaceGrid water, int from, int x, int z) {
        int component = water.component(from);
        for (int layer = 0; layer < water.count(x, z); layer++) {
            if (water.component(water.node(x, z, layer)) == component) {
                return true;
            }
        }
        return false;
    }

    /** The node of the water grid under unit {@code unit}: the layer of its column nearest its height; -1 for none. */
    private static int nodeOf(MatchState s, SurfaceGrid water, int unit) {
        int x = (int) Math.floor(s.motion().x(unit));
        int z = (int) Math.floor(s.motion().z(unit));
        if (!water.inside(x, z) || water.count(x, z) == 0) {
            return -1;
        }
        double y16 = (s.motion().y(unit) - s.config().bounds().minY()) * 16;
        int best = 0;
        double bestD = Double.POSITIVE_INFINITY;
        for (int layer = 0; layer < water.count(x, z); layer++) {
            double d = Math.abs(water.absFloor(x, z, layer) - y16);
            if (d < bestD) {
                bestD = d;
                best = layer;
            }
        }
        return water.node(x, z, best);
    }
}
