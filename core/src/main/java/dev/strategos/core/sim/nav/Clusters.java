package dev.strategos.core.sim.nav;

import dev.strategos.core.shared.HotPath;
import java.util.Arrays;

/**
 * Second-level HPA* graph (PATH-13, M13 T6): groups of {@value #SIDE} × {@value #SIDE} pages ({@code cz * clustersX +
 * cx}; edge clusters may be smaller). On each page-border segment (16 columns) between two adjacent clusters, level-1
 * crossings from {@link Portals} are grouped by {@code (localComponent(near), localComponent(far))} using {@link
 * Components#local(int)} (and {@link SurfaceGrid#anyComponent(int, int, int)} for unclipped pages), and one crossing
 * nearest the segment's middle is kept per group (ties: lower grid node id of the near surface; one-way drops kept the
 * same way). Both ends of each kept crossing are entrances of their clusters, sorted by grid node id. Per cluster: the
 * entrances, all-pairs cheapest costs over the level-1 graph restricted to the cluster's pages ({@link Portals#NONE}
 * where unreachable), and each entrance's kept inter-cluster crossings with their costs. Summary pages take part
 * through their frozen {@link Portals.Node}, {@link Portals.Border}, and {@link Components.Local} without checking
 * residency.
 */
@HotPath
final class Clusters {
    static final int SIDE = 4;

    /** One cluster's entrances, their intra-cluster cost matrix, and their inter-cluster crossings. */
    static final class Cluster {
        final int[] nodes;
        final double[] cost;
        final int[] crossStart;
        final int[] crossNode;
        final double[] crossCost;

        Cluster(int[] nodes, double[] cost, int[] crossStart, int[] crossNode, double[] crossCost) {
            this.nodes = nodes;
            this.cost = cost;
            this.crossStart = crossStart;
            this.crossNode = crossNode;
            this.crossCost = crossCost;
        }

        /** The index of grid node {@code node} among this cluster's entrances, or -1. */
        int indexOf(int node) {
            int i = Arrays.binarySearch(nodes, node);
            return i >= 0 ? i : -1;
        }
    }

    private static final Cluster EMPTY_CLUSTER =
            new Cluster(new int[0], new double[0], new int[1], new int[0], new double[0]);

    private final int clustersX;
    private final int clustersZ;
    private final Cluster[] clusters;

    private Clusters(int clustersX, int clustersZ, Cluster[] clusters) {
        this.clustersX = clustersX;
        this.clustersZ = clustersZ;
        this.clusters = clusters;
    }

    /** Builds every cluster of {@code grid} from {@code portals} afresh. */
    static Clusters of(SurfaceGrid grid, Portals portals) {
        int cxCount = (grid.pagesX() + SIDE - 1) / SIDE;
        int czCount = (grid.pagesZ() + SIDE - 1) / SIDE;
        Cluster[] built = new Cluster[cxCount * czCount];
        Builder builder = new Builder();
        for (int cz = 0; cz < czCount; cz++) {
            for (int cx = 0; cx < cxCount; cx++) {
                built[cz * cxCount + cx] = builder.build(grid, portals, cx, cz, cxCount, czCount);
            }
        }
        return new Clusters(cxCount, czCount, built);
    }

