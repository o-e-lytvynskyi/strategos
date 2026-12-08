package dev.strategos.core.sim.nav;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.Arrays;
import java.util.BitSet;
import org.jspecify.annotations.Nullable;

/**
 * HPA*'s abstract graph over a grid (PATH-08, 04 §9.3 stage 2). On each border between two pages, the crossings (a
 * surface linked to one across the border, in either direction) form entrances: runs along the border whose
 * surfaces are linked both ways to their neighbours in the run, on both sides. An entrance gets a portal at every
 * {@value #SPACING}th crossing and at its end; a portal is a pair of surfaces, one each side, with the step's cost each
 * way (infinite where there is no link that way). A page's portal surfaces are its abstract nodes, and the
 * cheapest cost between each two of them inside the page comes from a Dijkstra over the page's own links.
 *
 * <p>Immutable, owned by its {@link SurfaceGrid}. A grid that publishes pages recomputes the borders of those pages
 * and the abstract nodes of those pages and the four next to each. A paced grid ({@link SurfaceGrid.Pacing}) recomputes
 * the borders at once but leaves the abstract nodes of its resident pages to {@link #settle}: a page waiting for it is
 * <em>pending</em>, keeps its last nodes, and searches treat it as absent.
 */
final class Portals {
    static final double NONE = Double.POSITIVE_INFINITY;

    private static final int SLOTS = SurfacePage.COLUMNS * SurfacePage.MAX_LAYERS;

    /** A page's east or south border: its portals, the near surface {@code a}, the far {@code b}. */
    static final class Border {
        final int[] a;
        final int[] b;
        final double[] ab;
        final double[] ba;

        Border(int[] a, int[] b, double[] ab, double[] ba) {
            this.a = a;
            this.b = b;
            this.ab = ab;
            this.ba = ba;
        }
    }

    /** One page's abstract nodes: their surfaces, the costs between them inside the page, their crossings. */
    static final class Node {
        final int[] nodes;
        final double[] cost;
        final int[] crossStart;
        final int[] crossNode;
        final double[] crossCost;

        Node(int[] nodes, double[] cost, int[] crossStart, int[] crossNode, double[] crossCost) {
            this.nodes = nodes;
            this.cost = cost;
            this.crossStart = crossStart;
            this.crossNode = crossNode;
            this.crossCost = crossCost;
        }

        /** The index of grid node {@code node} among the page's abstract nodes, or -1. */
        int indexOf(int node) {
            int i = Arrays.binarySearch(nodes, node);
            return i >= 0 ? i : -1;
        }
    }

    private static final Border EMPTY_BORDER = new Border(new int[0], new int[0], new double[0], new double[0]);

    private final Border[] east;
    private final Border[] south;
    private final Node[] page;
    private final int[] wanted;
    private final @Nullable BitSet pending;
    private final int @Nullable [] order;
    private final @Nullable BitSet fresh;

    private Portals(Border[] east, Border[] south, Node[] page, int[] wanted) {
        this(east, south, page, wanted, null, null);
    }

    /**
     * {@code order}: the pages whose nodes wait for {@link #settle}, oldest first (the queue: a page joins at the end
     * when it first waits and keeps its place while it is published again); {@code fresh}: among them, those that
     * changed themselves.
     */
    private Portals(
            Border[] east, Border[] south, Node[] page, int[] wanted, int @Nullable [] order, @Nullable BitSet fresh) {
        this.east = east;
        this.south = south;
        this.page = page;
        this.wanted = wanted;
        if (order == null || order.length == 0) {
            this.pending = null;
            this.order = null;
            this.fresh = null;
        } else {
            BitSet waiting = new BitSet(page.length);
            for (int p : order) {
                waiting.set(p);
            }
            this.pending = waiting;
            this.order = order;
            this.fresh = fresh;
        }
    }

