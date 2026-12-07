package dev.strategos.core.sim.nav;

import dev.strategos.core.shared.HotPath;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A long path in two levels (PATH-08, HPA*, 04 §9.3 stage 2). The start joins its page's portals by a Dijkstra inside
 * the page, the goal column (its reachable surfaces) by one backward inside its page; A* over the portal graph, with
 * the octile heuristic and at most {@value #ABSTRACT_CAP} expansions, gives a chain of portals; each step of the chain
 * inside a page is then searched for in that page alone, and a step across a border is that border's link. The
 * result costs what the abstract chain cost, and every expansion counts: the Dijkstras', the abstract search's and
 * the refinements'. At the abstract cap the path is {@code PARTIAL}, to the expanded portal nearest the goal (least
 * h, then g, then id). One instance per thread.
 */
@HotPath
final class HierarchicalSearch {
    static final int ABSTRACT_CAP = 4_000;

    enum Route {
        CORRIDOR,
        LEGS,
        UNRESTRICTED
    }

    private static final int START = -1;
    private static final int GOAL = -2;

    private final Portals.Dijkstra dijkstra = new Portals.Dijkstra();
    private final ClusterSearch clusterSearch = new ClusterSearch();
    private double[] startCost = new double[64];
    private double[] goalCost = new double[64];
    private int[] fullChain = new int[256];
    private int[] legScratch = new int[64];
    private int[] corridorStamp = new int[64];
    private int corridorEpoch;
    private int legExpansions;
    private int stageExpansions;
    private int lastRefineExpansions;
    private int failedExpansions;
    private Route lastRoute = Route.UNRESTRICTED;
    private @Nullable CoarseStretch lastCoarse;
    private int lastChainLength;

    private int[] node = new int[1_024];
    private double[] g = new double[1_024];
    private double[] f = new double[1_024];
    private double[] h = new double[1_024];
    private int[] parent = new int[1_024];
    private int[] heapAt = new int[1_024];
    private int[] heap = new int[1_024];
    private int size;
    private int heapSize;
    private int[] keys = new int[2_048];
    private int[] values = new int[2_048];
    private int[] stamps = new int[2_048];
    private int stamp;

    /**
     * The path from {@code from} to column ({@code goalX}, {@code goalZ}), whose surfaces in {@code reachable}
     * components are the goal; null when the portal graph finds none, so the caller searches flat.
     */
    GridAStar.@Nullable Result search(
            SurfaceGrid grid, GridAStar low, int from, int goalX, int goalZ, BitSet reachable, int cap) {
        return search(grid, low, from, goalX, goalZ, reachable, cap, false);
    }

    /**
     * As {@link #search}, using the second-level cluster graph ({@link Clusters}) to narrow level 1 to a corridor of
     * clusters when the grid has clusters and start and goal lie in different clusters.
     */
    GridAStar.@Nullable Result searchClustered(
            SurfaceGrid grid, GridAStar low, int from, int goalX, int goalZ, BitSet reachable, int cap) {
        return search(grid, low, from, goalX, goalZ, reachable, cap, true);
    }

    Route lastRoute() {
        return lastRoute;
    }

    int lastFailedExpansions() {
        return failedExpansions;
    }

    @Nullable CoarseStretch lastCoarse() {
        return lastCoarse;
    }

    int[] lastChain() {
        return fullChain;
    }

    int lastChainLength() {
        return lastChainLength;
    }