    /**
     * Updates clusters containing a page whose {@link Portals.Node} instance changed (and any adjacent cluster whose
     * kept border crossings with a rebuilt cluster changed), sharing every other cluster unchanged.
     */
    Clusters update(SurfaceGrid grid, Portals oldPortals, Portals newPortals) {
        Cluster[] next = clusters.clone();
        boolean[] dirty = new boolean[clusters.length];
        int[] queue = new int[clusters.length];
        int qHead = 0;
        int qTail = 0;
        int pagesX = grid.pagesX();
        int pagesZ = grid.pagesZ();
        for (int cz = 0; cz < clustersZ; cz++) {
            int pz0 = cz * SIDE;
            int pz1 = Math.min(pz0 + SIDE, pagesZ);
            for (int cx = 0; cx < clustersX; cx++) {
                int px0 = cx * SIDE;
                int px1 = Math.min(px0 + SIDE, pagesX);
                if (clusterDirty(oldPortals, newPortals, pagesX, px0, px1, pz0, pz1)) {
                    int idx = cz * clustersX + cx;
                    dirty[idx] = true;
                    queue[qTail++] = idx;
                }
            }
        }
        if (qTail == 0) {
            return new Clusters(clustersX, clustersZ, next);
        }
        Builder builder = new Builder();
        while (qHead < qTail) {
            int idx = queue[qHead++];
            int cx = idx % clustersX;
            int cz = idx / clustersX;
            next[idx] = builder.build(grid, newPortals, cx, cz, clustersX, clustersZ);
            for (int dir = 0; dir < 4; dir++) {
                int ncx = cx + (dir == 0 ? -1 : dir == 1 ? 1 : 0);
                int ncz = cz + (dir == 2 ? -1 : dir == 3 ? 1 : 0);
                if (ncx < 0 || ncz < 0 || ncx >= clustersX || ncz >= clustersZ) {
                    continue;
                }
                int nc = ncz * clustersX + ncx;
                if (!dirty[nc] && builder.neighbourMismatch(grid, idx, dir, clustersX, next[nc])) {
                    dirty[nc] = true;
                    queue[qTail++] = nc;
                }
            }
        }
        return new Clusters(clustersX, clustersZ, next);
    }

    private static boolean clusterDirty(
            Portals oldPortals, Portals newPortals, int pagesX, int px0, int px1, int pz0, int pz1) {
        for (int pz = pz0; pz < pz1; pz++) {
            for (int px = px0; px < px1; px++) {
                int p = pz * pagesX + px;
                if (newPortals.page(p) != oldPortals.page(p)) {
                    return true;
                }
            }
        }
        return false;
    }

    int clustersX() {
        return clustersX;
    }

    int clustersZ() {
        return clustersZ;
    }

    int count() {
        return clusters.length;
    }

    Cluster cluster(int index) {
        return clusters[index];
    }

    int clusterOfPage(int px, int pz) {
        return (pz >> 2) * clustersX + (px >> 2);
    }

    int clusterOf(SurfaceGrid grid, int node) {
        return clusterOf(grid, node, clustersX);
    }

    static int clusterOf(SurfaceGrid grid, int node, int clustersX) {
        int px = grid.nodeX(node) >> 4;
        int pz = grid.nodeZ(node) >> 4;
        return (pz >> 2) * clustersX + (px >> 2);
    }

    /** Memory of all cluster arrays, in bytes. */
    long bytes() {
        long total = 0;
        for (Cluster c : clusters) {
            total += 4L * (c.nodes.length + c.crossStart.length + c.crossNode.length)
                    + 8L * (c.cost.length + c.crossCost.length);
        }
        return total;
    }

    /** Reusable scratch for building one cluster's entrances, crossings and restricted level-1 Dijkstra. */
    private static final class Builder {
        private static final int MAX_CLUSTER_PAGES = SIDE * SIDE;

        private final Portals.Node[] pageNodes = new Portals.Node[MAX_CLUSTER_PAGES];
        private final int[] pageOffset = new int[MAX_CLUSTER_PAGES];

        private int[] vertexPage = new int[256];
        private int[] vertexLocal = new int[256];
        private boolean[] isEntrance = new boolean[256];

        private long[] sortKeys = new long[64];
        private int[] entranceNodes = new int[64];
        private int[] entranceDense = new int[64];
        private int[] denseToEntrance = new int[256];
        private int[] outCount = new int[64];
        private int[] crossCursor = new int[64];

        private long[] groupKey = new long[16];
        private int[] groupBestBoth = new int[16];
        private int[] groupBestAb = new int[16];
        private int[] groupBestBa = new int[16];

        private int[] keptOutFrom = new int[64];
        private int[] keptOutTo = new int[64];
        private double[] keptOutCost = new double[64];
        private int keptOutCount;

