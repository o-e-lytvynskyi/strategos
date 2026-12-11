package dev.strategos.core.sim.nav;

import dev.strategos.core.shared.HotPath;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;

/**
 * Level-2 corridor and cluster-chain search for {@link HierarchicalSearch}: queries {@link ClusterSearch} for an
 * entrance chain across clusters, tries level-1 A* restricted to the one-ring cluster corridor around that chain, and
 * falls back to cluster-by-cluster level-1 refinement of the chain before {@link HierarchicalSearch} tries
 * unrestricted level-1 A*. One instance per thread (owned by {@link HierarchicalSearch}), scratch reused.
 */
@HotPath
final class CorridorSearch {
    private final HierarchicalSearch hierarchical;
    private final ClusterSearch clusterSearch = new ClusterSearch();
    private int[] legScratch = new int[64];
    private int[] corridorStamp = new int[64];
    private int corridorEpoch;
    private int legExpansions;
    private int lastExpansions;

    CorridorSearch(HierarchicalSearch hierarchical) {
        this.hierarchical = hierarchical;
    }

    int lastExpansions() {
        return lastExpansions;
    }

    boolean inCorridor(Clusters clusters, int px, int pz) {
        return corridorStamp[clusters.clusterOfPage(px, pz)] == corridorEpoch;
    }

