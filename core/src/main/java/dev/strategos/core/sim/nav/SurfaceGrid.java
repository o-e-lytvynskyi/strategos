package dev.strategos.core.sim.nav;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.HotPath;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A match's published pages (04 §9.1): {@code pagesX x pagesZ} pages over the match space, replaced copy-on-write, so
 * a path job keeps the grid it captured while the core publishes newer pages. A node is a surface, numbered {@code
 * (page * 256 + column) * 4 + layer}. Links inside a page come from its packed bits; links across a page edge follow
 * {@link PageBuilder#linkable}, with the same smallest-rise choice. Columns of the last pages beyond the match's size
 * are outside: a page is captured whole, but no path leaves the match.
 */
@CoreApi
@HotPath
public final class SurfaceGrid {
    private final int sizeX;
    private final int sizeZ;
    private final int pagesX;
    private final int pagesZ;
    private final MobilityClass mobility;
    private final @Nullable SurfacePage[] pages;
    private final @Nullable PageSummary[] summaries;
    private final long version;
    private final Components components;
    private final Portals portals;
    private final @Nullable Clusters clusters;
    private final int[] emptyWanted;
    private final int[] wanted;
    private final @Nullable Pacing pacing;

    /**
     * How an open-world grid spreads the rebuilding of its second-level graphs over ticks (M13 T16b). What waits is a
     * queue, first come first served (a publication's pages join by index; a page published again keeps its place).
     * Each tick {@link #settle()} redoes the first {@code portalPages + pending / DRAIN} pending pages' abstract nodes
     * ({@link Portals}), then rebuilds the first {@code clusters + dirty / DRAIN} rebuildable dirty clusters ({@link
     * Clusters}), {@code DRAIN} being 8: a queue of {@code n} loses an eighth of itself each tick on top of the fixed
     * share, so a steady inflow of {@code r} pages a tick settles to a queue of about {@code 8 * (r - portalPages)},
     * none for {@code r <= portalPages}, and after the inflow stops it empties in about {@code 8 * ln n} ticks. Until
     * then searches treat what waits as absent and fall back to a lower level. A publication of more than {@code bulk}
     * pages (the claim's prewarm, a restore) is built at once, with everything that waited. A grid without pacing, an
     * arena's always, rebuilds at once.
     */
    public record Pacing(int portalPages, int clusters, int bulk) {
        /** The queue's share that also settles each tick: one in {@code DRAIN}. */
        public static final int DRAIN = 8;

        public Pacing {
            if (portalPages < 1 || clusters < 1 || bulk < 1) {
                throw new IllegalArgumentException(
                        "a pacing's limits are positive: " + portalPages + ", " + clusters + ", " + bulk);
            }
        }
    }

    /**
     * A grid over {@code pages} and {@code summaries}; its components, portals and optional clusters are {@code
     * previous}'s updated for {@code changed}.
     */
    private SurfaceGrid(
            int sizeX,
            int sizeZ,
            MobilityClass mobility,
            @Nullable SurfacePage[] pages,
            @Nullable PageSummary[] summaries,
            long version,
            @Nullable SurfaceGrid previous,
            int[] changed,
            boolean clustered,
            @Nullable Pacing pacing,
            boolean immediate) {
        this.sizeX = sizeX;
        this.sizeZ = sizeZ;
        this.pagesX = (sizeX + 15) >> 4;
        this.pagesZ = (sizeZ + 15) >> 4;
        this.mobility = mobility;
        this.pages = pages;
        this.summaries = summaries;
        this.version = version;
        this.pacing = pacing;
        boolean defer = pacing != null && previous != null && !immediate && changed.length <= pacing.bulk();
        this.components = previous == null ? Components.of(this) : previous.components.update(this, changed);
        this.portals = previous == null ? Portals.of(this) : previous.portals.update(this, changed, defer);
        this.clusters = !clustered
                ? null
                : (previous == null || previous.clusters == null
                        ? Clusters.of(this, this.portals)
                        : defer
                                ? previous.clusters.mark(this, changed, this.portals)
                                : previous.clusters.update(this, previous.portals, this.portals));
        this.emptyWanted = previous == null ? new int[0] : previous.emptyWanted;
        int[] portWanted = this.portals.wanted();
        this.wanted = portWanted.length == 0 ? this.emptyWanted : portWanted;
    }

    /** A grid with carried-over components, portals and clusters (eviction changes no content). */
    private SurfaceGrid(
            int sizeX,
            int sizeZ,
            MobilityClass mobility,
            @Nullable SurfacePage[] pages,
            @Nullable PageSummary[] summaries,
            long version,
            Components components,
            Portals portals,
            @Nullable Clusters clusters,
            int[] emptyWanted,
            @Nullable Pacing pacing) {
        this.sizeX = sizeX;
        this.sizeZ = sizeZ;
        this.pagesX = (sizeX + 15) >> 4;
        this.pagesZ = (sizeZ + 15) >> 4;
        this.mobility = mobility;
        this.pages = pages;
        this.summaries = summaries;
        this.version = version;
        this.components = components;
        this.portals = portals;
        this.clusters = clusters;
        this.emptyWanted = emptyWanted;
        this.wanted = emptyWanted;
        this.pacing = pacing;
    }

    /** A grid of empty pages covering {@code sizeX x sizeZ} match-local columns (unclustered, for arenas). */
    public static SurfaceGrid empty(int sizeX, int sizeZ, MobilityClass mobility) {
        return empty(sizeX, sizeZ, mobility, false);
    }

    /**
     * A grid of empty pages covering {@code sizeX x sizeZ} match-local columns; {@code clustered} adds the second
     * HPA* level for open-world masked spaces.
     */
    public static SurfaceGrid empty(int sizeX, int sizeZ, MobilityClass mobility, boolean clustered) {
        return empty(sizeX, sizeZ, mobility, clustered, null);
    }

    /** As the clustered form, spreading its rebuilding over ticks as {@code pacing} says; null rebuilds at once. */
    public static SurfaceGrid empty(
            int sizeX, int sizeZ, MobilityClass mobility, boolean clustered, @Nullable Pacing pacing) {
        int pagesX = (sizeX + 15) >> 4;
        int pagesZ = (sizeZ + 15) >> 4;
        SurfacePage[] pages = new SurfacePage[pagesX * pagesZ];
        for (int pz = 0; pz < pagesZ; pz++) {
            for (int px = 0; px < pagesX; px++) {
                pages[pz * pagesX + px] = SurfacePage.empty(new PageCoord(px, pz));
            }
        }
        return new SurfaceGrid(
                sizeX,
                sizeZ,
                mobility,
                pages,
                new PageSummary[pages.length],
                0,
                null,
                new int[0],
                clustered,
                pacing,
                false);
    }

    /** A new grid with {@code page} in its place; this grid is unchanged. */
    public SurfaceGrid publish(SurfacePage page) {
        return publishAll(List.of(page));
    }

    /**
     * A new grid with {@code published} in their places, a later page replacing an earlier one at the same place, and
     * its components updated once; this grid is unchanged. The version grows by the number of pages.
     */
    public SurfaceGrid publishAll(List<SurfacePage> published) {
        return publishAll(published, false);
    }

    /** As {@link #publishAll(List)}; {@code immediate} builds everything now, whatever the pacing (a restore). */
    public SurfaceGrid publishAll(List<SurfacePage> published, boolean immediate) {
        @Nullable SurfacePage[] copy = Arrays.copyOf(pages, pages.length);
        @Nullable PageSummary[] copySummaries = Arrays.copyOf(summaries, summaries.length);
        int[] changed = new int[published.size()];
        for (int i = 0; i < changed.length; i++) {
            SurfacePage page = published.get(i);
            PageCoord c = page.coord();
            if (c.x() >= pagesX || c.z() >= pagesZ) {
                throw new IllegalArgumentException("page " + c + " outside a grid of " + pagesX + " x " + pagesZ);
            }
            int idx = c.z() * pagesX + c.x();
            changed[i] = idx;
            copy[idx] = page;
            copySummaries[idx] = null;
        }
        return new SurfaceGrid(
                sizeX,
                sizeZ,
                mobility,
                copy,
                copySummaries,
                version + changed.length,
                this,
                changed,
                clusters != null,
                pacing,
                immediate);
    }

    /**
     * A new grid where the resident {@code pageIndices} become {@link PageSummary} entries; components and portals carry
     * over unchanged because eviction changes no content. A page whose abstract nodes still wait ({@link #settle}) is
     * settled first: its summary freezes them.
     */
    public SurfaceGrid evict(int[] pageIndices) {
        SurfaceGrid basis = settledFor(pageIndices);
        @Nullable SurfacePage[] copy = Arrays.copyOf(pages, pages.length);
        @Nullable PageSummary[] copySummaries = Arrays.copyOf(summaries, summaries.length);
        for (int p : pageIndices) {
            if (p < 0 || p >= pages.length) {
                throw new IllegalArgumentException("page " + p + " outside 0.." + pages.length);
            }
            if (copy[p] == null) {
                throw new IllegalStateException("page " + p + " is not resident");
            }
            copySummaries[p] = PageSummary.of(basis, p);
            copy[p] = null;
        }
        return new SurfaceGrid(
                sizeX,
                sizeZ,
                mobility,
                copy,
                copySummaries,
                version,
                basis.components,
                basis.portals,
                basis.clusters,
                emptyWanted,
                pacing);
    }

    /**
     * This grid with the abstract nodes of {@code pageIndices} settled, or this grid when none waits: what a summary of
     * those pages is taken from.
     */
    public SurfaceGrid settledFor(int[] pageIndices) {
        if (!portals.hasPending()) {
            return this;
        }
        BitSet which = new BitSet();
        for (int p : pageIndices) {
            if (p >= 0 && p < pages.length) {
                which.set(p);
            }
        }
        Portals settled = portals.settle(this, which);
        if (settled == portals) {
            return this;
        }
        Clusters marked = clusters == null ? null : clusters.held(this, settled);
        return new SurfaceGrid(
                sizeX, sizeZ, mobility, pages, summaries, version, components, settled, marked, emptyWanted, pacing);
    }

    /**
     * One tick's share of a paced grid's rebuilding (see {@link Pacing}): the waiting pages' abstract nodes, then the
     * dirty clusters, each in index order within its budget. This grid when nothing waits or the grid is not paced.
     */
    public SurfaceGrid settle() {
        return settle(true);
    }

    /**
     * As {@link #settle()}; without {@code clusters} only the waiting pages' abstract nodes are redone (a tick that
     * already publishes pages leaves the costlier cluster rebuild to a quieter one).
     */
    public SurfaceGrid settle(boolean clusters) {
        if (pacing == null || backlog() == 0) {
            return this;
        }
        Portals settled = portals.settle(this, pacing.portalPages() + portals.pendingCount() / Pacing.DRAIN);
        Clusters next = this.clusters;
        if (next != null) {
            next = clusters
                    ? next.settle(
                            this, settled, pacing.clusters() + next.waitingCount() / Pacing.DRAIN, settled != portals)
                    : (settled != portals ? next.held(this, settled) : next);
        }
        if (settled == portals && next == this.clusters) {
            return this;
        }
        return new SurfaceGrid(
                sizeX, sizeZ, mobility, pages, summaries, version, components, settled, next, emptyWanted, pacing);
    }

    /**
     * One stage of a tick's share (see {@link Pacing}): the waiting pages' abstract nodes, or, with {@code clusters},
     * the dirty clusters alone. A tick that spends its share on one stage of one grid stays as light as that stage
     * (M13 T16c). This grid when the stage has nothing to do or the grid is not paced.
     */
    public SurfaceGrid settleStage(boolean clusters) {
        if (pacing == null || backlog() == 0) {
            return this;
        }
        if (!clusters) {
            return settle(false);
        }
        Clusters current = this.clusters;
        if (current == null) {
            return this;
        }
        Clusters next = current.settle(this, portals, pacing.clusters() + current.waitingCount() / Pacing.DRAIN, false);
        if (next == current) {
            return this;
        }
        return new SurfaceGrid(
                sizeX, sizeZ, mobility, pages, summaries, version, components, portals, next, emptyWanted, pacing);
    }

    /** The pages whose abstract nodes wait for {@link #settle}. */
    public int pendingPages() {
        return portals.pendingCount();
    }

    /** The clusters a cluster stage of {@link #settleStage} could rebuild now: waiting, and no pending page holds them. */
    public int rebuildableClusters() {
        return clusters == null ? 0 : clusters.rebuildableCount();
    }

    /**
     * What a paced grid still has to do, as page and cluster indices: the pages with pending abstract nodes, those
     * among them that changed themselves, and the dirty clusters. Null when nothing waits (always, unpaced).
     */
    public @Nullable PaceState pace() {
        if (!portals.hasPending() && (clusters == null || clusters.dirtyClusters() == null)) {
            return null;
        }
        int[] pending = portals.pendingOrder();
        BitSet fresh = portals.freshPages();
        int[] dirty = clusters == null ? null : clusters.dirtyOrder();
        return new PaceState(
                pending == null ? new IntArrayList() : new IntArrayList(pending),
                fresh == null ? new BitSet() : (BitSet) fresh.clone(),
                dirty == null ? new IntArrayList() : new IntArrayList(dirty));
    }

    /**
     * {@link #pace()}'s answer: the pending page indices and the dirty cluster indices, each oldest first (the queue's
     * order), and among the pages those that changed themselves.
     */
    public record PaceState(IntList pending, BitSet fresh, IntList dirty) {}

    /**
     * This grid, fully built, with {@code state} left waiting as it was saved: the pages' nodes and the clusters stand
     * built from the pages, and the next {@link #settle()} runs the saved order. Pages that are not resident here are
     * ignored.
     */
    public SurfaceGrid withPace(PaceState state) {
        if (pacing == null) {
            return this;
        }
        IntArrayList pending = new IntArrayList();
        BitSet seen = new BitSet();
        for (int k = 0; k < state.pending().size(); k++) {
            int p = state.pending().getInt(k);
            if (p >= 0 && p < pages.length && summaries[p] == null && !seen.get(p)) {
                seen.set(p);
                pending.add(p);
            }
        }
        BitSet fresh = (BitSet) state.fresh().clone();
        fresh.and(seen);
        IntArrayList dirty = new IntArrayList();
        if (clusters != null) {
            BitSet marked = new BitSet();
            for (int k = 0; k < state.dirty().size(); k++) {
                int c = state.dirty().getInt(k);
                if (c >= 0 && c < clusters.count() && !marked.get(c)) {
                    marked.set(c);
                    dirty.add(c);
                }
            }
        }
        Portals waiting = portals.withPending(pending.toIntArray(), fresh);
        Clusters marked = clusters == null ? null : clusters.withDirty(this, waiting, dirty.toIntArray());
        return new SurfaceGrid(
                sizeX, sizeZ, mobility, pages, summaries, version, components, waiting, marked, emptyWanted, pacing);
    }

    /** What still waits for {@link #settle}: pages with pending abstract nodes plus dirty clusters. */
    public int backlog() {
        return portals.pendingCount() + (clusters == null ? 0 : clusters.dirtyCount());
    }

    /**
     * A new grid where {@code installed} become summary pages (for restore); components and portals are updated as for
     * a publication, using each summary's frozen local components and portal basis without running Dijkstra.
     */
    public SurfaceGrid install(List<PageSummary> installed) {
        @Nullable SurfacePage[] copy = Arrays.copyOf(pages, pages.length);
        @Nullable PageSummary[] copySummaries = Arrays.copyOf(summaries, summaries.length);
        int[] changed = new int[installed.size()];
        for (int i = 0; i < changed.length; i++) {
            PageSummary summary = installed.get(i);
            PageCoord c = summary.coord();
            if (c.x() >= pagesX || c.z() >= pagesZ) {
                throw new IllegalArgumentException("page " + c + " outside a grid of " + pagesX + " x " + pagesZ);
            }
            int idx = c.z() * pagesX + c.x();
            changed[i] = idx;
            copy[idx] = null;
            copySummaries[idx] = summary;
        }
        return new SurfaceGrid(
                sizeX,
                sizeZ,
                mobility,
                copy,
                copySummaries,
                version + changed.length,
                this,
                changed,
                clusters != null,
                pacing,
                true);
    }

    /** Pages (sorted, distinct) whose portal node set changed while still a summary during this grid's construction. */
    public int[] wanted() {
        return wanted.length == 0 ? emptyWanted : wanted.clone();
    }

    /** The portal graph of hierarchical search (PATH-08). */
    Portals portals() {
        return portals;
    }

    /** The second-level cluster graph for masked grids, or null on arenas (PATH-13). */
    @Nullable Clusters clusters() {
        return clusters;
    }

    /** Reachability over this grid's surfaces (PATH-04). */
    public Components components() {
        return components;
    }

    /** The components a unit standing on {@code node} can reach (PATH-04). */
    public BitSet reachableFrom(int node) {
        return components.reachable(component(node));
    }

    /** The component of a node: two surfaces reach each other exactly when their components are equal. */
    public int component(int node) {
        int page = node / (SurfacePage.COLUMNS * SurfacePage.MAX_LAYERS);
        int column = (node / SurfacePage.MAX_LAYERS) % SurfacePage.COLUMNS;
        return components.of(this, page, column, nodeLayer(node));
    }

    /** The page-local component of a node (depends only on its own page, including summaries). */
    int localComponent(int node) {
        int page = node / (SurfacePage.COLUMNS * SurfacePage.MAX_LAYERS);
        int column = (node / SurfacePage.MAX_LAYERS) % SurfacePage.COLUMNS;
        int layer = nodeLayer(node);
        int[] labels = components.local(page).labels;
        return labels == null ? anyComponent(page, column, layer) : labels[column * 4 + layer];
    }

    /** The match's columns along X; the pages may hold up to 15 more. */
    public int sizeX() {
        return sizeX;
    }

    public int sizeZ() {
        return sizeZ;
    }

    public int pagesX() {
        return pagesX;
    }

    public int pagesZ() {
        return pagesZ;
    }

    public MobilityClass mobility() {
        return mobility;
    }

    /** Grows by one with every publication. */
    public long version() {
        return version;
    }

    public boolean resident(int px, int pz) {
        return px >= 0 && pz >= 0 && px < pagesX && pz < pagesZ && pages[pz * pagesX + px] != null;
    }

    public SurfacePage page(int px, int pz) {
        SurfacePage page = pages[pz * pagesX + px];
        if (page == null) {
            throw new IllegalStateException("page (" + px + ", " + pz + ") is not resident");
        }
        return page;
    }

    @Nullable PageSummary summary(int page) {
        return summaries[page];
    }

    /** Surfaces in the match-local column, 0 outside the grid or on a non-resident page. */
    public int count(int localX, int localZ) {
        if (!inside(localX, localZ)) {
            return 0;
        }
        SurfacePage page = pages[(localZ >> 4) * pagesX + (localX >> 4)];
        return page == null ? 0 : page.count(SurfacePage.column(localX & 15, localZ & 15));
    }

    public int surface(int localX, int localZ, int layer) {
        return page(localX >> 4, localZ >> 4).surface(SurfacePage.column(localX & 15, localZ & 15), layer);
    }

    /** The band base, in blocks, of the page holding the match-local column (PATH-13). */
    public int base(int localX, int localZ) {
        return page(localX >> 4, localZ >> 4).base();
    }

    /**
     * The floor of a surface above the match's bottom, in 1/16: its page's base plus its own floor. Floors of two
     * columns that may lie on two pages compare in this form.
     */
    public int absFloor(int localX, int localZ, int layer) {
        return page(localX >> 4, localZ >> 4).absFloor(SurfacePage.column(localX & 15, localZ & 15), layer);
    }

    /** {@link #absFloor} of a node. */
    public int absFloor(int node) {
        return absFloor(nodeX(node), nodeZ(node), nodeLayer(node));
    }

    /** As {@link #absFloor(int)}, reading edge columns of evicted pages from their summaries. */
    int anyAbsFloor(int node) {
        int x = nodeX(node);
        int z = nodeZ(node);
        return anyBase(x, z) * 16 + Surface.floor(anySurface(x, z, nodeLayer(node)));
    }

    /** Whether the match-local column is in the match. */
    public boolean inside(int localX, int localZ) {
        return localX >= 0 && localZ >= 0 && localX < sizeX && localZ < sizeZ;
    }

    /**
     * The layer of the surface in the neighbouring column {@code dir} that the surface at (x, z, layer) links to, or
     * -1: returns -1 when either column lies on a non-resident page, else {@link #link}.
     */
    public int neighbour(int localX, int localZ, int layer, int dir) {
        int nx = localX + Dir.dx(dir);
        int nz = localZ + Dir.dz(dir);
        if (!inside(nx, nz)) {
            return -1;
        }
        int px = localX >> 4;
        int pz = localZ >> 4;
        SurfacePage page = pages[pz * pagesX + px];
        if (page == null) {
            return -1;
        }
        int npx = nx >> 4;
        int npz = nz >> 4;
        if (npx == px && npz == pz) {
            return page.target(SurfacePage.column(localX & 15, localZ & 15), layer, dir);
        }
        SurfacePage nPage = pages[npz * pagesX + npx];
        if (nPage == null) {
            return -1;
        }
        if (Dir.diagonal(dir)
                && (neighbour(localX, localZ, layer, Dir.left(dir)) < 0
                        || neighbour(localX, localZ, layer, Dir.right(dir)) < 0)) {
            return -1;
        }
        int from = page.surface(SurfacePage.column(localX & 15, localZ & 15), layer);
        int lift = (nPage.base() - page.base()) * 16;
        int ncol = SurfacePage.column(nx & 15, nz & 15);
        int count = nPage.count(ncol);
        int best = -1;
        int bestRise = Integer.MAX_VALUE;
        for (int toLayer = 0; toLayer < count; toLayer++) {
            int to = nPage.surface(ncol, toLayer);
            if (!PageBuilder.linkable(from, to, mobility, lift)) {
                continue;
            }
            int rise = Math.abs(Surface.floor(to) + lift - Surface.floor(from));
            if (rise < bestRise) {
                best = toLayer;
                bestRise = rise;
            }
        }
        return best;
    }

    /**
     * As {@link #neighbour}, reading edge columns of evicted pages from their summaries so {@link Portals} and
     * {@link Components} compute shared borders identically.
     */
    int link(int localX, int localZ, int layer, int dir) {
        int nx = localX + Dir.dx(dir);
        int nz = localZ + Dir.dz(dir);
        if (!inside(nx, nz)) {
            return -1;
        }
        int px = localX >> 4;
        int pz = localZ >> 4;
        if ((nx >> 4) == px && (nz >> 4) == pz) {
            return anyTarget(pz * pagesX + px, SurfacePage.column(localX & 15, localZ & 15), layer, dir);
        }
        int from = anySurface(localX, localZ, layer);
        if (Dir.diagonal(dir)
                && (link(localX, localZ, layer, Dir.left(dir)) < 0
                        || link(localX, localZ, layer, Dir.right(dir)) < 0)) {
            return -1;
        }
        return bestLayer(nx, nz, from, (anyBase(nx, nz) - anyBase(localX, localZ)) * 16);
    }

    int anyCount(int localX, int localZ) {
        if (!inside(localX, localZ)) {
            return 0;
        }
        int p = (localZ >> 4) * pagesX + (localX >> 4);
        int col = SurfacePage.column(localX & 15, localZ & 15);
        SurfacePage page = pages[p];
        if (page != null) {
            return page.count(col);
        }
        PageSummary s = summaries[p];
        return s != null ? s.count(col) : 0;
    }

    int anySurface(int localX, int localZ, int layer) {
        int p = (localZ >> 4) * pagesX + (localX >> 4);
        int col = SurfacePage.column(localX & 15, localZ & 15);
        SurfacePage page = pages[p];
        if (page != null) {
            return page.surface(col, layer);
        }
        PageSummary s = summaries[p];
        if (s != null) {
            return s.surface(col, layer);
        }
        throw new IllegalStateException("page (" + (localX >> 4) + ", " + (localZ >> 4) + ") is not resident");
    }

    int anyBase(int localX, int localZ) {
        int p = (localZ >> 4) * pagesX + (localX >> 4);
        SurfacePage page = pages[p];
        if (page != null) {
            return page.base();
        }
        PageSummary s = summaries[p];
        if (s != null) {
            return s.base();
        }
        throw new IllegalStateException("page (" + (localX >> 4) + ", " + (localZ >> 4) + ") is not resident");
    }

    int anyTarget(int pageIndex, int column, int layer, int dir) {
        SurfacePage page = pages[pageIndex];
        if (page != null) {
            return page.target(column, layer, dir);
        }
        PageSummary s = summaries[pageIndex];
        if (s != null) {
            return s.target(column, layer, dir);
        }
        throw new IllegalStateException("page " + pageIndex + " is not resident");
    }

    int anyComponent(int pageIndex, int column, int layer) {
        SurfacePage page = pages[pageIndex];
        if (page != null) {
            return page.component(column, layer);
        }
        PageSummary s = summaries[pageIndex];
        if (s != null) {
            return s.component(column, layer);
        }
        throw new IllegalStateException("page " + pageIndex + " is not resident");
    }

    /** The layer of the column's surface that {@code from} links to by the rule, or -1. */
    private int bestLayer(int localX, int localZ, int from, int lift) {
        int count = anyCount(localX, localZ);
        int best = -1;
        int bestRise = Integer.MAX_VALUE;
        for (int layer = 0; layer < count; layer++) {
            int to = anySurface(localX, localZ, layer);
            if (!PageBuilder.linkable(from, to, mobility, lift)) {
                continue;
            }
            int rise = Math.abs(Surface.floor(to) + lift - Surface.floor(from));
            if (rise < bestRise) {
                best = layer;
                bestRise = rise;
            }
        }
        return best;
    }

    /** The node number of a surface. */
    public int node(int localX, int localZ, int layer) {
        int page = (localZ >> 4) * pagesX + (localX >> 4);
        return (page * SurfacePage.COLUMNS + SurfacePage.column(localX & 15, localZ & 15)) * SurfacePage.MAX_LAYERS
                + layer;
    }

    public int nodeX(int node) {
        int page = node / (SurfacePage.COLUMNS * SurfacePage.MAX_LAYERS);
        int column = (node / SurfacePage.MAX_LAYERS) % SurfacePage.COLUMNS;
        return (page % pagesX) * 16 + column / 16;
    }

    public int nodeZ(int node) {
        int page = node / (SurfacePage.COLUMNS * SurfacePage.MAX_LAYERS);
        int column = (node / SurfacePage.MAX_LAYERS) % SurfacePage.COLUMNS;
        return (page / pagesX) * 16 + column % 16;
    }

    public static int nodeLayer(int node) {
        return node % SurfacePage.MAX_LAYERS;
    }

    /** The memory of the pages and summaries as stored, with their components, portals and clusters, in bytes (budget G, S8). */
    public long bytes() {
        long total = components.bytes() + portals.bytes() + (clusters != null ? clusters.bytes() : 0L);
        for (int p = 0; p < pages.length; p++) {
            SurfacePage page = pages[p];
            if (page != null) {
                total += page.bytes();
            } else {
                PageSummary summary = summaries[p];
                if (summary != null) {
                    total += summary.bytes();
                }
            }
        }
        return total;
    }
}