    private GridAStar.@Nullable Result search(
            SurfaceGrid grid,
            GridAStar low,
            int from,
            int goalX,
            int goalZ,
            BitSet reachable,
            int cap,
            boolean clustered) {
        lastRoute = Route.UNRESTRICTED;
        failedExpansions = 0;
        lastCoarse = null;
        lastChainLength = 0;
        Portals portals = grid.portals();
        int fromPage = page(grid, grid.nodeX(from), grid.nodeZ(from));
        int goalPage = page(grid, goalX, goalZ);
        boolean allowSummaries = grid.clusters() != null;
        if (fromPage == goalPage
                || !grid.resident(fromPage % grid.pagesX(), fromPage / grid.pagesX())
                || (!allowSummaries && !grid.resident(goalPage % grid.pagesX(), goalPage / grid.pagesX()))) {
            return null;
        }
        if (portals.pending(fromPage) || portals.pending(goalPage)) {
            return null; // a paced grid has not settled the page's nodes yet: the caller searches flat
        }
        Portals.Node startPage = portals.page(fromPage);
        Portals.Node endPage = portals.page(goalPage);
        if (startCost.length < startPage.nodes.length) {
            startCost = new double[startPage.nodes.length];
        }
        if (goalCost.length < endPage.nodes.length) {
            goalCost = new double[endPage.nodes.length];
        }
        int expansions = 0;

        dijkstra.from(grid, fromPage % grid.pagesX(), fromPage / grid.pagesX(), from);
        expansions += dijkstra.popped();
        for (int i = 0; i < startPage.nodes.length; i++) {
            startCost[i] = dijkstra.distance(grid, startPage.nodes[i]);
        }
        if (grid.resident(goalPage % grid.pagesX(), goalPage / grid.pagesX())) {
            int[] goals = goalSurfaces(grid, goalX, goalZ, reachable);
            if (goals.length == 0) {
                failedExpansions = expansions;
                return null;
            }
            dijkstra.to(grid, goalPage % grid.pagesX(), goalPage / grid.pagesX(), goals);
            expansions += dijkstra.popped();
            for (int i = 0; i < endPage.nodes.length; i++) {
                goalCost[i] = dijkstra.distance(grid, endPage.nodes[i]);
            }
        } else {
            boolean anyGoalPortal = false;
            for (int i = 0; i < endPage.nodes.length; i++) {
                int pNode = endPage.nodes[i];
                if (reachable.get(grid.component(pNode))) {
                    goalCost[i] = GridAStar.octile(grid.nodeX(pNode), grid.nodeZ(pNode), goalX, goalZ);
                    anyGoalPortal = true;
                } else {
                    goalCost[i] = Portals.NONE;
                }
            }
            if (!anyGoalPortal) {
                failedExpansions = expansions;
                return null;
            }
        }

        Clusters clusters = clustered ? grid.clusters() : null;
        if (clusters != null) {
            int startCluster = clusters.clusterOfPage(fromPage % grid.pagesX(), fromPage / grid.pagesX());
            int goalCluster = clusters.clusterOfPage(goalPage % grid.pagesX(), goalPage / grid.pagesX());
            // a cluster waiting for its rebuild is absent at level 2: an end in one searches level 1 alone
            if (startCluster != goalCluster && !clusters.dirty(startCluster) && !clusters.dirty(goalCluster)) {
                boolean chainFound = clusterSearch.findChain(
                        grid,
                        clusters,
                        from,
                        fromPage,
                        goalPage,
                        goalX,
                        goalZ,
                        startCluster,
                        goalCluster,
                        startCost,
                        goalCost);
                expansions += clusterSearch.lastExpansions();
                if (chainFound) {
                    buildCorridor(grid, clusters, startCluster, goalCluster);
                    GridAStar.Result corridorResult = searchLevel1(
                            grid,
                            low,
                            portals,
                            clusters,
                            allowSummaries,
                            startPage,
                            from,
                            goalX,
                            goalZ,
                            goalPage,
                            cap,
                            expansions);
                    if (corridorResult != null) {
                        lastRoute = Route.CORRIDOR;
                        return corridorResult;
                    }
                    expansions += stageExpansions;

                    GridAStar.Result legsResult = refineClusterChain(
                            grid, low, portals, clusters, startPage, from, goalX, goalZ, goalPage, cap, expansions);
                    if (legsResult != null) {
                        lastRoute = Route.LEGS;
                        return legsResult;
                    }
                    expansions += legExpansions;
                }
            }
        }
        GridAStar.Result unrestricted = searchLevel1(
                grid, low, portals, null, allowSummaries, startPage, from, goalX, goalZ, goalPage, cap, expansions);
        if (unrestricted == null) {
            failedExpansions = expansions + stageExpansions;
        }
        return unrestricted;
    }

    private void buildCorridor(SurfaceGrid grid, Clusters clusters, int startCluster, int goalCluster) {
        int count = clusters.count();
        if (corridorStamp.length < count) {
            corridorStamp = new int[count];
        }
        if (++corridorEpoch == 0) {
            Arrays.fill(corridorStamp, 0);
            corridorEpoch = 1;
        }
        markClusterRing(clusters, startCluster);
        markClusterRing(clusters, goalCluster);
        int[] l2Chain = clusterSearch.chain();
        int l2Len = clusterSearch.chainLength();
        for (int i = 1; i < l2Len - 1; i++) {
            markClusterRing(clusters, clusters.clusterOf(grid, l2Chain[i]));
        }
    }