    /** Every border and page computed afresh. */
    static Portals of(SurfaceGrid grid) {
        int pages = grid.pagesX() * grid.pagesZ();
        Border[] east = new Border[pages];
        Border[] south = new Border[pages];
        for (int p = 0; p < pages; p++) {
            east[p] = border(grid, p, true);
            south[p] = border(grid, p, false);
        }
        Node[] page = new Node[pages];
        Dijkstra dijkstra = new Dijkstra();
        IntArrayList wanted = new IntArrayList();
        for (int p = 0; p < pages; p++) {
            page[p] = node(grid, east, south, p, dijkstra, null, wanted);
        }
        return new Portals(east, south, page, wanted.isEmpty() ? new int[0] : wanted.toIntArray());
    }

    /** This graph after {@code changed} pages of {@code grid} were published. */
    Portals update(SurfaceGrid grid, int[] changed) {
        return update(grid, changed, false);
    }

    /**
     * This graph after {@code changed} pages of {@code grid} were published; with {@code defer}, the abstract nodes of
     * the resident pages among those to redo are left pending (summary pages cost no Dijkstra and are redone at once).
     * Without it, the pending pages of this graph are settled too, so the result is complete.
     */
    Portals update(SurfaceGrid grid, int[] changed, boolean defer) {
        Border[] nextEast = east.clone();
        Border[] nextSouth = south.clone();
        Node[] nextPage = page.clone();
        boolean[] redo = new boolean[page.length];
        for (int p : changed) {
            int px = p % grid.pagesX();
            int pz = p / grid.pagesX();
            nextEast[p] = border(grid, p, true);
            nextSouth[p] = border(grid, p, false);
            if (px > 0) {
                nextEast[p - 1] = border(grid, p - 1, true);
            }
            if (pz > 0) {
                nextSouth[p - grid.pagesX()] = border(grid, p - grid.pagesX(), false);
            }
            redo[p] = true;
            if (px > 0) {
                redo[p - 1] = true;
            }
            if (px + 1 < grid.pagesX()) {
                redo[p + 1] = true;
            }
            if (pz > 0) {
                redo[p - grid.pagesX()] = true;
            }
            if (pz + 1 < grid.pagesZ()) {
                redo[p + grid.pagesX()] = true;
            }
        }
        boolean[] rebuilt = new boolean[page.length];
        for (int p : changed) {
            rebuilt[p] = true;
        }
        BitSet nextPending = pending == null ? new BitSet() : (BitSet) pending.clone();
        BitSet nextFresh = fresh == null ? new BitSet() : (BitSet) fresh.clone();
        IntArrayList joined = new IntArrayList();
        if (!defer) {
            // complete: what waited is redone with this publication's pages, as a full pass over the pending ones
            for (int p = nextPending.nextSetBit(0); p >= 0; p = nextPending.nextSetBit(p + 1)) {
                redo[p] = true;
                rebuilt[p] |= nextFresh.get(p);
            }
            nextPending.clear();
            nextFresh.clear();
        }
        Dijkstra dijkstra = new Dijkstra();
        IntArrayList wanted = new IntArrayList();
        for (int p = 0; p < page.length; p++) {
            if (redo[p]) {
                if (defer && grid.summary(p) == null) {
                    if (!nextPending.get(p)) {
                        joined.add(p);
                    }
                    nextPending.set(p);
                    if (rebuilt[p] || nextFresh.get(p)) {
                        nextFresh.set(p);
                    }
                    continue;
                }
                // a neighbour whose own surfaces and portals are as they were keeps its costs
                nextPage[p] = node(grid, nextEast, nextSouth, p, dijkstra, rebuilt[p] ? null : page[p], wanted);
                nextPending.clear(p);
                nextFresh.clear(p);
            }
        }
        return new Portals(
                nextEast,
                nextSouth,
                nextPage,
                wanted.isEmpty() ? new int[0] : wanted.toIntArray(),
                queue(order, nextPending, joined),
                nextFresh);
    }

    /** Whether page {@code p}'s abstract nodes wait for {@link #settle}: searches treat it as absent. */
    boolean pending(int p) {
        return pending != null && pending.get(p);
    }

    @Nullable BitSet freshPages() {
        return fresh;
    }

