package dev.strategos.core.sim.nav;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * M13 T16b: a paced grid spreads the rebuilding of its portals and clusters over ticks in a fixed order, searches
 * meanwhile treat what waits as absent and still return valid paths, and the settled graph equals a full rebuild's.
 */
class PacedGridTest {
    private static final int PAGES = 16;
    private static final int SIZE = PAGES * VoxelSlice.SIDE;
    private static final SurfaceGrid.Pacing PACING = new SurfaceGrid.Pacing(2, 1, 64);

    /** Six pages in six different clusters, each given a wall with a gap. */
    private static final int[][] BURST = {{1, 1}, {5, 1}, {9, 1}, {1, 5}, {5, 9}, {13, 13}};

    @Test
    void aBurstIsRebuiltOverTheTicksItsBudgetAllows() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SurfaceGrid grid = full(world, PACING);
        assertThat(grid.backlog())
                .as("the first, bulk publication is built at once")
                .isZero();

        grid = grid.publishAll(wall(world, BURST));
        int pendingPages = grid.portals().pendingCount();
        int dirtyClusters = grid.clusters().dirtyCount();
        assertThat(pendingPages).isGreaterThanOrEqualTo(BURST.length * 3);
        assertThat(dirtyClusters).isGreaterThanOrEqualTo(BURST.length);