    private void markClusterRing(Clusters clusters, int clusterIdx) {
        int cx = clusterIdx % clusters.clustersX();
        int cz = clusterIdx / clusters.clustersX();
        int x0 = Math.max(0, cx - 1);
        int x1 = Math.min(clusters.clustersX() - 1, cx + 1);
        int z0 = Math.max(0, cz - 1);
        int z1 = Math.min(clusters.clustersZ() - 1, cz + 1);
        for (int nz = z0; nz <= z1; nz++) {
            int row = nz * clusters.clustersX();
            for (int nx = x0; nx <= x1; nx++) {
                corridorStamp[row + nx] = corridorEpoch;
            }
        }
    }

    private boolean inCorridor(Clusters clusters, int px, int pz) {
        return corridorStamp[clusters.clusterOfPage(px, pz)] == corridorEpoch;
    }

    private GridAStar.@Nullable Result refineClusterChain(
            SurfaceGrid grid,
            GridAStar low,
            Portals portals,
            Clusters clusters,
            Portals.Node startPage,
            int from,
            int goalX,
            int goalZ,
            int goalPage,
            int cap,
            int baseExpansions) {
        legExpansions = 0;
        int[] l2Chain = clusterSearch.chain();
        int l2Len = clusterSearch.chainLength();
        int fullLen = 0;
        fullChain[fullLen++] = START;

        int firstEnt = l2Chain[1];
        int startCluster = clusters.clusterOf(grid, firstEnt);
        int firstLen = searchClusterLeg(
                grid,
                portals,
                clusters,
                startCluster,
                START,
                firstEnt,
                startPage,
                from,
                goalPage,
                grid.nodeX(firstEnt),
                grid.nodeZ(firstEnt));
        if (firstLen < 0) {
            return null;
        }
        fullLen = appendTail(fullLen, firstLen);

        for (int i = 1; i <= l2Len - 3; i++) {
            int u = l2Chain[i];
            int v = l2Chain[i + 1];
            int cu = clusters.clusterOf(grid, u);
            int cv = clusters.clusterOf(grid, v);
            if (cu != cv) {
                fullChain = append(fullChain, fullLen++, v);
            } else if (u != v) {
                int len = searchClusterLeg(
                        grid, portals, clusters, cu, u, v, startPage, from, goalPage, grid.nodeX(v), grid.nodeZ(v));
                if (len < 0) {
                    return null;
                }
                fullLen = appendTail(fullLen, len);
            }
        }

        int lastEnt = l2Chain[l2Len - 2];
        int goalCluster = clusters.clusterOf(grid, lastEnt);
        int goalLen = searchClusterLeg(
                grid, portals, clusters, goalCluster, lastEnt, GOAL, startPage, from, goalPage, goalX, goalZ);
        if (goalLen < 0) {
            return null;
        }
        fullLen = appendTail(fullLen, goalLen);

        GridAStar.Result result = refineChain(
                grid,
                low,
                portals,
                from,
                goalX,
                goalZ,
                cap,
                fullChain,
                fullLen,
                PathStatus.OK,
                baseExpansions + legExpansions);
        if (result == null) {
            legExpansions += lastRefineExpansions;
        }
        return result;
    }

    private int appendTail(int fullLen, int legLen) {
        int needed = fullLen + (legLen - 1);
        if (fullChain.length < needed) {
            fullChain = Arrays.copyOf(fullChain, Math.max(needed, fullChain.length * 2));
        }
        System.arraycopy(legScratch, 1, fullChain, fullLen, legLen - 1);
        return needed;
    }

