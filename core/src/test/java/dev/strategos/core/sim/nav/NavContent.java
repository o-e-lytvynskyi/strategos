package dev.strategos.core.sim.nav;

import java.util.Arrays;
import java.util.BitSet;

/**
 * Test support: a digest of a grid's second-level graphs for comparing a live grid with a restored one. It covers the
 * queue of pending pages and dirty clusters as they stand, and the content of every page and cluster a search may use
 * (not pending, not dirty or held); what waits is stale by design and is compared once it settles.
 */
public final class NavContent {
    private NavContent() {}

    public static int digest(SurfaceGrid grid) {
        Portals portals = grid.portals();
        int h = 1;
        h = 31 * h + Arrays.hashCode(portals.pendingOrder());
        BitSet pending = portals.pendingPages();
        for (int p = 0; p < grid.pagesX() * grid.pagesZ(); p++) {
            if (pending != null && pending.get(p)) {
                continue;
            }
            Portals.Node n = portals.page(p);
            h = 31 * h + Arrays.hashCode(n.nodes);
            h = 31 * h + Arrays.hashCode(n.cost);
            h = 31 * h + Arrays.hashCode(n.crossStart);
            h = 31 * h + Arrays.hashCode(n.crossNode);
            h = 31 * h + Arrays.hashCode(n.crossCost);
        }
        Clusters clusters = grid.clusters();
        if (clusters != null) {
            h = 31 * h + Arrays.hashCode(clusters.dirtyOrder());
            for (int c = 0; c < clusters.count(); c++) {
                if (clusters.dirty(c)) {
                    continue;
                }
                Clusters.Cluster k = clusters.cluster(c);
                h = 31 * h + Arrays.hashCode(k.nodes);
                h = 31 * h + Arrays.hashCode(k.cost);
                h = 31 * h + Arrays.hashCode(k.crossStart);
                h = 31 * h + Arrays.hashCode(k.crossNode);
                h = 31 * h + Arrays.hashCode(k.crossCost);
            }
        }
        return h;
    }

    /** How many clusters of {@code after} are not the very objects they were in {@code before}: the rebuilds between. */
    public static int clustersRebuilt(SurfaceGrid before, SurfaceGrid after) {
        Clusters a = before.clusters();
        Clusters b = after.clusters();
        if (a == null || b == null) {
            return 0;
        }
        int rebuilt = 0;
        for (int c = 0; c < b.count(); c++) {
            if (a.cluster(c) != b.cluster(c)) {
                rebuilt++;
            }
        }
        return rebuilt;
    }
}