        int ticks = 0;
        int rebuiltTotal = 0;
        while (grid.backlog() > 0) {
            SurfaceGrid before = grid;
            grid = grid.settle();
            ticks++;
            assertThat(before.portals().pendingCount() - grid.portals().pendingCount())
                    .as("tick %d portal pages", ticks)
                    .isBetween(0, PACING.portalPages() + before.portals().pendingCount() / SurfaceGrid.Pacing.DRAIN);
            int rebuilt = rebuiltClusters(before, grid);
            rebuiltTotal += rebuilt;
            assertThat(rebuilt)
                    .as("tick %d clusters", ticks)
                    .isLessThanOrEqualTo(
                            PACING.clusters() + before.clusters().waitingCount() / SurfaceGrid.Pacing.DRAIN);
            assertThat(ticks).isLessThan(500);
        }
        assertThat(ticks).as("a burst takes more than one tick").isGreaterThan(1);
        assertThat(rebuiltTotal).as("clusters rebuilt over the backlog").isGreaterThanOrEqualTo(BURST.length);
        assertThat(grid.settle()).as("nothing left: the same grid").isSameAs(grid);
        assertSameAsFullRebuild(grid);
    }

    @Test
    void theSameBurstSettlesInTheSameOrder() {
        assertThat(trace()).isEqualTo(trace()).isNotEmpty();
    }

    @Test
    void searchesDuringTheBacklogReturnValidPathsAndTheSettledGridFindsTheSameCost() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SurfaceGrid paced = full(world, PACING);
        SurfaceGrid immediate = full(world, null);
        List<SurfacePage> burst = wall(world, BURST);
        paced = paced.publishAll(burst);
        immediate = immediate.publishAll(burst);
        assertThat(immediate.backlog()).as("an unpaced grid rebuilds at once").isZero();

        int[][] trips = {{2, 2, 220, 40}, {10, 20, 140, 220}, {230, 230, 20, 20}, {8, 90, 8, 150}};
        int checked = 0;
        for (int tick = 0; tick < 500; tick++) {
            for (int[] trip : trips) {
                if (assertValidOrAbsent(paced, trip)) {
                    checked++;
                }
            }
            if (paced.backlog() == 0) {
                break;
            }
            paced = paced.settle();
        }
        assertThat(checked).as("paths were found while it waited").isPositive();
        assertThat(paced.backlog()).isZero();
        for (int[] trip : trips) {
            assertThat(cost(paced, trip)).isEqualTo(cost(immediate, trip));
        }
    }

    @Test
    void aPublicationOverTheBulkLimitIsBuiltAtOnceWithWhatWaited() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SurfaceGrid grid = full(world, PACING).publishAll(wall(world, BURST));
        assertThat(grid.backlog()).isPositive();
        grid = grid.publishAll(all(world));
        assertThat(grid.backlog()).isZero();
        assertSameAsFullRebuild(grid);
    }

    @Test
    void evictingAPageWhoseNodesWaitFreezesTheSettledNodes() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SurfaceGrid grid = full(world, PACING).publishAll(wall(world, new int[][] {{5, 5}}));
        int page = 5 * PAGES + 5;
        assertThat(grid.portals().pending(page)).isTrue();
        SurfaceGrid evicted = grid.evict(new int[] {page});
        assertThat(evicted.portals().pending(page)).isFalse();
        SurfaceGrid settled = evicted;
        while (settled.backlog() > 0) {
            settled = settled.settle();
        }
        assertThat(settled.summary(page)).isNotNull();
        assertThat(settled.summary(page).portalNodes())
                .isEqualTo(settled.portals().page(page).nodes);
    }

    @Test
    void anUnpacedGridNeverWaitsAndSettlesToItself() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SurfaceGrid grid = full(world, null).publishAll(wall(world, BURST));
        assertThat(grid.backlog()).isZero();
        assertThat(grid.settle()).isSameAs(grid);
        SurfaceGrid arena =
                SurfaceGrid.empty(SIZE, SIZE, MobilityClass.INFANTRY).publishAll(wall(world, BURST));
        assertThat(arena.clusters()).isNull();
        assertThat(arena.backlog()).isZero();
        assertThat(arena.settle()).isSameAs(arena);
    }

    /**
     * The rule under a sustained inflow (SurfaceGrid.Pacing): 12 pages a tick for 160 ticks against a base share of 8
     * keeps the queue near 8 * (12 - 8) = 32 pages (bound 64), serves it first come first served, no page waits more
     * than 16 ticks, and once the inflow stops the queue empties within 8 * ln(64) ~ 33 ticks (bound 48).
     */
    @Test
    void aSustainedInflowKeepsTheQueueBoundedAndServedOldestFirst() {
        SurfaceGrid.Pacing pacing = new SurfaceGrid.Pacing(8, 1, 64);
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SurfaceGrid grid = full(world, pacing);
        int[] joined = new int[PAGES * PAGES];
        java.util.Arrays.fill(joined, -1);
        int inflow = 12;
        int maxPending = 0;
        int maxAge = 0;
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        for (int tick = 0; tick < 160; tick++) {
            SurfaceGrid before = grid;
            grid = grid.settle(true);
            checkOldestFirst(before, grid, joined);
            forgetSettled(grid, joined);
            List<SurfacePage> pages = new ArrayList<>();
            for (int k = 0; k < inflow; k++) {
                int p = (tick * inflow + k) % (PAGES * PAGES);
                int visit = (tick * inflow + k) / (PAGES * PAGES);
                int x0 = (p % PAGES) * VoxelSlice.SIDE;
                int z0 = (p / PAGES) * VoxelSlice.SIDE;
                world.fill(x0 + 1 + visit, 1, z0 + 2, x0 + 1 + visit, 2, z0 + 2, VoxelFixtures.SOLID);
                PageCoord coord = new PageCoord(p % PAGES, p / PAGES);
                pages.add(builder.build(world.slice(coord), NavOverlay.EMPTY, coord));
            }
            grid = grid.publishAll(pages);
            java.util.BitSet pending = grid.portals().pendingPages();
            for (int p = 0; p < joined.length; p++) {
                if (pending != null && pending.get(p)) {
                    joined[p] = joined[p] < 0 ? tick : joined[p];
                    maxAge = Math.max(maxAge, tick - joined[p]);
                }
            }
            maxPending = Math.max(maxPending, grid.portals().pendingCount());
        }
        assertThat(maxPending).as("the queue under sustained inflow").isLessThanOrEqualTo(64);
        assertThat(maxAge).as("ticks a page waited").isLessThanOrEqualTo(16);
        int drain = 0;
        while (grid.backlog() > 0) {
            SurfaceGrid before = grid;
            grid = grid.settle(true);
            checkOldestFirst(before, grid, joined);
            forgetSettled(grid, joined);
            assertThat(++drain).as("ticks to empty after the inflow stops").isLessThanOrEqualTo(48);
        }
        assertSameAsFullRebuild(grid);
    }

    private static void forgetSettled(SurfaceGrid grid, int[] joined) {
        java.util.BitSet pending = grid.portals().pendingPages();
        for (int p = 0; p < joined.length; p++) {
            if (pending == null || !pending.get(p)) {
                joined[p] = -1;
            }
        }
    }

    /** Whatever one settle redid joined the queue no later than whatever it left waiting. */
    private static void checkOldestFirst(SurfaceGrid before, SurfaceGrid after, int[] joined) {
        java.util.BitSet was = before.portals().pendingPages();
        java.util.BitSet is = after.portals().pendingPages();
        if (was == null) {
            return;
        }
        int newestSettled = -1;
        int oldestLeft = Integer.MAX_VALUE;
        for (int p = was.nextSetBit(0); p >= 0; p = was.nextSetBit(p + 1)) {
            if (is != null && is.get(p)) {
                oldestLeft = Math.min(oldestLeft, joined[p]);
            } else {
                newestSettled = Math.max(newestSettled, joined[p]);
            }
        }
        assertThat(newestSettled)
                .as("a settled page joined no later than one left waiting")
                .isLessThanOrEqualTo(oldestLeft);
    }

    /**
     * Seeded random publications (walls built and removed, edge pages and interior ones, 1 to 10 pages a tick) with
     * random settles between them, some without clusters: whenever the backlog is empty, and at the end, the paced
     * grid's portals and clusters equal a full rebuild's, and so does an unpaced grid fed the same publications (the
     * incremental path every arena takes, `same`-node reuse included).
     */
    @Test
    void randomPublicationsAndSettlesAlwaysEndEqualToAFullRebuild() {
        for (long seed = 1; seed <= 6; seed++) {
            java.util.Random random = new java.util.Random(seed);
            VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
            SurfaceGrid paced = full(world, new SurfaceGrid.Pacing(3, 1, 64));
            SurfaceGrid unpaced = full(world, null);
            PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
            int checks = 0;
            for (int step = 0; step < 120; step++) {
                int count = 1 + random.nextInt(10);
                List<SurfacePage> pages = new ArrayList<>();
                java.util.BitSet used = new java.util.BitSet();
                for (int k = 0; k < count; k++) {
                    int px = random.nextInt(4) == 0 ? (random.nextBoolean() ? 0 : PAGES - 1) : random.nextInt(PAGES);
                    int pz = random.nextInt(4) == 0 ? (random.nextBoolean() ? 0 : PAGES - 1) : random.nextInt(PAGES);
                    if (used.get(pz * PAGES + px)) {
                        continue;
                    }
                    used.set(pz * PAGES + px);
                    int x0 = px * VoxelSlice.SIDE + random.nextInt(14);
                    int z0 = pz * VoxelSlice.SIDE + random.nextInt(8);
                    short block = random.nextInt(3) == 0 ? BlockClass.AIR : VoxelFixtures.SOLID;
                    world.fill(x0, 1, z0, x0, 4, z0 + 1 + random.nextInt(7), block);
                    PageCoord coord = new PageCoord(px, pz);
                    pages.add(builder.build(world.slice(coord), NavOverlay.EMPTY, coord));
                }
                for (int settles = random.nextInt(3); settles > 0; settles--) {
                    paced = paced.settle(random.nextInt(3) != 0);
                }
                paced = paced.publishAll(pages);
                unpaced = unpaced.publishAll(pages);
                if (random.nextInt(8) == 0) {
                    while (paced.backlog() > 0) {
                        paced = paced.settle(true);
                    }
                    assertSameAsFullRebuild(paced, unpaced);
                    checks++;
                }
            }
            while (paced.backlog() > 0) {
                paced = paced.settle(true);
            }
            assertSameAsFullRebuild(paced, unpaced);
            assertThat(checks).as("seed %d mid-run checks", seed).isPositive();
        }
    }

    /** M13 T16c: a tick's share is one stage (nodes or clusters) of one grid; the stages alternate. */
    private static SurfaceGrid settleStaged(SurfaceGrid grid, long tick) {
        return grid.settleStage((tick & 1) == 1);
    }

    @Test
    void randomPublicationsAndStagedSettlesAlwaysEndEqualToAFullRebuild() {
        for (MobilityClass mobility : new MobilityClass[] {MobilityClass.INFANTRY, MobilityClass.LARGE}) {
            for (long seed = 1; seed <= 4; seed++) {
                java.util.Random random = new java.util.Random(seed);
                VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
                SurfaceGrid paced = full(world, new SurfaceGrid.Pacing(3, 1, 64), mobility);
                PageBuilder builder = new PageBuilder(mobility);
                long tick = 0;
                for (int step = 0; step < 100; step++) {
                    List<SurfacePage> pages = new ArrayList<>();
                    java.util.BitSet used = new java.util.BitSet();
                    for (int k = 1 + random.nextInt(6); k > 0; k--) {
                        int px = random.nextInt(PAGES);
                        int pz = random.nextInt(PAGES);
                        if (used.get(pz * PAGES + px)) {
                            continue;
                        }
                        used.set(pz * PAGES + px);
                        int x0 = px * VoxelSlice.SIDE + random.nextInt(14);
                        int z0 = pz * VoxelSlice.SIDE + random.nextInt(8);
                        short block = random.nextInt(3) == 0 ? BlockClass.AIR : VoxelFixtures.SOLID;
                        world.fill(x0, 1, z0, x0, 4, z0 + 1 + random.nextInt(7), block);
                        PageCoord coord = new PageCoord(px, pz);
                        pages.add(builder.build(world.slice(coord), NavOverlay.EMPTY, coord));
                    }
                    for (int settles = random.nextInt(3); settles > 0; settles--) {
                        paced = settleStaged(paced, tick++);
                    }
                    paced = paced.publishAll(pages);
                }
                int drain = 0;
                while (paced.backlog() > 0) {
                    paced = settleStaged(paced, tick++);
                    assertThat(++drain)
                            .as("%s seed %d: ticks to empty", mobility, seed)
                            .isLessThan(2_000);
                }
                assertSameAsFullRebuild(paced);
            }
        }
    }

    @Test
    void aSustainedInflowOnAlternatingStagesKeepsTheQueuesBounded() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SurfaceGrid grid = full(world, new SurfaceGrid.Pacing(8, 1, 64));
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        int inflow = 4;
        int most = 0;
        long tick = 0;
        for (; tick < 200; tick++) {
            grid = settleStaged(grid, tick);
            List<SurfacePage> pages = new ArrayList<>();
            for (int k = 0; k < inflow; k++) {
                int p = (int) ((tick * inflow + k) % (PAGES * PAGES));
                int visit = (int) ((tick * inflow + k) / (PAGES * PAGES));
                int x0 = (p % PAGES) * VoxelSlice.SIDE;
                int z0 = (p / PAGES) * VoxelSlice.SIDE;
                world.fill(x0 + 1 + visit % 12, 1, z0 + 2, x0 + 1 + visit % 12, 2, z0 + 2, VoxelFixtures.SOLID);
                PageCoord coord = new PageCoord(p % PAGES, p / PAGES);
                pages.add(builder.build(world.slice(coord), NavOverlay.EMPTY, coord));
            }
            grid = grid.publishAll(pages);
            most = Math.max(most, grid.backlog());
        }
        assertThat(most)
                .as("the backlog under sustained inflow, in pages and clusters")
                .isLessThanOrEqualTo(96);
        int drain = 0;
        while (grid.backlog() > 0) {
            grid = settleStaged(grid, tick++);
            assertThat(++drain).as("ticks to empty after the inflow stops").isLessThanOrEqualTo(48);
        }
        assertSameAsFullRebuild(grid);
    }

    @Test
    void aClusterStepWithNothingRebuildableReturnsTheSameGraphAtOnce() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SurfaceGrid grid = full(world, PACING).publishAll(wall(world, BURST));
        Clusters clusters = grid.clusters();
        assertThat(clusters.waitingCount()).as("clusters wait").isPositive();
        assertThat(grid.portals().hasPending())
                .as("every dirty cluster holds a pending page")
                .isTrue();
        assertThat(clusters.settle(grid, grid.portals(), 4, false)).isSameAs(clusters);
    }

    /** Per tick of the backlog: what was still waiting and which clusters were rebuilt, as text. */
    private static List<String> trace() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SurfaceGrid grid = full(world, PACING).publishAll(wall(world, BURST));
        List<String> trace = new ArrayList<>();
        while (grid.backlog() > 0 && trace.size() < 500) {
            SurfaceGrid before = grid;
            grid = grid.settle();
            StringBuilder line = new StringBuilder();
            line.append(grid.portals().pendingCount())
                    .append('/')
                    .append(grid.clusters().dirtyCount())
                    .append(':');
            for (int c = 0; c < grid.clusters().count(); c++) {
                if (grid.clusters().cluster(c) != before.clusters().cluster(c)) {
                    line.append(' ').append(c);
                }
            }
            trace.add(line.toString());
        }
        return trace;
    }

    private static int rebuiltClusters(SurfaceGrid before, SurfaceGrid after) {
        int n = 0;
        for (int c = 0; c < after.clusters().count(); c++) {
            if (after.clusters().cluster(c) != before.clusters().cluster(c)) {
                n++;
            }
        }
        return n;
    }

    /** Whether a path was found; a found path must be continuous, and none may be wrong. */
    private static boolean assertValidOrAbsent(SurfaceGrid grid, int[] trip) {
        int from = grid.node(trip[0], trip[1], 0);
        HierarchicalSearch search = new HierarchicalSearch();
        GridAStar.Result result =
                search.searchClustered(grid, new GridAStar(), from, trip[2], trip[3], grid.reachableFrom(from), 20_000);
        if (result == null) {
            return false;
        }
        assertContinuous(grid, result.nodes(), from, trip[2], trip[3]);
        return true;
    }

    private static void assertContinuous(SurfaceGrid grid, int[] nodes, int from, int goalX, int goalZ) {
        assertThat(nodes).isNotEmpty();
        assertThat(nodes[0]).isEqualTo(from);
        assertThat(grid.nodeX(nodes[nodes.length - 1])).isEqualTo(goalX);
        assertThat(grid.nodeZ(nodes[nodes.length - 1])).isEqualTo(goalZ);
        for (int i = 0; i < nodes.length - 1; i++) {
            int a = nodes[i];
            int b = nodes[i + 1];
            int dx = grid.nodeX(b) - grid.nodeX(a);
            int dz = grid.nodeZ(b) - grid.nodeZ(a);
            int dir = -1;
            for (int d = 0; d < Dir.COUNT; d++) {
                if (Dir.dx(d) == dx && Dir.dz(d) == dz) {
                    dir = d;
                    break;
                }
            }
            assertThat(dir).as("step %d is one cell", i).isNotNegative();
            assertThat(grid.neighbour(grid.nodeX(a), grid.nodeZ(a), SurfaceGrid.nodeLayer(a), dir))
                    .as("link at step %d", i)
                    .isEqualTo(SurfaceGrid.nodeLayer(b));
        }
    }

    private static double cost(SurfaceGrid grid, int[] trip) {
        int from = grid.node(trip[0], trip[1], 0);
        GridAStar.Result result = new HierarchicalSearch()
                .searchClustered(grid, new GridAStar(), from, trip[2], trip[3], grid.reachableFrom(from), 20_000);
        assertThat(result).isNotNull();
        return result.cost();
    }

    private static void assertSameAsFullRebuild(SurfaceGrid grid) {
        assertSameAsFullRebuild(grid, Portals.of(grid));
    }

    /**
     * Both grids against one full rebuild: they hold the same pages, so one rebuild of the first serves as the oracle
     * for both (the rebuild is most of this suite's time, and CI's runner timed {@code :core:test} out on it).
     */
    private static void assertSameAsFullRebuild(SurfaceGrid first, SurfaceGrid second) {
        Portals freshPortals = Portals.of(first);
        assertSameAsFullRebuild(first, freshPortals);
        assertSameAsFullRebuild(second, freshPortals);
    }

    private static void assertSameAsFullRebuild(SurfaceGrid grid, Portals freshPortals) {
        Portals portals = grid.portals();
        for (int p = 0; p < PAGES * PAGES; p++) {
            assertThat(portals.page(p).nodes).as("page %d nodes", p).isEqualTo(freshPortals.page(p).nodes);
            assertThat(portals.page(p).cost).as("page %d cost", p).isEqualTo(freshPortals.page(p).cost);
            assertThat(portals.page(p).crossNode).as("page %d crossings", p).isEqualTo(freshPortals.page(p).crossNode);
        }
        Clusters fresh = Clusters.of(grid, portals);
        Clusters actual = grid.clusters();
        for (int c = 0; c < fresh.count(); c++) {
            assertThat(actual.cluster(c).nodes).as("cluster %d nodes", c).isEqualTo(fresh.cluster(c).nodes);
            assertThat(actual.cluster(c).cost).as("cluster %d cost", c).isEqualTo(fresh.cluster(c).cost);
            assertThat(actual.cluster(c).crossNode)
                    .as("cluster %d crossings", c)
                    .isEqualTo(fresh.cluster(c).crossNode);
            assertThat(actual.cluster(c).crossCost)
                    .as("cluster %d crossing costs", c)
                    .isEqualTo(fresh.cluster(c).crossCost);
        }
    }

    private static SurfaceGrid full(VoxelWorld world, SurfaceGrid.Pacing pacing) {
        return full(world, pacing, MobilityClass.INFANTRY);
    }

    private static SurfaceGrid full(VoxelWorld world, SurfaceGrid.Pacing pacing, MobilityClass mobility) {
        return SurfaceGrid.empty(SIZE, SIZE, mobility, true, pacing).publishAll(all(world, mobility));
    }

    private static List<SurfacePage> all(VoxelWorld world) {
        return all(world, MobilityClass.INFANTRY);
    }

    private static List<SurfacePage> all(VoxelWorld world, MobilityClass mobility) {
        PageBuilder builder = new PageBuilder(mobility);
        List<SurfacePage> pages = new ArrayList<>(PAGES * PAGES);
        for (int pz = 0; pz < PAGES; pz++) {
            for (int px = 0; px < PAGES; px++) {
                PageCoord coord = new PageCoord(px, pz);
                pages.add(builder.build(world.slice(coord), NavOverlay.EMPTY, coord));
            }
        }
        return pages;
    }

    /** Puts a wall with a gap across each of {@code at}'s pages in {@code world} and returns those pages. */
    private static List<SurfacePage> wall(VoxelWorld world, int[][] at) {
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        List<SurfacePage> pages = new ArrayList<>();
        for (int[] page : at) {
            int x0 = page[0] * VoxelSlice.SIDE;
            int z0 = page[1] * VoxelSlice.SIDE;
            world.fill(x0 + 7, 1, z0, x0 + 7, 4, z0 + 11, VoxelFixtures.SOLID);
            PageCoord coord = new PageCoord(page[0], page[1]);
            pages.add(builder.build(world.slice(coord), NavOverlay.EMPTY, coord));
        }
        return pages;
    }
}