    /** Runs level-1 A* inside {@code targetCluster} from {@code legFrom} to {@code legTo}; returns leg length or -1. */
    private int searchClusterLeg(
            SurfaceGrid grid,
            Portals portals,
            Clusters clusters,
            int targetCluster,
            int legFrom,
            int legTo,
            Portals.Node startPage,
            int from,
            int goalPage,
            int hx,
            int hz) {
        int cx = targetCluster % clusters.clustersX();
        int cz = targetCluster / clusters.clustersX();
        int px0 = cx * Clusters.SIDE;
        int px1 = Math.min(px0 + Clusters.SIDE, grid.pagesX());
        int pz0 = cz * Clusters.SIDE;
        int pz1 = Math.min(pz0 + Clusters.SIDE, grid.pagesZ());

        size = 0;
        heapSize = 0;
        if (++stamp == 0) {
            Arrays.fill(stamps, 0);
            stamp = 1;
        }
        int startX = legFrom == START ? grid.nodeX(from) : grid.nodeX(legFrom);
        int startZ = legFrom == START ? grid.nodeZ(from) : grid.nodeZ(legFrom);
        int startSlot = slot(legFrom, GridAStar.octile(startX, startZ, hx, hz));
        g[startSlot] = 0;
        f[startSlot] = h[startSlot];
        parent[startSlot] = -1;
        push(startSlot);

        int abstractExpansions = 0;
        int found = -1;
        while (heapSize > 0) {
            int s = pop();
            abstractExpansions++;
            if (node[s] == legTo) {
                found = s;
                break;
            }
            if (abstractExpansions >= ABSTRACT_CAP) {
                break;
            }
            if (node[s] == START) {
                for (int i = 0; i < startPage.nodes.length; i++) {
                    if (startCost[i] < Portals.NONE) {
                        relax(grid, s, startPage.nodes[i], startCost[i], hx, hz);
                    }
                }
                continue;
            }
            int at = node[s];
            int p = page(grid, grid.nodeX(at), grid.nodeZ(at));
            int px = p % grid.pagesX();
            int pz = p / grid.pagesX();
            if (px < px0 || px >= px1 || pz < pz0 || pz >= pz1) {
                continue;
            }
            Portals.Node here = portals.page(p);
            int i = here.indexOf(at);
            int k = here.nodes.length;
            for (int j = 0; j < k; j++) {
                double c = here.cost[i * k + j];
                if (j != i && c < Portals.NONE) {
                    relax(grid, s, here.nodes[j], c, hx, hz);
                }
            }
            for (int e = here.crossStart[i]; e < here.crossStart[i + 1]; e++) {
                int target = here.crossNode[e];
                int tp = page(grid, grid.nodeX(target), grid.nodeZ(target));
                int tpx = tp % grid.pagesX();
                int tpz = tp / grid.pagesX();
                if (tpx >= px0 && tpx < px1 && tpz >= pz0 && tpz < pz1) {
                    relax(grid, s, target, here.crossCost[e], hx, hz);
                }
            }
            if (legTo == GOAL && p == goalPage && goalCost[i] < Portals.NONE) {
                relax(grid, s, GOAL, goalCost[i], hx, hz);
            }
        }
        legExpansions += abstractExpansions;
        if (found < 0) {
            return -1;
        }
        int length = 0;
        for (int s = found; s >= 0; s = parent[s]) {
            length++;
        }
        if (legScratch.length < length) {
            legScratch = new int[length];
        }
        for (int s = found, i = length - 1; s >= 0; s = parent[s], i--) {
            legScratch[i] = node[s];
        }
        return length;
    }