        private byte[] keptBorderDir = new byte[64];
        private int[] keptBorderHere = new int[64];
        private int[] keptBorderThere = new int[64];
        private boolean[] keptBorderIn = new boolean[64];
        private int keptBorderCount;

        private int[] intraStart = new int[257];
        private int[] intraTarget = new int[256];
        private double[] intraCost = new double[256];

        private double[] dist = new double[256];
        private int[] heap = new int[256];
        private int[] heapAt = new int[256];
        private int heapSize;

        Cluster build(SurfaceGrid grid, Portals portals, int cx, int cz, int clustersX, int clustersZ) {
            int pagesX = grid.pagesX();
            int pagesZ = grid.pagesZ();
            int px0 = cx * SIDE;
            int px1 = Math.min(px0 + SIDE, pagesX);
            int pz0 = cz * SIDE;
            int pz1 = Math.min(pz0 + SIDE, pagesZ);

            int total = 0;
            for (int pz = pz0; pz < pz1; pz++) {
                for (int px = px0; px < px1; px++) {
                    int lp = (pz - pz0) * SIDE + (px - px0);
                    Portals.Node pn = portals.page(pz * pagesX + px);
                    pageNodes[lp] = pn;
                    pageOffset[lp] = total;
                    int nextTotal = total + pn.nodes.length;
                    ensureVertexCapacity(nextTotal);
                    for (int i = 0; i < pn.nodes.length; i++) {
                        int u = total + i;
                        vertexPage[u] = lp;
                        vertexLocal[u] = i;
                        isEntrance[u] = false;
                    }
                    total = nextTotal;
                }
            }
            if (total == 0) {
                return EMPTY_CLUSTER;
            }

            keptOutCount = 0;
            keptBorderCount = 0;
            if (cx > 0) {
                for (int pz = pz0; pz < pz1; pz++) {
                    Portals.Border west = portals.east(pz * pagesX + (px0 - 1));
                    int limit = Math.min(VoxelSlice.SIDE, grid.sizeZ() - pz * VoxelSlice.SIDE);
                    int lp = (pz - pz0) * SIDE;
                    selectSegmentEntrances(grid, west, true, limit, lp, false, 0);
                }
            }
            if (cx + 1 < clustersX) {
                int px = px1 - 1;
                for (int pz = pz0; pz < pz1; pz++) {
                    Portals.Border east = portals.east(pz * pagesX + px);
                    int limit = Math.min(VoxelSlice.SIDE, grid.sizeZ() - pz * VoxelSlice.SIDE);
                    int lp = (pz - pz0) * SIDE + (px - px0);
                    selectSegmentEntrances(grid, east, true, limit, lp, true, 1);
                }
            }
            if (cz > 0) {
                for (int px = px0; px < px1; px++) {
                    Portals.Border north = portals.south((pz0 - 1) * pagesX + px);
                    int limit = Math.min(VoxelSlice.SIDE, grid.sizeX() - px * VoxelSlice.SIDE);
                    int lp = px - px0;
                    selectSegmentEntrances(grid, north, false, limit, lp, false, 2);
                }
            }
            if (cz + 1 < clustersZ) {
                int pz = pz1 - 1;
                for (int px = px0; px < px1; px++) {
                    Portals.Border south = portals.south(pz * pagesX + px);
                    int limit = Math.min(VoxelSlice.SIDE, grid.sizeX() - px * VoxelSlice.SIDE);
                    int lp = (pz - pz0) * SIDE + (px - px0);
                    selectSegmentEntrances(grid, south, false, limit, lp, true, 3);
                }
            }

            int k = 0;
            for (int u = 0; u < total; u++) {
                if (isEntrance[u]) {
                    if (k == sortKeys.length) {
                        sortKeys = Arrays.copyOf(sortKeys, k * 2);
                    }
                    Portals.Node pn = pageNodes[vertexPage[u]];
                    int nodeId = pn.nodes[vertexLocal[u]];
                    sortKeys[k++] = ((long) nodeId << 32) | (u & 0xFFFFFFFFL);
                }
            }
            if (k == 0) {
                return EMPTY_CLUSTER;
            }
            Arrays.sort(sortKeys, 0, k);
            if (entranceNodes.length < k) {
                entranceNodes = new int[k];
                entranceDense = new int[k];
                outCount = new int[k];
                crossCursor = new int[k];
            }
            for (int i = 0; i < k; i++) {
                entranceNodes[i] = (int) (sortKeys[i] >>> 32);
                int u = (int) sortKeys[i];
                entranceDense[i] = u;
                denseToEntrance[u] = i;
                outCount[i] = 0;
            }
            int[] nodes = Arrays.copyOf(entranceNodes, k);

            // Build inter-cluster crossings CSR for the k entrances from kept border crossings only.
            for (int e = 0; e < keptOutCount; e++) {
                outCount[denseToEntrance[keptOutFrom[e]]]++;
            }
            int[] crossStart = new int[k + 1];
            for (int i = 0; i < k; i++) {
                crossStart[i + 1] = crossStart[i] + outCount[i];
                crossCursor[i] = crossStart[i];
            }
            int crossCount = crossStart[k];
            int[] crossNode = new int[crossCount];
            double[] crossCost = new double[crossCount];
            for (int e = 0; e < keptOutCount; e++) {
                int entIdx = denseToEntrance[keptOutFrom[e]];
                int pos = crossCursor[entIdx]++;
                crossNode[pos] = keptOutTo[e];
                crossCost[pos] = keptOutCost[e];
            }

            // Pre-resolve intra-cluster page-to-page crossings for fast Dijkstra runs.
            buildIntraClusterCrossings(grid, px0, px1, pz0, pz1, total);

            // Run Dijkstra from each entrance over the level-1 graph restricted to this cluster.
            double[] cost = new double[k * k];
            for (int i = 0; i < k; i++) {
                runDijkstra(total, k, entranceDense[i]);
                for (int j = 0; j < k; j++) {
                    cost[i * k + j] = dist[entranceDense[j]];
                }
            }
            return new Cluster(nodes, cost, crossStart, crossNode, crossCost);
        }

