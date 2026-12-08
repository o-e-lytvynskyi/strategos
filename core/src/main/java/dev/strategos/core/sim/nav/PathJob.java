package dev.strategos.core.sim.nav;

import dev.strategos.core.port.JobScratch;
import dev.strategos.core.port.PureJob;
import dev.strategos.core.shared.DetMath;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One request's search (04 §9.3): the goal made reachable, then A* over the grid as it was when the request was made,
 * across three levels depending on page distance (then string pulling). Below {@value #HIERARCHICAL_PAGES} pages (or
 * with {@code gates != null}), level 0 ({@link GridAStar}) searches flat within {@link #NEAR_CAP}, falling back to
 * level 1 on {@code PARTIAL}. From {@value #HIERARCHICAL_PAGES} pages up (or unclustered grids), level 1 ({@link
 * HierarchicalSearch}, PATH-08) searches the page-portal graph ({@link Portals}) and refines per page, falling back to
 * flat A* on null. From {@value #CLUSTER_PAGES} pages up on a clustered grid, level 2 ({@link ClusterSearch}, PATH-13)
 * finds a cluster-entrance chain and {@link HierarchicalSearch} tries {@link HierarchicalSearch.Route#CORRIDOR} (level 1
 * restricted to the one-ring corridor around the chain), then {@link HierarchicalSearch.Route#LEGS} (cluster-by-cluster
 * level-1 refinement of the chain), then {@link HierarchicalSearch.Route#UNRESTRICTED} level 1, and finally flat A*
 * carrying every failed stage's expansions. Pure: the grid is immutable (copy-on-write), and the search's scratch
 * belongs to the thread that runs it.
 */
public record PathJob(SurfaceGrid grid, PathRequest request, GateLinks.@Nullable Pass gates)
        implements PureJob<PathResult> {
    /** A search that crosses no gates. */
    public PathJob(SurfaceGrid grid, PathRequest request) {
        this(grid, request, null);
    }

    /**
     * Goals this many pages away or more are searched in two levels (PATH-08). A nearer one is searched flat, within
     * {@link #NEAR_CAP} expansions, and in two levels when that is not enough: a near goal behind a long detour.
     */
    static final int HIERARCHICAL_PAGES = 4;

    /** Goals this many pages away or more on a clustered grid use the second HPA* level first (PATH-13). */
    static final int CLUSTER_PAGES = 16;

    static final int NEAR_CAP = 4_000;

    /** A goal point, its column, and the columns inspected to find it (counted as expansions). */
    record Goal(double x, double z, int columnX, int columnZ, int inspected) {}

    private record Prepared(
            GridAStar.Result result,
            @Nullable Goal goal,
            @Nullable CoarseStretch coarse) {}

    private record SearchOutcome(
            GridAStar.Result result, @Nullable CoarseStretch coarse) {}

    @Override
    public PathResult run(JobScratch scratch) {
        return run(scratch, CLUSTER_PAGES);
    }

    PathResult run(JobScratch scratch, int clusterPages) {
        Prepared prepared = prepareAndSearch(scratch, clusterPages);
        GridAStar.Result found = prepared.result();
        Goal goal = prepared.goal();
        if (goal == null) {
            return new PathResult(request.id(), found.status(), PathStore.Waypoints.NONE, found.expansions());
        }
        CoarseStretch coarse = prepared.coarse();
        PathStore.Waypoints waypoints = StringPuller.pull(
                grid,
                found.nodes(),
                found.status() == PathStatus.OK && coarse == null,
                goal.x(),
                goal.z(),
                request.fromX(),
                request.fromZ());
        return new PathResult(request.id(), found.status(), waypoints, found.expansions(), List.of(), coarse);
    }

    /** Raw grid-node result before string pulling (used by equivalence checks). */
    GridAStar.Result search(JobScratch scratch, int clusterPages) {
        return prepareAndSearch(scratch, clusterPages).result();
    }

    private Prepared prepareAndSearch(JobScratch scratch, int clusterPages) {
        int from = request.fromNode();
        if (!grid.resident(grid.nodeX(from) >> 4, grid.nodeZ(from) >> 4)) {
            return new Prepared(new GridAStar.Result(PathStatus.NO_PATH, new int[0], 0, 0), null, null);
        }
        int rawGoalX = PathService.clampColumn(request.goalX(), grid.sizeX());
        int rawGoalZ = PathService.clampColumn(request.goalZ(), grid.sizeZ());
        boolean rawGoalResident = grid.resident(rawGoalX >> 4, rawGoalZ >> 4);
        if (!rawGoalResident && (grid.clusters() == null || gates != null)) {
            return new Prepared(new GridAStar.Result(PathStatus.NO_PATH, new int[0], 0, 0), null, null);
        }
        GridAStar search = scratch.get(GridAStar.class, GridAStar::new);
        BitSet reachable = grid.reachableFrom(from);
        if (gates != null) {
            gates.extend(grid.components(), reachable); // PATH-12: and across the gates its faction may use
        }
        Goal goal;
        if (!rawGoalResident) {
            int rawGoalPage = (rawGoalZ >> 4) * grid.pagesX() + (rawGoalX >> 4);
            if (!grid.components().pageHas(rawGoalPage, reachable)) {
                return new Prepared(new GridAStar.Result(PathStatus.NO_PATH, new int[0], 0, 0), null, null);
            }
            goal = new Goal(request.goalX(), request.goalZ(), rawGoalX, rawGoalZ, 0);
        } else {
            goal = makeGoalReachable(grid, reachable, request.goalX(), request.goalZ());
            if (!grid.resident(goal.columnX() >> 4, goal.columnZ() >> 4)) {
                return new Prepared(
                        new GridAStar.Result(PathStatus.NO_PATH, new int[0], 0, goal.inspected()), null, null);
            }
        }
        SearchOutcome outcome = search(scratch, search, reachable, from, goal, clusterPages, rawGoalResident);
        GridAStar.Result found = outcome.result();
        if (found.status() == PathStatus.NO_PATH && grid.backlog() > 0) {
            // a paced grid still catching up with published pages has no second level for the page it stands on or
            // heads for: the flat search that stands in gives up at its cap, which is not "no path" (the components
            // are exact, so a goal they rule out was answered above): ask again once the backlog has settled
            found = new GridAStar.Result(PathStatus.BUSY, found.nodes(), found.cost(), found.expansions());
        }
        GridAStar.Result total = new GridAStar.Result(
                found.status(), found.nodes(), found.cost(), found.expansions() + goal.inspected());
        return new Prepared(total, goal, outcome.coarse());
    }

    private SearchOutcome search(
            JobScratch scratch,
            GridAStar search,
            BitSet reachable,
            int from,
            Goal goal,
            int clusterPages,
            boolean goalResident) {
        int pages = Math.max(
                Math.abs((grid.nodeX(from) >> 4) - (goal.columnX() >> 4)),
                Math.abs((grid.nodeZ(from) >> 4) - (goal.columnZ() >> 4)));
        HierarchicalSearch hierarchical = scratch.get(HierarchicalSearch.class, HierarchicalSearch::new);
        if (gates != null) { // PATH-12: the portal graph knows no gates; a unit that may cross one searches flat
            return new SearchOutcome(
                    search.search(grid, from, goal.columnX(), goal.columnZ(), request.cap(), gates), null);
        }
        if (!goalResident) {
            GridAStar.@Nullable Result far = (pages >= clusterPages && grid.clusters() != null)
                    ? hierarchical.searchClustered(
                            grid, search, from, goal.columnX(), goal.columnZ(), reachable, request.cap())
                    : hierarchical.search(grid, search, from, goal.columnX(), goal.columnZ(), reachable, request.cap());
            if (far != null) {
                return new SearchOutcome(far, hierarchical.lastCoarse());
            }
            return new SearchOutcome(
                    new GridAStar.Result(PathStatus.NO_PATH, new int[0], 0, hierarchical.lastFailedExpansions()), null);
        }
        if (pages >= clusterPages && grid.clusters() != null) {
            GridAStar.@Nullable Result far = hierarchical.searchClustered(
                    grid, search, from, goal.columnX(), goal.columnZ(), reachable, request.cap());
            if (far != null) {
                return new SearchOutcome(far, hierarchical.lastCoarse());
            }
            GridAStar.Result flat = search.search(grid, from, goal.columnX(), goal.columnZ(), request.cap());
            return new SearchOutcome(
                    new GridAStar.Result(
                            flat.status(),
                            flat.nodes(),
                            flat.cost(),
                            flat.expansions() + hierarchical.lastFailedExpansions()),
                    null);
        }
        if (pages >= HIERARCHICAL_PAGES) {
            GridAStar.@Nullable Result far =
                    hierarchical.search(grid, search, from, goal.columnX(), goal.columnZ(), reachable, request.cap());
            return far != null
                    ? new SearchOutcome(far, hierarchical.lastCoarse())
                    : new SearchOutcome(search.search(grid, from, goal.columnX(), goal.columnZ(), request.cap()), null);
        }
        GridAStar.Result found =
                search.search(grid, from, goal.columnX(), goal.columnZ(), Math.min(request.cap(), NEAR_CAP));
        if ((found.status() == PathStatus.PARTIAL || (found.status() == PathStatus.NO_PATH && grid.clusters() != null))
                && pages > 0) {
            GridAStar.@Nullable Result far =
                    hierarchical.search(grid, search, from, goal.columnX(), goal.columnZ(), reachable, request.cap());
            if (far != null) { // a near goal behind a long detour or across a summary band
                return new SearchOutcome(
                        new GridAStar.Result(
                                far.status(), far.nodes(), far.cost(), far.expansions() + found.expansions()),
                        hierarchical.lastCoarse());
            }
        }
        return new SearchOutcome(found, null);
    }

    /**
     * PATH-04: the goal itself when a surface of its column is in one of the {@code reachable} components; otherwise
     * the centre of the nearest column that has one. Pages are searched in rings around the goal's page, those holding the component
     * only; in each, the columns by distance to the goal (squared, in millionths of a block), skipping by the
     * component's column mask, to the first that holds it, which counts as an inspected column. Rings stop once no
     * page of the next can hold a nearer column. Ties go to the page, then the column, met first.
     */
    static Goal makeGoalReachable(SurfaceGrid grid, BitSet reachable, double gx, double gz) {
        int cx = PathService.clampColumn(gx, grid.sizeX());
        int cz = PathService.clampColumn(gz, grid.sizeZ());
        if (holds(grid, cx, cz, reachable)) {
            return new Goal(gx, gz, cx, cz, 0);
        }
        int gpx = cx >> 4;
        int gpz = cz >> 4;
        int inspected = 0;
        int bestX = -1;
        int bestZ = -1;
        double bestDistance = Double.POSITIVE_INFINITY;
        long[] order = new long[SurfacePage.COLUMNS];
        int rings = Math.max(grid.pagesX(), grid.pagesZ());
        for (int r = 0; r <= rings; r++) {
            if ((r - 1) * (double) VoxelSlice.SIDE > bestDistance) {
                break;
            }
            for (int pz = gpz - r; pz <= gpz + r; pz++) {
                for (int px = gpx - r; px <= gpx + r; px++) {
                    if (Math.max(Math.abs(px - gpx), Math.abs(pz - gpz)) != r
                            || px < 0
                            || pz < 0
                            || px >= grid.pagesX()
                            || pz >= grid.pagesZ()
                            || !grid.resident(px, pz)
                            || !grid.components().pageHas(pz * grid.pagesX() + px, reachable)) {
                        continue;
                    }
                    int page = pz * grid.pagesX() + px;
                    for (int column = 0; column < SurfacePage.COLUMNS; column++) {
                        double dx = px * 16 + column / 16 + 0.5 - gx;
                        double dz = pz * 16 + column % 16 + 0.5 - gz;
                        long squared = Math.round((dx * dx + dz * dz) * (1 << 20)); // to 1e-6 block², < 2^44
                        order[column] = squared << 8 | column;
                    }
                    Arrays.sort(order);
                    for (long key : order) {
                        int column = (int) (key & 0xFF);
                        if (!grid.components().columnHas(page, column, reachable)) {
                            continue; // the page's column mask answers without a look at the column
                        }
                        int x = px * 16 + column / 16;
                        int z = pz * 16 + column % 16;
                        double distance = DetMath.length(x + 0.5 - gx, z + 0.5 - gz);
                        inspected++;
                        if (distance < bestDistance) {
                            bestX = x;
                            bestZ = z;
                            bestDistance = distance;
                        }
                        break; // the page's nearest holding column
                    }
                }
            }
        }
        if (bestX < 0) {
            return new Goal(gx, gz, cx, cz, inspected); // nothing holds it: the search ends as near as it gets
        }
        return new Goal(bestX + 0.5, bestZ + 0.5, bestX, bestZ, inspected);
    }

    private static boolean holds(SurfaceGrid grid, int x, int z, BitSet reachable) {
        int count = grid.count(x, z);
        for (int layer = 0; layer < count; layer++) {
            if (reachable.get(grid.component(grid.node(x, z, layer)))) {
                return true;
            }
        }
        return false;
    }
}