    /**
     * The queue after a change: {@code old} without the pages no longer in {@code waiting}, then the {@code joined}
     * pages; null when nothing waits.
     */
    private static int @Nullable [] queue(int @Nullable [] old, BitSet waiting, IntArrayList joined) {
        IntArrayList out = new IntArrayList(waiting.cardinality());
        if (old != null) {
            for (int p : old) {
                if (waiting.get(p)) {
                    out.add(p);
                }
            }
        }
        out.addAll(joined);
        return out.isEmpty() ? null : out.toIntArray();
    }

    /** This graph with exactly the pages of {@code queue} pending, in that order ({@code changed} changed themselves). */
    Portals withPending(int[] queue, BitSet changed) {
        return new Portals(east, south, page, wanted, queue, changed);
    }

    boolean hasPending() {
        return pending != null;
    }

    /** How many pages wait for {@link #settle}. */
    int pendingCount() {
        return pending == null ? 0 : pending.cardinality();
    }

    /** The pages that wait, as a set. */
    @Nullable BitSet pendingPages() {
        return pending;
    }

    /** The pages that wait, oldest first, or null when none does. */
    int @Nullable [] pendingOrder() {
        return order;
    }

    /**
     * This graph with the {@code budget} longest-waiting pending pages of {@code grid} redone, or this graph when none
     * waits. The order is the queue's (first come, first served; a publication's pages join by index), so the same
     * publications settle the same way and no page waits for those that came after it.
     */
    Portals settle(SurfaceGrid grid, int budget) {
        if (order == null) {
            return this;
        }
        BitSet only = new BitSet();
        for (int k = 0; k < budget && k < order.length; k++) {
            only.set(order[k]);
        }
        return settle(grid, only);
    }

    /** This graph with the pending pages among {@code pages} redone (an eviction needs its pages' nodes now). */
    Portals settle(SurfaceGrid grid, BitSet pages) {
        if (pending == null) {
            return this;
        }
        Node[] nextPage = page.clone();
        BitSet nextPending = (BitSet) pending.clone();
        BitSet nextFresh = fresh == null ? new BitSet() : (BitSet) fresh.clone();
        Dijkstra dijkstra = new Dijkstra();
        IntArrayList wanted = new IntArrayList();
        boolean any = false;
        for (int p = pending.nextSetBit(0); p >= 0; p = pending.nextSetBit(p + 1)) {
            if (!pages.get(p)) {
                continue;
            }
            nextPage[p] = node(grid, east, south, p, dijkstra, nextFresh.get(p) ? null : page[p], wanted);
            nextPending.clear(p);
            nextFresh.clear(p);
            any = true;
        }
        return any
                ? new Portals(
                        east, south, nextPage, this.wanted, queue(order, nextPending, new IntArrayList()), nextFresh)
                : this;
    }

    /** Page {@code p}'s abstract nodes (index {@code z * pagesX + x}). */
    Node page(int p) {
        return page[p];
    }

    Border east(int p) {
        return east[p];
    }

    Border south(int p) {
        return south[p];
    }

    int[] wanted() {
        return wanted;
    }

    /** The memory of the borders and pages, in bytes (budget G). */
    long bytes() {
        long total = 0;
        for (int p = 0; p < page.length; p++) {
            Node n = page[p];
            total += 4L * (n.nodes.length + n.crossStart.length + n.crossNode.length)
                    + 8L * (n.cost.length + n.crossCost.length);
            total += 24L * (east[p].a.length + south[p].a.length);
        }
        return total;
    }

    /** How many abstract nodes the graph has. */
    int count() {
        int count = 0;
        for (Node n : page) {
            count += n.nodes.length;
        }
        return count;
    }