    private GridAStar.@Nullable Result searchLevel1(
            SurfaceGrid grid,
            GridAStar low,
            Portals portals,
            @Nullable Clusters corridorClusters,
            boolean allowSummaries,
            Portals.Node startPage,
            int from,
            int goalX,
            int goalZ,
            int goalPage,
            int cap,
            int baseExpansions) {
        int expansions = baseExpansions;
        stageExpansions = 0;
        // A* over the portals; START and GOAL are virtual nodes
        size = 0;
        heapSize = 0;
        if (++stamp == 0) {
            Arrays.fill(stamps, 0);
            stamp = 1;
        }
        int startSlot = slot(START, GridAStar.octile(grid.nodeX(from), grid.nodeZ(from), goalX, goalZ));
        g[startSlot] = 0;
        f[startSlot] = h[startSlot];
        parent[startSlot] = -1;
        push(startSlot);
        int abstractExpansions = 0;
        int found = -1;
        int best = startSlot;
        while (heapSize > 0) {
            int s = pop();
            abstractExpansions++;
            if (node[s] == GOAL) {
                found = s;
                break;
            }
            if (h[s] < h[best] || (h[s] == h[best] && (g[s] < g[best] || (g[s] == g[best] && node[s] < node[best])))) {
                best = s;
            }
            if (abstractExpansions >= ABSTRACT_CAP) {
                break;
            }
            if (node[s] == START) {
                for (int i = 0; i < startPage.nodes.length; i++) {
                    if (corridorClusters == null || startCost[i] < Portals.NONE) {
                        relax(grid, s, startPage.nodes[i], startCost[i], goalX, goalZ);
                    }
                }
                continue;
            }
            int at = node[s];
            int p = page(grid, grid.nodeX(at), grid.nodeZ(at));
            int px = p % grid.pagesX();
            int pz = p / grid.pagesX();
            if ((!allowSummaries && !grid.resident(px, pz))
                    || portals.pending(p)
                    || (corridorClusters != null && !inCorridor(corridorClusters, px, pz))) {
                continue; // unclustered grids skip non-resident pages; clustered grids expand through summaries
            }
            Portals.Node here = portals.page(p);
            int i = here.indexOf(at);
            int k = here.nodes.length;
            for (int j = 0; j < k; j++) {
                double c = here.cost[i * k + j];
                if (j != i && c < Portals.NONE) {
                    relax(grid, s, here.nodes[j], c, goalX, goalZ);
                }
            }
            for (int e = here.crossStart[i]; e < here.crossStart[i + 1]; e++) {
                int target = here.crossNode[e];
                int tp = page(grid, grid.nodeX(target), grid.nodeZ(target));
                int tpx = tp % grid.pagesX();
                int tpz = tp / grid.pagesX();
                if ((allowSummaries || grid.resident(tpx, tpz))
                        && !portals.pending(tp)
                        && (corridorClusters == null || inCorridor(corridorClusters, tpx, tpz))) {
                    relax(grid, s, target, here.crossCost[e], goalX, goalZ);
                }
            }
            if (p == goalPage && goalCost[i] < Portals.NONE) {
                relax(grid, s, GOAL, goalCost[i], goalX, goalZ);
            }
        }
        expansions += abstractExpansions;
        PathStatus status = PathStatus.OK;
        if (found < 0) {
            if (corridorClusters != null || abstractExpansions < ABSTRACT_CAP || best == startSlot) {
                stageExpansions = abstractExpansions;
                return null; // corridor cap/dead-end or no chain of portals at all
            }
            found = best; // the cap: a partial path to the expanded portal nearest the goal
            status = PathStatus.PARTIAL;
        }

        // the chain, START first
        int length = 0;
        for (int s = found; s >= 0; s = parent[s]) {
            length++;
        }
        if (fullChain.length < length) {
            fullChain = new int[length];
        }
        for (int s = found, i = length - 1; s >= 0; s = parent[s], i--) {
            fullChain[i] = node[s];
        }
        GridAStar.Result result =
                refineChain(grid, low, portals, from, goalX, goalZ, cap, fullChain, length, status, expansions);
        if (result == null) {
            stageExpansions = abstractExpansions + lastRefineExpansions;
        }
        return result;
    }

    private GridAStar.@Nullable Result refineChain(
            SurfaceGrid grid,
            GridAStar low,
            Portals portals,
            int from,
            int goalX,
            int goalZ,
            int cap,
            int[] chain,
            int chainLength,
            PathStatus status,
            int baseExpansions) {
        lastCoarse = null;
        int firstSummary = firstSummaryIndex(grid, chain, chainLength);
        if (firstSummary == 1) {
            lastRefineExpansions = 0;
            return null; // chain[1] must lie on the resident start page
        }
        int prefixLength = firstSummary < 0 ? chainLength : firstSummary;
        int expansions = baseExpansions;
        int gridExpansions = 0;
        lastRefineExpansions = 0;
        // refinement, step by step, over the resident prefix only
        int[] path = new int[64];
        int n = 0;
        path[n++] = from;
        double cost = 0;
        int at = from;
        for (int c = 1; c < prefixLength; c++) {
            int next = chain[c];
            int pageOfAt = page(grid, grid.nodeX(at), grid.nodeZ(at));
            int pageX = pageOfAt % grid.pagesX();
            int pageZ = pageOfAt / grid.pagesX();
            if (!grid.resident(pageX, pageZ)) {
                lastRefineExpansions = gridExpansions;
                return null;
            }
            GridAStar.Result step;
            if (next == GOAL) {
                step = low.searchInPage(grid, at, goalX, goalZ, pageX, pageZ, cap);
            } else if (page(grid, grid.nodeX(next), grid.nodeZ(next)) != pageOfAt) {
                int nextPage = page(grid, grid.nodeX(next), grid.nodeZ(next));
                if (!grid.resident(nextPage % grid.pagesX(), nextPage / grid.pagesX())) {
                    lastRefineExpansions = gridExpansions;
                    return null;
                }
                path = append(path, n++, next); // across the border: one link
                cost += crossCost(grid, portals, at, next);
                at = next;
                continue;
            } else if (next == at) {
                continue;
            } else {
                step = low.searchInPage(grid, at, next, pageX, pageZ, cap);
            }
            expansions += step.expansions();
            gridExpansions += step.expansions();
            if (step.status() != PathStatus.OK) {
                lastRefineExpansions = gridExpansions;
                return null;
            }
            int[] nodes = step.nodes();
            for (int i = 1; i < nodes.length; i++) {
                path = append(path, n++, nodes[i]);
            }
            cost += step.cost();
            at = nodes[nodes.length - 1];
        }
        if (firstSummary >= 0) {
            lastCoarse = buildCoarseStretch(grid, portals, chain, chainLength, firstSummary);
        }
        lastChainLength = chainLength;
        return new GridAStar.Result(status, Arrays.copyOf(path, n), cost, expansions);
    }