    GridAStar.@Nullable Result search(
            SurfaceGrid grid,
            GridAStar low,
            Portals portals,
            Clusters clusters,
            boolean allowSummaries,
            Portals.Node startPage,
            int from,
            int fromPage,
            int goalX,
            int goalZ,
            int goalPage,
            int cap,
            int baseExpansions,
            double[] startCost,
            double[] goalCost) {
        lastExpansions = 0;
        int startCluster = clusters.clusterOfPage(fromPage % grid.pagesX(), fromPage / grid.pagesX());
        int goalCluster = clusters.clusterOfPage(goalPage % grid.pagesX(), goalPage / grid.pagesX());
        // a cluster waiting for its rebuild is absent at level 2: an end in one searches level 1 alone
        if (startCluster == goalCluster || clusters.dirty(startCluster) || clusters.dirty(goalCluster)) {
            return null;
        }
        boolean chainFound = clusterSearch.findChain(
                grid, clusters, from, fromPage, goalPage, goalX, goalZ, startCluster, goalCluster, startCost, goalCost);
        int expansions = clusterSearch.lastExpansions();
        if (chainFound) {
            buildCorridor(grid, clusters, startCluster, goalCluster);
            GridAStar.Result corridorResult = hierarchical.searchLevel1(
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
                    baseExpansions + expansions);
            if (corridorResult != null) {
                hierarchical.setLastRoute(HierarchicalSearch.Route.CORRIDOR);
                return corridorResult;
            }
            expansions += hierarchical.stageExpansions();

            GridAStar.Result legsResult = refineClusterChain(
                    grid,
                    low,
                    portals,
                    clusters,
                    startPage,
                    from,
                    goalX,
                    goalZ,
                    goalPage,
                    cap,
                    baseExpansions + expansions,
                    startCost,
                    goalCost);
            if (legsResult != null) {
                hierarchical.setLastRoute(HierarchicalSearch.Route.LEGS);
                return legsResult;
            }
            expansions += legExpansions;
        }
        lastExpansions = expansions;
        return null;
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
            int baseExpansions,
            double[] startCost,
            double[] goalCost) {
        legExpansions = 0;
        int[] l2Chain = clusterSearch.chain();
        int l2Len = clusterSearch.chainLength();
        int fullLen = 0;
        hierarchical.setChainAt(fullLen++, HierarchicalSearch.START);

        int firstEnt = l2Chain[1];
        int startCluster = clusters.clusterOf(grid, firstEnt);
        int firstLen = searchClusterLeg(
                grid,
                portals,
                clusters,
                startCluster,
                HierarchicalSearch.START,
                firstEnt,
                startPage,
                from,
                goalPage,
                grid.nodeX(firstEnt),
                grid.nodeZ(firstEnt),
                startCost,
                goalCost);
        if (firstLen < 0) {
            return null;
        }
        fullLen = hierarchical.appendChainTail(fullLen, legScratch, firstLen);

        for (int i = 1; i <= l2Len - 3; i++) {
            int u = l2Chain[i];
            int v = l2Chain[i + 1];
            int cu = clusters.clusterOf(grid, u);
            int cv = clusters.clusterOf(grid, v);
            if (cu != cv) {
                hierarchical.setChainAt(fullLen++, v);
            } else if (u != v) {
                int len = searchClusterLeg(
                        grid,
                        portals,
                        clusters,
                        cu,
                        u,
                        v,
                        startPage,
                        from,
                        goalPage,
                        grid.nodeX(v),
                        grid.nodeZ(v),
                        startCost,
                        goalCost);
                if (len < 0) {
                    return null;
                }
                fullLen = hierarchical.appendChainTail(fullLen, legScratch, len);
            }
        }

        int lastEnt = l2Chain[l2Len - 2];
        int goalCluster = clusters.clusterOf(grid, lastEnt);
        int goalLen = searchClusterLeg(
                grid,
                portals,
                clusters,
                goalCluster,
                lastEnt,
                HierarchicalSearch.GOAL,
                startPage,
                from,
                goalPage,
                goalX,
                goalZ,
                startCost,
                goalCost);
        if (goalLen < 0) {
            return null;
        }
        fullLen = hierarchical.appendChainTail(fullLen, legScratch, goalLen);

        GridAStar.Result result = hierarchical.refineChain(
                grid,
                low,
                portals,
                from,
                goalX,
                goalZ,
                cap,
                hierarchical.fullChain(),
                fullLen,
                PathStatus.OK,
                baseExpansions + legExpansions);
        if (result == null) {
            legExpansions += hierarchical.lastRefineExpansions();
        }
        return result;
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
            int hz,
            double[] startCost,
            double[] goalCost) {
        int cx = targetCluster % clusters.clustersX();
        int cz = targetCluster / clusters.clustersX();
        int px0 = cx * Clusters.SIDE;
        int px1 = Math.min(px0 + Clusters.SIDE, grid.pagesX());
        int pz0 = cz * Clusters.SIDE;
        int pz1 = Math.min(pz0 + Clusters.SIDE, grid.pagesZ());

        int startX = legFrom == HierarchicalSearch.START ? grid.nodeX(from) : grid.nodeX(legFrom);
        int startZ = legFrom == HierarchicalSearch.START ? grid.nodeZ(from) : grid.nodeZ(legFrom);
        hierarchical.startAStar(legFrom, GridAStar.octile(startX, startZ, hx, hz));

        int abstractExpansions = 0;
        int found = -1;
        while (hierarchical.hasOpen()) {
            int s = hierarchical.pop();
            abstractExpansions++;
            int at = hierarchical.nodeAt(s);
            if (at == legTo) {
                found = s;
                break;
            }
            if (abstractExpansions >= HierarchicalSearch.ABSTRACT_CAP) {
                break;
            }
            if (at == HierarchicalSearch.START) {
                for (int i = 0; i < startPage.nodes.length; i++) {
                    if (startCost[i] < Portals.NONE) {
                        hierarchical.relax(grid, s, startPage.nodes[i], startCost[i], hx, hz);
                    }
                }
                continue;
            }
            int p = HierarchicalSearch.page(grid, grid.nodeX(at), grid.nodeZ(at));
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
                    hierarchical.relax(grid, s, here.nodes[j], c, hx, hz);
                }
            }
            for (int e = here.crossStart[i]; e < here.crossStart[i + 1]; e++) {
                int target = here.crossNode[e];
                int tp = HierarchicalSearch.page(grid, grid.nodeX(target), grid.nodeZ(target));
                int tpx = tp % grid.pagesX();
                int tpz = tp / grid.pagesX();
                if (tpx >= px0 && tpx < px1 && tpz >= pz0 && tpz < pz1) {
                    hierarchical.relax(grid, s, target, here.crossCost[e], hx, hz);
                }
            }
            if (legTo == HierarchicalSearch.GOAL && p == goalPage && goalCost[i] < Portals.NONE) {
                hierarchical.relax(grid, s, HierarchicalSearch.GOAL, goalCost[i], hx, hz);
            }
        }
        legExpansions += abstractExpansions;
        if (found < 0) {
            return -1;
        }
        int length = hierarchical.pathLength(found);
        if (legScratch.length < length) {
            legScratch = new int[length];
        }
        hierarchical.fillPath(found, legScratch, length);
        return length;
    }
}
