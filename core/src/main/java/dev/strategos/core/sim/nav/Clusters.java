package dev.strategos.core.sim.nav;

import dev.strategos.core.shared.HotPath;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.Arrays;
import java.util.BitSet;
import org.jspecify.annotations.Nullable;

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
 *
 * <p>A paced grid ({@link SurfaceGrid.Pacing}) marks the clusters it must rebuild <em>dirty</em> and rebuilds a few per
 * tick, lowest index first ({@link #settle}); searches treat a dirty cluster as absent. A cluster holding a page whose
 * portals are pending ({@link Portals#pending}) stays dirty until they are settled.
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

    static final Cluster EMPTY_CLUSTER = new Cluster(new int[0], new double[0], new int[1], new int[0], new double[0]);

    private final int clustersX;
    private final int clustersZ;
    private final Cluster[] clusters;
    private final @Nullable BitSet dirty;
    private final int @Nullable [] dirtyOrder;
    private final @Nullable BitSet held;

    private Clusters(int clustersX, int clustersZ, Cluster[] clusters) {
        this(clustersX, clustersZ, clusters, null, null);
    }

    /**
     * {@code dirty}: clusters waiting for a rebuild (a paced grid marks every cluster a published page can touch, so
     * no other cluster is stale and the set is all the state there is to save). {@code held}: clusters holding a page
     * whose portals are pending, which no search may use either, though nothing about them needs a rebuild until those
     * settle; derived from the portals.
     */
    private Clusters(
            int clustersX, int clustersZ, Cluster[] clusters, int @Nullable [] dirtyOrder, @Nullable BitSet held) {
        this.clustersX = clustersX;
        this.clustersZ = clustersZ;
        this.clusters = clusters;
        if (dirtyOrder == null || dirtyOrder.length == 0) {
            this.dirty = null;
            this.dirtyOrder = null;
        } else {
            BitSet waiting = new BitSet(clusters.length);
            for (int c : dirtyOrder) {
                waiting.set(c);
            }
            this.dirty = waiting;
            this.dirtyOrder = dirtyOrder;
        }
        this.held = held == null || held.isEmpty() ? null : held;
    }

    /**
     * The queue after a change: the old queue without the clusters no longer in {@code marks}, then those newly in it
     * (against the old marks) by index; null when nothing waits.
     */
    private int @Nullable [] queue(BitSet marks) {
        IntArrayList out = new IntArrayList(marks.cardinality());
        if (dirtyOrder != null) {
            for (int c : dirtyOrder) {
                if (marks.get(c)) {
                    out.add(c);
                }
            }
        }
        for (int c = marks.nextSetBit(0); c >= 0; c = marks.nextSetBit(c + 1)) {
            if (dirty == null || !dirty.get(c)) {
                out.add(c);
            }
        }
        return out.isEmpty() ? null : out.toIntArray();
    }

    /** Whether cluster {@code index} waits for a rebuild, or for pending portals: level 2 treats it as absent. */
    boolean dirty(int index) {
        return (dirty != null && dirty.get(index)) || (held != null && held.get(index));
    }

    /** How many clusters wait for a rebuild (not counting those only held by pending pages). */
    int waitingCount() {
        return dirty == null ? 0 : dirty.cardinality();
    }

    /** How many clusters wait for {@link #settle}, or for the portals of their pages. */
    int dirtyCount() {
        int count = held == null ? 0 : held.cardinality();
        if (dirty != null) {
            for (int c = dirty.nextSetBit(0); c >= 0; c = dirty.nextSetBit(c + 1)) {
                if (held == null || !held.get(c)) {
                    count++;
                }
            }
        }
        return count;
    }

    /** How many clusters a {@link #settle} could rebuild now: those waiting that no pending page holds back. */
    int rebuildableCount() {
        int count = 0;
        if (dirty != null) {
            for (int c = dirty.nextSetBit(0); c >= 0; c = dirty.nextSetBit(c + 1)) {
                if (held == null || !held.get(c)) {
                    count++;
                }
            }
        }
        return count;
    }

    /** The clusters holding a page of {@code waiting}, or null when none does. */
    private @Nullable BitSet holding(SurfaceGrid grid, @Nullable BitSet waiting) {
        if (waiting == null) {
            return null;
        }
        BitSet clusterSet = new BitSet(clusters.length);
        for (int p = waiting.nextSetBit(0); p >= 0; p = waiting.nextSetBit(p + 1)) {
            clusterSet.set(clusterOfPage(p % grid.pagesX(), p / grid.pagesX()));
        }
        return clusterSet;
    }

    /** Builds every cluster of {@code grid} from {@code portals} afresh. */
    static Clusters of(SurfaceGrid grid, Portals portals) {
        int cxCount = (grid.pagesX() + SIDE - 1) / SIDE;
        int czCount = (grid.pagesZ() + SIDE - 1) / SIDE;
        Cluster[] built = new Cluster[cxCount * czCount];
        ClusterEntrances builder = new ClusterEntrances();
        for (int cz = 0; cz < czCount; cz++) {
            for (int cx = 0; cx < cxCount; cx++) {
                built[cz * cxCount + cx] = builder.build(grid, portals, cx, cz, cxCount, czCount);
            }
        }
        return new Clusters(cxCount, czCount, built);
    }

    /**
     * Updates clusters containing a page whose {@link Portals.Node} instance changed (and any adjacent cluster whose
     * kept border crossings with a rebuilt cluster changed), sharing every other cluster unchanged. Whatever was dirty
     * is rebuilt too, so the result equals a fresh build.
     */
    Clusters update(SurfaceGrid grid, Portals oldPortals, Portals newPortals) {
        BitSet marks = dirty == null ? new BitSet(clusters.length) : (BitSet) dirty.clone();
        int pagesX = grid.pagesX();
        int pagesZ = grid.pagesZ();
        for (int cz = 0; cz < clustersZ; cz++) {
            int pz0 = cz * SIDE;
            int pz1 = Math.min(pz0 + SIDE, pagesZ);
            for (int cx = 0; cx < clustersX; cx++) {
                int px0 = cx * SIDE;
                int px1 = Math.min(px0 + SIDE, pagesX);
                if (clusterDirty(oldPortals, newPortals, pagesX, px0, px1, pz0, pz1)) {
                    marks.set(cz * clustersX + cx);
                }
            }
        }
        return rebuild(grid, newPortals, marks, Integer.MAX_VALUE, true);
    }

    /**
     * A paced publication of {@code changed} pages: every cluster holding one of them or a page next to one (those are
     * the pages whose portals are redone, and a border between two clusters changes with either side) is marked dirty,
     * and nothing is rebuilt. The marks need no cluster's content, so a restored grid with the same marks continues
     * as this one does.
     */
    Clusters mark(SurfaceGrid grid, int[] changed, Portals newPortals) {
        BitSet marks = dirty == null ? new BitSet(clusters.length) : (BitSet) dirty.clone();
        int pagesX = grid.pagesX();
        int pagesZ = grid.pagesZ();
        for (int p : changed) {
            int px = p % pagesX;
            int pz = p / pagesX;
            marks.set(clusterOfPage(px, pz));
            if (px > 0) marks.set(clusterOfPage(px - 1, pz));
            if (px + 1 < pagesX) marks.set(clusterOfPage(px + 1, pz));
            if (pz > 0) marks.set(clusterOfPage(px, pz - 1));
            if (pz + 1 < pagesZ) marks.set(clusterOfPage(px, pz + 1));
        }
        return new Clusters(clustersX, clustersZ, clusters, queue(marks), holding(grid, newPortals.pendingPages()));
    }

    /** These clusters with {@code held} recomputed from {@code portals} (a page settled early, an eviction). */
    Clusters held(SurfaceGrid grid, Portals portals) {
        return new Clusters(clustersX, clustersZ, clusters, dirtyOrder, holding(grid, portals.pendingPages()));
    }

    /** These clusters with exactly the clusters of {@code queue} dirty, in that order (a restore: the rest is built afresh). */
    Clusters withDirty(SurfaceGrid grid, Portals portals, int[] queue) {
        return new Clusters(clustersX, clustersZ, clusters, queue, holding(grid, portals.pendingPages()));
    }

    /** The dirty clusters, oldest first, or null when none is. */
    int @Nullable [] dirtyOrder() {
        return dirtyOrder;
    }

    /** The dirty clusters as a set, or null when none is. */
    @Nullable BitSet dirtyClusters() {
        return dirty;
    }

    /**
     * This graph with up to {@code budget} of its dirty clusters rebuilt from {@code portals}, longest-waiting first; a
     * cluster with a pending page waits. Returns this graph, allocating nothing, when nothing is rebuildable and
     * {@code portalsSettled} is false (the pending pages, so the held clusters, are as they were).
     */
    Clusters settle(SurfaceGrid grid, Portals portals, int budget, boolean portalsSettled) {
        if (dirty == null || nextRebuildable(dirty, portals.pendingPages(), grid.pagesX(), grid.pagesZ()) < 0) {
            return portalsSettled ? held(grid, portals) : this;
        }
        return rebuild(grid, portals, (BitSet) dirty.clone(), budget, false);
    }

    /** {@code cascade}: a rebuilt cluster whose kept crossings no longer match a neighbour's dirties it too. */
    private Clusters rebuild(SurfaceGrid grid, Portals portals, BitSet marks, int budget, boolean cascade) {
        Cluster[] next = clusters.clone();
        @Nullable ClusterEntrances builder = null;
        BitSet rebuilt = new BitSet(clusters.length);
        int built = 0;
        int pagesX = grid.pagesX();
        int pagesZ = grid.pagesZ();
        BitSet waiting = portals.pendingPages();
        while (built < budget) {
            int idx = nextRebuildable(marks, waiting, pagesX, pagesZ);
            if (idx < 0) {
                break;
            }
            int cx = idx % clustersX;
            int cz = idx / clustersX;
            marks.clear(idx);
            rebuilt.set(idx);
            if (builder == null) {
                builder = new ClusterEntrances();
            }
            next[idx] = builder.build(grid, portals, cx, cz, clustersX, clustersZ);
            built++;
            if (!cascade) {
                continue;
            }
            for (int dir = 0; dir < 4; dir++) {
                int ncx = cx + (dir == 0 ? -1 : dir == 1 ? 1 : 0);
                int ncz = cz + (dir == 2 ? -1 : dir == 3 ? 1 : 0);
                if (ncx < 0 || ncz < 0 || ncx >= clustersX || ncz >= clustersZ) {
                    continue;
                }
                int nc = ncz * clustersX + ncx;
                if (!marks.get(nc)
                        && !rebuilt.get(nc)
                        && builder.neighbourMismatch(grid, idx, dir, clustersX, next[nc])) {
                    marks.set(nc);
                }
            }
        }
        return new Clusters(clustersX, clustersZ, next, queue(marks), holding(grid, waiting));
    }

    /** The longest-waiting dirty cluster none of whose pages has pending portals, or -1. */
    private int nextRebuildable(BitSet marks, @Nullable BitSet waiting, int pagesX, int pagesZ) {
        if (dirtyOrder != null) {
            for (int idx : dirtyOrder) {
                if (marks.get(idx)
                        && (waiting == null
                                || !holdsPending(waiting, pagesX, pagesZ, idx % clustersX, idx / clustersX))) {
                    return idx;
                }
            }
        }
        for (int idx = marks.nextSetBit(0); idx >= 0; idx = marks.nextSetBit(idx + 1)) {
            if (waiting == null || !holdsPending(waiting, pagesX, pagesZ, idx % clustersX, idx / clustersX)) {
                return idx;
            }
        }
        return -1;
    }

    private static boolean holdsPending(BitSet waiting, int pagesX, int pagesZ, int cx, int cz) {
        int pz1 = Math.min(cz * SIDE + SIDE, pagesZ);
        int px1 = Math.min(cx * SIDE + SIDE, pagesX);
        for (int pz = cz * SIDE; pz < pz1; pz++) {
            for (int px = cx * SIDE; px < px1; px++) {
                if (waiting.get(pz * pagesX + px)) {
                    return true;
                }
            }
        }
        return false;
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
}