    /** Page {@code p}'s east border ({@code east}) or south border: its entrances' portals. */
    private static Border border(SurfaceGrid grid, int p, boolean east) {
        int px = p % grid.pagesX();
        int pz = p / grid.pagesX();
        if (east ? px + 1 >= grid.pagesX() : pz + 1 >= grid.pagesZ()) {
            return EMPTY_BORDER;
        }
        int toward = east ? Dir.E : Dir.S;
        int back = Dir.opposite(toward);
        int along = east ? Dir.S : Dir.E;
        int[] a = new int[16];
        int[] b = new int[16];
        double[] ab = new double[16];
        double[] ba = new double[16];
        int n = 0;
        // open runs: the last crossing of each, as (near layer, far layer), and the run's crossings so far
        int[][] runs = new int[SurfacePage.MAX_LAYERS * SurfacePage.MAX_LAYERS][];
        int[] runLength = new int[runs.length];
        int[] runNear = new int[runs.length];
        int[] runFar = new int[runs.length];
        int open = 0;
        for (int i = 0; i <= VoxelSlice.SIDE; i++) {
            int x = east ? px * 16 + 15 : px * 16 + i;
            int z = east ? pz * 16 + i : pz * 16 + 15;
            int fx = x + Dir.dx(toward);
            int fz = z + Dir.dz(toward);
            boolean inside = i < VoxelSlice.SIDE && grid.inside(x, z) && grid.inside(fx, fz);
            int[][] nextRuns = new int[runs.length][];
            int[] nextLength = new int[runs.length];
            int[] nextNear = new int[runs.length];
            int[] nextFar = new int[runs.length];
            int nextOpen = 0;
            boolean[] taken = new boolean[runs.length];
            if (inside) {
                for (int near = 0; near < grid.anyCount(x, z); near++) {
                    for (int far = 0; far < grid.anyCount(fx, fz); far++) {
                        boolean there = grid.link(x, z, near, toward) == far;
                        boolean backHere = grid.link(fx, fz, far, back) == near;
                        if (!there && !backHere) {
                            continue;
                        }
                        int crossing = near * SurfacePage.MAX_LAYERS + far;
                        int run = -1;
                        for (int r = 0; r < open; r++) {
                            if (!taken[r]
                                    && joined(grid, x - Dir.dx(along), z - Dir.dz(along), runNear[r], near, along)
                                    && joined(grid, fx - Dir.dx(along), fz - Dir.dz(along), runFar[r], far, along)) {
                                run = r;
                                break;
                            }
                        }
                        int[] crossings;
                        int length;
                        if (run >= 0) {
                            taken[run] = true;
                            crossings = runs[run];
                            length = runLength[run];
                        } else {
                            crossings = new int[VoxelSlice.SIDE];
                            length = 0;
                        }
                        crossings[length++] = i * 16 + crossing;
                        nextRuns[nextOpen] = crossings;
                        nextLength[nextOpen] = length;
                        nextNear[nextOpen] = near;
                        nextFar[nextOpen] = far;
                        nextOpen++;
                    }
                }
            }
            for (int r = 0; r < open; r++) {
                if (!taken[r]) {
                    int length = runLength[r];
                    int[] picks = picks(length);
                    for (int pick : picks) {
                        int code = runs[r][pick];
                        int at = code / 16;
                        int near = (code % 16) / SurfacePage.MAX_LAYERS;
                        int far = code % SurfacePage.MAX_LAYERS;
                        int cx = east ? px * 16 + 15 : px * 16 + at;
                        int cz = east ? pz * 16 + at : pz * 16 + 15;
                        int cfx = cx + Dir.dx(toward);
                        int cfz = cz + Dir.dz(toward);
                        if (n == a.length) {
                            a = Arrays.copyOf(a, n * 2);
                            b = Arrays.copyOf(b, n * 2);
                            ab = Arrays.copyOf(ab, n * 2);
                            ba = Arrays.copyOf(ba, n * 2);
                        }
                        a[n] = grid.node(cx, cz, near);
                        b[n] = grid.node(cfx, cfz, far);
                        ab[n] = grid.link(cx, cz, near, toward) == far
                                ? GridAStar.step(
                                        grid.anySurface(cx, cz, near),
                                        grid.anySurface(cfx, cfz, far),
                                        toward,
                                        (grid.anyBase(cfx, cfz) - grid.anyBase(cx, cz)) * 16)
                                : NONE;
                        ba[n] = grid.link(cfx, cfz, far, back) == near
                                ? GridAStar.step(
                                        grid.anySurface(cfx, cfz, far),
                                        grid.anySurface(cx, cz, near),
                                        back,
                                        (grid.anyBase(cx, cz) - grid.anyBase(cfx, cfz)) * 16)
                                : NONE;
                        n++;
                    }
                }
            }
            runs = nextRuns;
            runLength = nextLength;
            runNear = nextNear;
            runFar = nextFar;
            open = nextOpen;
        }
        return new Border(Arrays.copyOf(a, n), Arrays.copyOf(b, n), Arrays.copyOf(ab, n), Arrays.copyOf(ba, n));
    }

