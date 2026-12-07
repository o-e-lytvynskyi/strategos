package dev.strategos.core.sim.nav;

import dev.strategos.core.shared.HotPath;
import java.util.Arrays;

/**
 * Second-level HPA* search over {@link Clusters} (PATH-13, M13 T6): finds an abstract chain {@code START, entrances...,
 * GOAL} by running a forward level-1 Dijkstra inside the start cluster, a backward level-1 Dijkstra inside the goal
 * cluster, and A* over the cluster entrances (octile heuristic; ties f, h, then node id; capped at {@link
 * HierarchicalSearch#ABSTRACT_CAP}). One instance per thread, scratch reused.
 */
@HotPath
final class ClusterSearch {
    private static final int START = -1;
    private static final int GOAL = -2;

    private final ClusterDijkstra clusterDijkstra = new ClusterDijkstra();
    private double[] startEntranceCost = new double[64];
    private double[] goalEntranceCost = new double[64];

    private int[] chain = new int[128];
    private int chainLength;
    private int lastExpansions;

    // A* open/closed scratch (same layout as HierarchicalSearch)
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
     * Searches level 2 for a chain {@code START, entrances..., GOAL} from {@code startCluster} to {@code goalCluster},
     * returning true when a chain reaches {@code GOAL} within {@link HierarchicalSearch#ABSTRACT_CAP} expansions.
     */
    boolean findChain(
            SurfaceGrid grid,
            Clusters clusters,
            int from,
            int fromPage,
            int goalPage,
            int goalX,
            int goalZ,
            int startCluster,
            int goalCluster,
            double[] startCost,
            double[] goalCost) {
        lastExpansions = 0;
        chainLength = 0;
        Clusters.Cluster startC = clusters.cluster(startCluster);
        Clusters.Cluster goalC = clusters.cluster(goalCluster);
        if (startC.nodes.length == 0 || goalC.nodes.length == 0) {
            return false;
        }
        if (startEntranceCost.length < startC.nodes.length) {
            startEntranceCost = new double[startC.nodes.length];
        }
        if (goalEntranceCost.length < goalC.nodes.length) {
            goalEntranceCost = new double[goalC.nodes.length];
        }

        Portals portals = grid.portals();
        boolean anyStart = clusterDijkstra.runForward(
                grid, portals, clusters, startCluster, fromPage, startCost, startC.nodes, startEntranceCost);
        lastExpansions += clusterDijkstra.popped();
        if (!anyStart) {
            return false;
        }

        boolean anyGoal = clusterDijkstra.runBackward(
                grid, portals, clusters, goalCluster, goalPage, goalCost, goalC.nodes, goalEntranceCost);
        lastExpansions += clusterDijkstra.popped();
        if (!anyGoal) {
            return false;
        }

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
        while (heapSize > 0) {
            int s = pop();
            abstractExpansions++;
            if (node[s] == GOAL) {
                found = s;
                break;
            }
            if (abstractExpansions >= HierarchicalSearch.ABSTRACT_CAP) {
                break;
            }
            if (node[s] == START) {
                for (int i = 0; i < startC.nodes.length; i++) {
                    if (startEntranceCost[i] < Portals.NONE) {
                        relax(grid, s, startC.nodes[i], startEntranceCost[i], goalX, goalZ);
                    }
                }
                continue;
            }
            int at = node[s];
            int c = clusters.clusterOf(grid, at);
            Clusters.Cluster here = clusters.cluster(c);
            int i = here.indexOf(at);
            int k = here.nodes.length;
            for (int j = 0; j < k; j++) {
                double edge = here.cost[i * k + j];
                if (j != i && edge < Portals.NONE) {
                    relax(grid, s, here.nodes[j], edge, goalX, goalZ);
                }
            }
            for (int e = here.crossStart[i]; e < here.crossStart[i + 1]; e++) {
                relax(grid, s, here.crossNode[e], here.crossCost[e], goalX, goalZ);
            }
            if (c == goalCluster && goalEntranceCost[i] < Portals.NONE) {
                relax(grid, s, GOAL, goalEntranceCost[i], goalX, goalZ);
            }
        }
        lastExpansions += abstractExpansions;
        if (found < 0) {
            return false;
        }

        int length = 0;
        for (int s = found; s >= 0; s = parent[s]) {
            length++;
        }
        if (chain.length < length) {
            chain = new int[length];
        }
        for (int s = found, i = length - 1; s >= 0; s = parent[s], i--) {
            chain[i] = node[s];
        }
        chainLength = length;
        return true;
    }

    int lastExpansions() {
        return lastExpansions;
    }

    int[] chain() {
        return chain;
    }

    int chainLength() {
        return chainLength;
    }

    private void relax(SurfaceGrid grid, int from, int to, double cost, int goalX, int goalZ) {
        double hn = to == GOAL ? 0 : GridAStar.octile(grid.nodeX(to), grid.nodeZ(to), goalX, goalZ);
        int s = slot(to, hn);
        if (heapAt[s] == -2) {
            return;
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

    /** Forward/backward Dijkstra over the level-1 portal graph inside a single cluster. */
    private static final class ClusterDijkstra {
        private static final int MAX_CLUSTER_PAGES = Clusters.SIDE * Clusters.SIDE;

        private final Portals.Node[] pageNodes = new Portals.Node[MAX_CLUSTER_PAGES];
        private final int[] pageOffset = new int[MAX_CLUSTER_PAGES];
        private final boolean[] pageResident = new boolean[MAX_CLUSTER_PAGES];

        private int[] vertexPage = new int[256];
        private int[] vertexLocal = new int[256];
        private boolean[] isTarget = new boolean[256];
        private int[] head = new int[256];
        private int[] edgeTo = new int[256];
        private double[] edgeCost = new double[256];
        private int[] edgeNext = new int[256];

        private double[] dist = new double[256];
        private int[] heap = new int[256];
        private int[] heapAt = new int[256];
        private int heapSize;
        private int popped;

        int popped() {
            return popped;
        }

        boolean runForward(
                SurfaceGrid grid,
                Portals portals,
                Clusters clusters,
                int clusterIdx,
                int seedPage,
                double[] seedCost,
                int[] entrances,
                double[] outCosts) {
            int cx = clusterIdx % clusters.clustersX();
            int cz = clusterIdx / clusters.clustersX();
            int px0 = cx * Clusters.SIDE;
            int px1 = Math.min(px0 + Clusters.SIDE, grid.pagesX());
            int pz0 = cz * Clusters.SIDE;
            int pz1 = Math.min(pz0 + Clusters.SIDE, grid.pagesZ());

            int total = loadPages(grid, portals, px0, px1, pz0, pz1);
            int seedPx = seedPage % grid.pagesX();
            int seedPz = seedPage / grid.pagesX();
            int seedLp = (seedPz - pz0) * Clusters.SIDE + (seedPx - px0);

            Arrays.fill(dist, 0, total, Portals.NONE);
            Arrays.fill(heapAt, 0, total, -1);
            heapSize = 0;
            popped = 0;
            for (int i = 0; i < pageNodes[seedLp].nodes.length; i++) {
                if (seedCost[i] < Portals.NONE) {
                    relax(pageOffset[seedLp] + i, seedCost[i]);
                }
            }

            int remaining = markEntrances(grid, entrances, px0, pz0);
            while (heapSize > 0) {
                int u = pop();
                popped++;
                if (isTarget[u] && --remaining == 0) {
                    break;
                }
                int lp = vertexPage[u];
                if (!pageResident[lp]) {
                    continue;
                }
                double du = dist[u];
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
                for (int e = pn.crossStart[li]; e < pn.crossStart[li + 1]; e++) {
                    int v = pn.crossNode[e];
                    int vpx = grid.nodeX(v) >> 4;
                    int vpz = grid.nodeZ(v) >> 4;
                    if (vpx >= px0 && vpx < px1 && vpz >= pz0 && vpz < pz1) {
                        int vlp = (vpz - pz0) * Clusters.SIDE + (vpx - px0);
                        if (pageResident[vlp]) {
                            int vIdx = pageNodes[vlp].indexOf(v);
                            if (vIdx >= 0) {
                                relax(pageOffset[vlp] + vIdx, du + pn.crossCost[e]);
                            }
                        }
                    }
                }
            }
            return collectResults(entrances.length, outCosts);
        }

        boolean runBackward(
                SurfaceGrid grid,
                Portals portals,
                Clusters clusters,
                int clusterIdx,
                int seedPage,
                double[] seedCost,
                int[] entrances,
                double[] outCosts) {
            int cx = clusterIdx % clusters.clustersX();
            int cz = clusterIdx / clusters.clustersX();
            int px0 = cx * Clusters.SIDE;
            int px1 = Math.min(px0 + Clusters.SIDE, grid.pagesX());
            int pz0 = cz * Clusters.SIDE;
            int pz1 = Math.min(pz0 + Clusters.SIDE, grid.pagesZ());

            int total = loadPages(grid, portals, px0, px1, pz0, pz1);
            Arrays.fill(head, 0, total, -1);
            int edgeCount = 0;
            for (int u = 0; u < total; u++) {
                int lp = vertexPage[u];
                if (!pageResident[lp]) {
                    continue;
                }
                Portals.Node pn = pageNodes[lp];
                int li = vertexLocal[u];
                for (int e = pn.crossStart[li]; e < pn.crossStart[li + 1]; e++) {
                    int v = pn.crossNode[e];
                    int vpx = grid.nodeX(v) >> 4;
                    int vpz = grid.nodeZ(v) >> 4;
                    if (vpx >= px0 && vpx < px1 && vpz >= pz0 && vpz < pz1) {
                        int vlp = (vpz - pz0) * Clusters.SIDE + (vpx - px0);
                        if (pageResident[vlp]) {
                            int vIdx = pageNodes[vlp].indexOf(v);
                            if (vIdx >= 0) {
                                int vDense = pageOffset[vlp] + vIdx;
                                if (edgeCount == edgeTo.length) {
                                    edgeTo = Arrays.copyOf(edgeTo, edgeCount * 2);
                                    edgeCost = Arrays.copyOf(edgeCost, edgeCount * 2);
                                    edgeNext = Arrays.copyOf(edgeNext, edgeCount * 2);
                                }
                                edgeTo[edgeCount] = u;
                                edgeCost[edgeCount] = pn.crossCost[e];
                                edgeNext[edgeCount] = head[vDense];
                                head[vDense] = edgeCount++;
                            }
                        }
                    }
                }
            }

            int seedPx = seedPage % grid.pagesX();
            int seedPz = seedPage / grid.pagesX();
            int seedLp = (seedPz - pz0) * Clusters.SIDE + (seedPx - px0);

            Arrays.fill(dist, 0, total, Portals.NONE);
            Arrays.fill(heapAt, 0, total, -1);
            heapSize = 0;
            popped = 0;
            for (int i = 0; i < pageNodes[seedLp].nodes.length; i++) {
                if (seedCost[i] < Portals.NONE) {
                    relax(pageOffset[seedLp] + i, seedCost[i]);
                }
            }

            int remaining = markEntrances(grid, entrances, px0, pz0);
            while (heapSize > 0) {
                int v = pop();
                popped++;
                if (isTarget[v] && --remaining == 0) {
                    break;
                }
                int lp = vertexPage[v];
                if (!pageResident[lp]) {
                    continue;
                }
                double dv = dist[v];
                int li = vertexLocal[v];
                Portals.Node pn = pageNodes[lp];
                int pk = pn.nodes.length;
                int off = pageOffset[lp];
                for (int j = 0; j < pk; j++) {
                    double w = pn.cost[j * pk + li]; // backward: cost(j -> li)
                    if (j != li && w < Portals.NONE) {
                        relax(off + j, dv + w);
                    }
                }
                for (int e = head[v]; e >= 0; e = edgeNext[e]) {
                    relax(edgeTo[e], dv + edgeCost[e]);
                }
            }
            return collectResults(entrances.length, outCosts);
        }

        private int loadPages(SurfaceGrid grid, Portals portals, int px0, int px1, int pz0, int pz1) {
            int pagesX = grid.pagesX();
            int total = 0;
            for (int pz = pz0; pz < pz1; pz++) {
                for (int px = px0; px < px1; px++) {
                    int lp = (pz - pz0) * Clusters.SIDE + (px - px0);
                    pageResident[lp] = grid.resident(px, pz);
                    Portals.Node pn = portals.page(pz * pagesX + px);
                    pageNodes[lp] = pn;
                    pageOffset[lp] = total;
                    int nextTotal = total + pn.nodes.length;
                    ensureCapacity(nextTotal);
                    for (int i = 0; i < pn.nodes.length; i++) {
                        int u = total + i;
                        vertexPage[u] = lp;
                        vertexLocal[u] = i;
                        isTarget[u] = false;
                    }
                    total = nextTotal;
                }
            }
            return total;
        }

        private int[] entranceDense = new int[64];

        private int markEntrances(SurfaceGrid grid, int[] entrances, int px0, int pz0) {
            if (entranceDense.length < entrances.length) {
                entranceDense = new int[entrances.length];
            }
            int count = 0;
            for (int i = 0; i < entrances.length; i++) {
                int node = entrances[i];
                int px = grid.nodeX(node) >> 4;
                int pz = grid.nodeZ(node) >> 4;
                int lp = (pz - pz0) * Clusters.SIDE + (px - px0);
                int idx = pageNodes[lp].indexOf(node);
                int dense = pageOffset[lp] + idx;
                entranceDense[i] = dense;
                if (!isTarget[dense]) {
                    isTarget[dense] = true;
                    count++;
                }
            }
            return count;
        }

        private boolean collectResults(int k, double[] outCosts) {
            boolean any = false;
            for (int i = 0; i < k; i++) {
                double d = dist[entranceDense[i]];
                outCosts[i] = d;
                if (d < Portals.NONE) {
                    any = true;
                }
            }
            return any;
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

        private void ensureCapacity(int needed) {
            if (needed <= vertexPage.length) {
                return;
            }
            int next = Math.max(needed, vertexPage.length * 2);
            vertexPage = Arrays.copyOf(vertexPage, next);
            vertexLocal = Arrays.copyOf(vertexLocal, next);
            isTarget = Arrays.copyOf(isTarget, next);
            head = Arrays.copyOf(head, next);
            dist = Arrays.copyOf(dist, next);
            heap = Arrays.copyOf(heap, next);
            heapAt = Arrays.copyOf(heapAt, next);
        }
    }
}