        private void selectSegmentEntrances(
                SurfaceGrid grid, Portals.Border border, boolean east, int limit, int lp, boolean nearSide, int dir) {
            if (border.a.length == 0) {
                return;
            }
            int groups = 0;
            for (int i = 0; i < border.a.length; i++) {
                int ca = grid.localComponent(border.a[i]);
                int cb = grid.localComponent(border.b[i]);
                long key = ((long) ca << 32) | (cb & 0xFFFFFFFFL);
                int g = -1;
                for (int j = 0; j < groups; j++) {
                    if (groupKey[j] == key) {
                        g = j;
                        break;
                    }
                }
                if (g < 0) {
                    if (groups == groupKey.length) {
                        int next = groups * 2;
                        groupKey = Arrays.copyOf(groupKey, next);
                        groupBestBoth = Arrays.copyOf(groupBestBoth, next);
                        groupBestAb = Arrays.copyOf(groupBestAb, next);
                        groupBestBa = Arrays.copyOf(groupBestBa, next);
                    }
                    g = groups++;
                    groupKey[g] = key;
                    groupBestBoth[g] = -1;
                    groupBestAb[g] = -1;
                    groupBestBa[g] = -1;
                }
                boolean hasAb = border.ab[i] < Portals.NONE;
                boolean hasBa = border.ba[i] < Portals.NONE;
                if (hasAb && hasBa) {
                    if (groupBestBoth[g] < 0 || betterSegmentCrossing(grid, border, east, limit, i, groupBestBoth[g])) {
                        groupBestBoth[g] = i;
                    }
                }
                if (hasAb) {
                    if (groupBestAb[g] < 0 || betterSegmentCrossing(grid, border, east, limit, i, groupBestAb[g])) {
                        groupBestAb[g] = i;
                    }
                }
                if (hasBa) {
                    if (groupBestBa[g] < 0 || betterSegmentCrossing(grid, border, east, limit, i, groupBestBa[g])) {
                        groupBestBa[g] = i;
                    }
                }
            }
            for (int g = 0; g < groups; g++) {
                if (groupBestBoth[g] >= 0) {
                    recordKeptCrossing(border, lp, nearSide, dir, groupBestBoth[g]);
                } else {
                    int ab = groupBestAb[g];
                    int ba = groupBestBa[g];
                    if (ab >= 0) {
                        recordKeptCrossing(border, lp, nearSide, dir, ab);
                    }
                    if (ba >= 0 && ba != ab) {
                        recordKeptCrossing(border, lp, nearSide, dir, ba);
                    }
                }
            }
        }