    /**
     * Portals stand this many crossings apart along an entrance, and at both its ends: on the proving ground this
     * keeps paths within 5 % of full A* and a crossing under 10 % of its expansions (spec §1.6 D row 48).
     */
    static final int SPACING = 5;

    /** The crossings of an entrance of {@code length} that become portals: every {@link #SPACING}th and the last. */
    private static int[] picks(int length) {
        int[] picks = new int[length / SPACING + 2];
        int n = 0;
        for (int i = 0; i < length; i += SPACING) {
            picks[n++] = i;
        }
        if (picks[n - 1] != length - 1) {
            picks[n++] = length - 1;
        }
        return Arrays.copyOf(picks, n);
    }

    /** Whether the surface at ({@code x}, {@code z}, {@code layer}) and the next along {@code along} link both ways. */
    private static boolean joined(SurfaceGrid grid, int x, int z, int layer, int nextLayer, int along) {
        return grid.link(x, z, layer, along) == nextLayer
                && grid.link(x + Dir.dx(along), z + Dir.dz(along), nextLayer, Dir.opposite(along)) == layer;
    }

    /**
     * Page {@code p}'s abstract nodes from its four borders, with their costs and crossings; the costs are {@code
     * same}'s when the page did not change and its nodes are the same. For a summary page, Dijkstra is never run:
     * kept pairs reuse the frozen basis cost, new-node pairs get {@link #NONE}, and a changed node set records {@code p}
     * in {@code wanted}.
     */
    private static Node node(
            SurfaceGrid grid,
            Border[] east,
            Border[] south,
            int p,
            Dijkstra dijkstra,
            @Nullable Node same,
            IntArrayList wanted) {
        int px = p % grid.pagesX();
        int pz = p / grid.pagesX();
        int[] nodes = new int[16];
        int n = 0;
        Border[] near = {east[p], south[p]};
        for (Border border : near) {
            for (int node : border.a) {
                nodes = append(nodes, n++, node);
            }
        }
        Border west = px > 0 ? east[p - 1] : EMPTY_BORDER;
        Border north = pz > 0 ? south[p - grid.pagesX()] : EMPTY_BORDER;
        for (Border border : new Border[] {west, north}) {
            for (int node : border.b) {
                nodes = append(nodes, n++, node);
            }
        }
        Arrays.sort(nodes, 0, n);
        int distinct = 0;
        for (int i = 0; i < n; i++) {
            if (distinct == 0 || nodes[distinct - 1] != nodes[i]) {
                nodes[distinct++] = nodes[i];
            }
        }
        nodes = Arrays.copyOf(nodes, distinct);
        int k = nodes.length;
        double[] cost;
        boolean costKept = false;
        PageSummary summary = grid.summary(p);
        if (summary != null) {
            int[] basisNodes = summary.portalNodes();
            double[] basisCost = summary.portalCost();
            if (Arrays.equals(basisNodes, nodes)) {
                cost = basisCost;
            } else {
                cost = remapBasisCost(basisNodes, basisCost, nodes);
                wanted.add(p);
            }
        } else if (same != null && Arrays.equals(same.nodes, nodes)) {
            cost = same.cost;
            costKept = true;
        } else {
            cost = new double[k * k];
            for (int i = 0; i < k; i++) {
                dijkstra.from(grid, px, pz, nodes[i]);
                for (int j = 0; j < k; j++) {
                    cost[i * k + j] = dijkstra.distance(grid, nodes[j]);
                }
            }
        }
        int[] crossCount = new int[k];
        int[][] partner = new int[k][];
        double[][] partnerCost = new double[k][];
        for (int i = 0; i < k; i++) {
            partner[i] = new int[2];
            partnerCost[i] = new double[2];
        }
        for (Border border : near) {
            for (int i = 0; i < border.a.length; i++) {
                if (border.ab[i] < NONE) {
                    int at = Arrays.binarySearch(nodes, border.a[i]);
                    addPartner(partner, partnerCost, crossCount, at, border.b[i], border.ab[i]);
                }
            }
        }
        for (Border border : new Border[] {west, north}) {
            for (int i = 0; i < border.b.length; i++) {
                if (border.ba[i] < NONE) {
                    int at = Arrays.binarySearch(nodes, border.b[i]);
                    addPartner(partner, partnerCost, crossCount, at, border.a[i], border.ba[i]);
                }
            }
        }
        int[] crossStart = new int[k + 1];
        for (int i = 0; i < k; i++) {
            crossStart[i + 1] = crossStart[i] + crossCount[i];
        }
        int[] crossNode = new int[crossStart[k]];
        double[] crossCost = new double[crossStart[k]];
        for (int i = 0; i < k; i++) {
            System.arraycopy(partner[i], 0, crossNode, crossStart[i], crossCount[i]);
            System.arraycopy(partnerCost[i], 0, crossCost, crossStart[i], crossCount[i]);
        }
        if (same != null
                && costKept
                && Arrays.equals(same.crossStart, crossStart)
                && Arrays.equals(same.crossNode, crossNode)
                && Arrays.equals(same.crossCost, crossCost)) {
            return same; // as it was: nothing built on it needs a second look
        }
        return new Node(nodes, cost, crossStart, crossNode, crossCost);
    }