    private static int firstSummaryIndex(SurfaceGrid grid, int[] chain, int chainLength) {
        for (int c = 1; c < chainLength; c++) {
            int n = chain[c];
            if (n < 0) {
                break;
            }
            int p = page(grid, grid.nodeX(n), grid.nodeZ(n));
            if (!grid.resident(p % grid.pagesX(), p / grid.pagesX())) {
                return c;
            }
        }
        return -1;
    }

    private static CoarseStretch buildCoarseStretch(
            SurfaceGrid grid, Portals portals, int[] chain, int chainLength, int firstSummary) {
        int entryIdx = firstSummary - 1;
        int endIdx = firstSummary;
        while (endIdx + 1 < chainLength && chain[endIdx + 1] >= 0) {
            int nextNode = chain[endIdx + 1];
            int nextPage = page(grid, grid.nodeX(nextNode), grid.nodeZ(nextNode));
            if (grid.resident(nextPage % grid.pagesX(), nextPage / grid.pagesX())) {
                endIdx++;
                break;
            }
            endIdx++;
        }
        int count = endIdx - entryIdx + 1;
        List<CoarseStretch.Point> points = new ArrayList<>(count);
        double[] legCosts = new double[count - 1];
        IntArrayList pages = new IntArrayList();
        for (int idx = entryIdx; idx <= endIdx; idx++) {
            int node = chain[idx];
            points.add(new CoarseStretch.Point(
                    node, grid.nodeX(node) + 0.5, grid.nodeZ(node) + 0.5, grid.anyAbsFloor(node)));
            if (idx > entryIdx) {
                legCosts[idx - entryIdx - 1] = abstractLegCost(grid, portals, chain[idx - 1], node);
                int p = page(grid, grid.nodeX(node), grid.nodeZ(node));
                if (!grid.resident(p % grid.pagesX(), p / grid.pagesX()) && !pages.contains(p)) {
                    pages.add(p);
                }
            }
        }
        return new CoarseStretch(points, legCosts, pages.toIntArray());
    }

    private static double abstractLegCost(SurfaceGrid grid, Portals portals, int from, int to) {
        int fp = page(grid, grid.nodeX(from), grid.nodeZ(from));
        int tp = page(grid, grid.nodeX(to), grid.nodeZ(to));
        if (fp != tp) {
            return crossCost(grid, portals, from, to);
        }
        Portals.Node here = portals.page(fp);
        int i = here.indexOf(from);
        int j = here.indexOf(to);
        if (i < 0 || j < 0) {
            throw new IllegalStateException("portal node missing on page " + fp + ": " + from + " -> " + to);
        }
        return here.cost[i * here.nodes.length + j];
    }

    /** The goal column's surfaces in {@code reachable} components, as grid nodes. */
    private static int[] goalSurfaces(SurfaceGrid grid, int x, int z, BitSet reachable) {
        int count = grid.count(x, z);
        int[] goals = new int[count];
        int n = 0;
        for (int layer = 0; layer < count; layer++) {
            int node = grid.node(x, z, layer);
            if (reachable.get(grid.component(node))) {
                goals[n++] = node;
            }
        }
        return Arrays.copyOf(goals, n);
    }