        private static boolean betterSegmentCrossing(
                SurfaceGrid grid, Portals.Border border, boolean east, int limit, int aIdx, int bIdx) {
            int aPos = (east ? grid.nodeZ(border.a[aIdx]) : grid.nodeX(border.a[aIdx])) & 15;
            int bPos = (east ? grid.nodeZ(border.a[bIdx]) : grid.nodeX(border.a[bIdx])) & 15;
            int aDist = Math.abs(2 * aPos - (limit - 1));
            int bDist = Math.abs(2 * bPos - (limit - 1));
            if (aDist != bDist) {
                return aDist < bDist;
            }
            return border.a[aIdx] < border.a[bIdx];
        }

        private void recordKeptCrossing(Portals.Border border, int lp, boolean nearSide, int dir, int idx) {
            int entNode = nearSide ? border.a[idx] : border.b[idx];
            int entIdx = pageNodes[lp].indexOf(entNode);
            if (entIdx < 0) {
                return;
            }
            int denseU = pageOffset[lp] + entIdx;
            isEntrance[denseU] = true;
            int nbNode = nearSide ? border.b[idx] : border.a[idx];
            double outCost = nearSide ? border.ab[idx] : border.ba[idx];
            double inCost = nearSide ? border.ba[idx] : border.ab[idx];
            if (keptBorderCount == keptBorderDir.length) {
                int next = keptBorderCount * 2;
                keptBorderDir = Arrays.copyOf(keptBorderDir, next);
                keptBorderHere = Arrays.copyOf(keptBorderHere, next);
                keptBorderThere = Arrays.copyOf(keptBorderThere, next);
                keptBorderIn = Arrays.copyOf(keptBorderIn, next);
            }
            keptBorderDir[keptBorderCount] = (byte) dir;
            keptBorderHere[keptBorderCount] = entNode;
            keptBorderThere[keptBorderCount] = nbNode;
            keptBorderIn[keptBorderCount] = inCost < Portals.NONE;
            keptBorderCount++;
            if (outCost < Portals.NONE) {
                if (keptOutCount == keptOutFrom.length) {
                    int next = keptOutCount * 2;
                    keptOutFrom = Arrays.copyOf(keptOutFrom, next);
                    keptOutTo = Arrays.copyOf(keptOutTo, next);
                    keptOutCost = Arrays.copyOf(keptOutCost, next);
                }
                keptOutFrom[keptOutCount] = denseU;
                keptOutTo[keptOutCount] = nbNode;
                keptOutCost[keptOutCount] = outCost;
                keptOutCount++;
            }
        }

        boolean neighbourMismatch(SurfaceGrid grid, int idx, int dir, int clustersX, Cluster neighbour) {
            int expectedInbound = 0;
            for (int e = 0; e < keptBorderCount; e++) {
                if (keptBorderDir[e] != dir) {
                    continue;
                }
                int ent = neighbour.indexOf(keptBorderThere[e]);
                if (ent < 0) {
                    return true;
                }
                if (keptBorderIn[e]) {
                    expectedInbound++;
                    int target = keptBorderHere[e];
                    boolean found = false;
                    for (int c = neighbour.crossStart[ent]; c < neighbour.crossStart[ent + 1]; c++) {
                        if (neighbour.crossNode[c] == target) {
                            found = true;
                            break;
                        }
                    }
                    if (!found) {
                        return true;
                    }
                }
            }
            int actualInbound = 0;
            for (int c = 0; c < neighbour.crossNode.length; c++) {
                if (clusterOf(grid, neighbour.crossNode[c], clustersX) == idx) {
                    actualInbound++;
                }
            }
            return actualInbound != expectedInbound;
        }