    private static double[] remapBasisCost(int[] basisNodes, double[] basisCost, int[] nodes) {
        int k = nodes.length;
        int bk = basisNodes.length;
        int[] basisIndex = new int[k];
        for (int i = 0; i < k; i++) {
            basisIndex[i] = Arrays.binarySearch(basisNodes, nodes[i]);
        }
        double[] cost = new double[k * k];
        for (int i = 0; i < k; i++) {
            int bi = basisIndex[i];
            for (int j = 0; j < k; j++) {
                if (i == j) {
                    cost[i * k + j] = 0;
                } else {
                    int bj = basisIndex[j];
                    cost[i * k + j] = bi >= 0 && bj >= 0 ? basisCost[bi * bk + bj] : NONE;
                }
            }
        }
        return cost;
    }

    private static void addPartner(
            int[][] partner, double[][] partnerCost, int[] count, int at, int node, double cost) {
        if (count[at] == partner[at].length) {
            partner[at] = Arrays.copyOf(partner[at], count[at] * 2);
            partnerCost[at] = Arrays.copyOf(partnerCost[at], count[at] * 2);
        }
        partner[at][count[at]] = node;
        partnerCost[at][count[at]] = cost;
        count[at]++;
    }

    private static int[] append(int[] values, int at, int value) {
        int[] grown = at == values.length ? Arrays.copyOf(values, at * 2) : values;
        grown[at] = value;
        return grown;
    }

    /**
     * Dijkstra over one page's own links, by slot {@code column * 4 + layer}: from one surface forward, or, for a
     * goal, backward from several. Ties pop the lower slot first. Reused: one per thread.
     */
    static final class Dijkstra {
        private final double[] dist = new double[SLOTS];
        private final int[] heap = new int[SLOTS];
        private final int[] heapAt = new int[SLOTS];
        private final int[] touched = new int[SLOTS];
        private int touchedCount;
        private int heapSize;
        private int pageX;
        private int pageZ;
        private int limitX;
        private int limitZ;
        private int popped;