    private static double crossCost(SurfaceGrid grid, Portals portals, int from, int to) {
        Portals.Node here = portals.page(page(grid, grid.nodeX(from), grid.nodeZ(from)));
        int i = here.indexOf(from);
        for (int e = here.crossStart[i]; e < here.crossStart[i + 1]; e++) {
            if (here.crossNode[e] == to) {
                return here.crossCost[e];
            }
        }
        throw new IllegalStateException("no crossing from " + from + " to " + to);
    }

    private static int page(SurfaceGrid grid, int x, int z) {
        return (z >> 4) * grid.pagesX() + (x >> 4);
    }

    private void relax(SurfaceGrid grid, int from, int to, double cost, int goalX, int goalZ) {
        double hn = to == GOAL ? 0 : GridAStar.octile(grid.nodeX(to), grid.nodeZ(to), goalX, goalZ);
        int s = slot(to, hn);
        if (heapAt[s] == -2) {
            return; // closed
        }
        double ng = g[from] + cost;
        if (heapAt[s] == -1) {
            g[s] = ng;
            f[s] = ng + h[s];
            parent[s] = from;
            push(s);
        } else if (ng < g[s]) {
            g[s] = ng;
            f[s] = ng + h[s];
            parent[s] = from;
            up(heapAt[s]);
        }
    }

    /** The slot of abstract node {@code id}, made on first sight with its heuristic. */
    private int slot(int id, double heuristic) {
        int mask = keys.length - 1;
        int i = mix(id) & mask;
        while (stamps[i] == stamp) {
            if (keys[i] == id) {
                return values[i];
            }
            i = (i + 1) & mask;
        }
        if (size == node.length) {
            grow();
            return slot(id, heuristic);
        }
        int s = size++;
        keys[i] = id;
        values[i] = s;
        stamps[i] = stamp;
        node[s] = id;
        g[s] = Double.POSITIVE_INFINITY;
        h[s] = heuristic;
        parent[s] = -1;
        heapAt[s] = -1;
        return s;
    }

    private void grow() {
        int capacity = node.length * 2;
        node = Arrays.copyOf(node, capacity);
        g = Arrays.copyOf(g, capacity);
        f = Arrays.copyOf(f, capacity);
        h = Arrays.copyOf(h, capacity);
        parent = Arrays.copyOf(parent, capacity);
        heapAt = Arrays.copyOf(heapAt, capacity);
        heap = Arrays.copyOf(heap, capacity);
        keys = new int[capacity * 2];
        values = new int[capacity * 2];
        stamps = new int[capacity * 2];
        int mask = keys.length - 1;
        for (int s = 0; s < size; s++) {
            int i = mix(node[s]) & mask;
            while (stamps[i] == stamp) {
                i = (i + 1) & mask;
            }
            keys[i] = node[s];
            values[i] = s;
            stamps[i] = stamp;
        }
    }

    private static int mix(int id) {
        int x = id * 0x9E3779B9;
        return x ^ (x >>> 16);
    }

    private static int[] append(int[] values, int at, int value) {
        int[] grown = at == values.length ? Arrays.copyOf(values, at * 2) : values;
        grown[at] = value;
        return grown;
    }

    private boolean less(int a, int b) {
        if (f[a] != f[b]) {
            return f[a] < f[b];
        }
        if (h[a] != h[b]) {
            return h[a] < h[b];
        }
        return node[a] < node[b];
    }

    private void push(int s) {
        heap[heapSize] = s;
        heapAt[s] = heapSize;
        up(heapSize++);
    }

    private int pop() {
        int top = heap[0];
        heapAt[top] = -2;
        int last = heap[--heapSize];
        if (heapSize > 0) {
            heap[0] = last;
            heapAt[last] = 0;
            down(0);
        }
        return top;
    }

    private void up(int i) {
        int s = heap[i];
        while (i > 0) {
            int p = (i - 1) >>> 1;
            if (!less(s, heap[p])) {
                break;
            }
            heap[i] = heap[p];
            heapAt[heap[i]] = i;
            i = p;
        }
        heap[i] = s;
        heapAt[s] = i;
    }

    private void down(int i) {
        int s = heap[i];
        while (true) {
            int c = 2 * i + 1;
            if (c >= heapSize) {
                break;
            }
            if (c + 1 < heapSize && less(heap[c + 1], heap[c])) {
                c++;
            }
            if (!less(heap[c], s)) {
                break;
            }
            heap[i] = heap[c];
            heapAt[heap[i]] = i;
            i = c;
        }
        heap[i] = s;
        heapAt[s] = i;
    }
}