        private void buildIntraClusterCrossings(SurfaceGrid grid, int px0, int px1, int pz0, int pz1, int total) {
            if (intraStart.length < total + 1) {
                intraStart = new int[total + 1];
            }
            int intraCount = 0;
            intraStart[0] = 0;
            for (int u = 0; u < total; u++) {
                Portals.Node pn = pageNodes[vertexPage[u]];
                int li = vertexLocal[u];
                for (int e = pn.crossStart[li]; e < pn.crossStart[li + 1]; e++) {
                    int v = pn.crossNode[e];
                    int vpx = grid.nodeX(v) >> 4;
                    int vpz = grid.nodeZ(v) >> 4;
                    if (vpx >= px0 && vpx < px1 && vpz >= pz0 && vpz < pz1) {
                        int vlp = (vpz - pz0) * SIDE + (vpx - px0);
                        int vIdx = pageNodes[vlp].indexOf(v);
                        if (vIdx >= 0) {
                            if (intraCount == intraTarget.length) {
                                intraTarget = Arrays.copyOf(intraTarget, intraCount * 2);
                                intraCost = Arrays.copyOf(intraCost, intraCount * 2);
                            }
                            intraTarget[intraCount] = pageOffset[vlp] + vIdx;
                            intraCost[intraCount] = pn.crossCost[e];
                            intraCount++;
                        }
                    }
                }
                intraStart[u + 1] = intraCount;
            }
        }

        private void runDijkstra(int total, int entranceCount, int source) {
            Arrays.fill(dist, 0, total, Portals.NONE);
            Arrays.fill(heapAt, 0, total, -1);
            heapSize = 0;
            int remainingEntrances = entranceCount;
            relax(source, 0.0);
            while (heapSize > 0) {
                int u = pop();
                if (isEntrance[u] && --remainingEntrances == 0) {
                    break;
                }
                double du = dist[u];
                int lp = vertexPage[u];
                int li = vertexLocal[u];
                Portals.Node pn = pageNodes[lp];
                int pk = pn.nodes.length;
                int off = pageOffset[lp];
                for (int j = 0; j < pk; j++) {
                    double w = pn.cost[li * pk + j];
                    if (j != li && w < Portals.NONE) {
                        relax(off + j, du + w);
                    }
                }
                for (int e = intraStart[u]; e < intraStart[u + 1]; e++) {
                    relax(intraTarget[e], du + intraCost[e]);
                }
            }
        }

        private void relax(int u, double d) {
            if (d >= dist[u]) {
                return;
            }
            dist[u] = d;
            if (heapAt[u] < 0) {
                heap[heapSize] = u;
                heapAt[u] = heapSize;
                up(heapSize++);
            } else {
                up(heapAt[u]);
            }
        }

        private boolean less(int a, int b) {
            return dist[a] < dist[b] || (dist[a] == dist[b] && a < b);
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

        private void ensureVertexCapacity(int needed) {
            if (needed <= vertexPage.length) {
                return;
            }
            int next = Math.max(needed, vertexPage.length * 2);
            vertexPage = Arrays.copyOf(vertexPage, next);
            vertexLocal = Arrays.copyOf(vertexLocal, next);
            isEntrance = Arrays.copyOf(isEntrance, next);
            denseToEntrance = Arrays.copyOf(denseToEntrance, next);
            dist = Arrays.copyOf(dist, next);
            heap = Arrays.copyOf(heap, next);
            heapAt = Arrays.copyOf(heapAt, next);
        }
    }
}