        Dijkstra() {
            Arrays.fill(dist, NONE);
            Arrays.fill(heapAt, -1);
        }

        /** The costs from grid node {@code from} to every surface of its page, inside the page. */
        void from(SurfaceGrid grid, int pageX, int pageZ, int from) {
            start(pageX, pageZ);
            relax(slot(grid, from), 0);
            run(grid, false);
        }

        /** The costs from every surface of page ({@code pageX}, {@code pageZ}) to the nearest of {@code goals}. */
        void to(SurfaceGrid grid, int pageX, int pageZ, int[] goals) {
            start(pageX, pageZ);
            for (int goal : goals) {
                relax(slot(grid, goal), 0);
            }
            run(grid, true);
        }

        /** The cost found to (or from) grid node {@code node}, which must be in the page; {@link #NONE} if none. */
        double distance(SurfaceGrid grid, int node) {
            return dist[slot(grid, node)];
        }

        private int slot(SurfaceGrid grid, int node) {
            return SurfacePage.column(grid.nodeX(node) & 15, grid.nodeZ(node) & 15) * SurfacePage.MAX_LAYERS
                    + SurfaceGrid.nodeLayer(node);
        }

        /** Surfaces settled by the last run, counted as expansions. */
        int popped() {
            return popped;
        }

        private void start(int pageX, int pageZ) {
            this.pageX = pageX;
            this.pageZ = pageZ;
            popped = 0;
            for (int i = 0; i < touchedCount; i++) {
                dist[touched[i]] = NONE;
                heapAt[touched[i]] = -1;
            }
            touchedCount = 0;
            heapSize = 0;
        }

        private void run(SurfaceGrid grid, boolean backward) {
            SurfacePage page = grid.page(pageX, pageZ);
            limitX = Math.min(VoxelSlice.SIDE, grid.sizeX() - pageX * VoxelSlice.SIDE);
            limitZ = Math.min(VoxelSlice.SIDE, grid.sizeZ() - pageZ * VoxelSlice.SIDE);
            while (heapSize > 0) {
                int s = pop();
                popped++;
                int column = s / SurfacePage.MAX_LAYERS;
                int layer = s % SurfacePage.MAX_LAYERS;
                int x = column / 16;
                int z = column % 16;
                int here = page.surface(column, layer);
                for (int dir = 0; dir < Dir.COUNT; dir++) {
                    int nx = x + Dir.dx(dir);
                    int nz = z + Dir.dz(dir);
                    if (nx < 0 || nz < 0 || nx >= limitX || nz >= limitZ) {
                        continue; // outside the page, or past the match's edge
                    }
                    int nc = SurfacePage.column(nx, nz);
                    if (!backward) {
                        int nl = page.target(column, layer, dir);
                        if (nl >= 0) {
                            relax(
                                    nc * SurfacePage.MAX_LAYERS + nl,
                                    dist[s] + GridAStar.step(here, page.surface(nc, nl), dir));
                        }
                    } else {
                        int into = Dir.opposite(dir);
                        for (int nl = 0; nl < page.count(nc); nl++) {
                            if (page.target(nc, nl, into) == layer) {
                                relax(
                                        nc * SurfacePage.MAX_LAYERS + nl,
                                        dist[s] + GridAStar.step(page.surface(nc, nl), here, into));
                            }
                        }
                    }
                }
            }
        }

        private void relax(int s, double d) {
            if (d >= dist[s]) {
                return;
            }
            if (dist[s] == NONE) {
                touched[touchedCount++] = s;
            }
            dist[s] = d;
            if (heapAt[s] < 0) {
                heap[heapSize] = s;
                heapAt[s] = heapSize;
                up(heapSize++);
            } else {
                up(heapAt[s]);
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
                int parent = (i - 1) >>> 1;
                if (!less(s, heap[parent])) {
                    break;
                }
                heap[i] = heap[parent];
                heapAt[heap[i]] = i;
                i = parent;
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
}
