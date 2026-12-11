package dev.strategos.core.sim.nav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import dev.strategos.core.port.JobScratch;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.PageWanted;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * M13 T6 (slice B): coarse stretches across {@link PageSummary} pages in {@link HierarchicalSearch}, {@link
 * ClusterSearch}, {@link PathJob}, and {@link dev.strategos.core.sim.nav.PathService}.
 */
final class CoarseStretchTest {
    private static final int PAGES = 12;
    private static final int SIZE = PAGES * VoxelSlice.SIDE; // 192
    private static final double EPSILON = 1e-9;

    @Test
    void crossingSummaryBandProducesEntryWaypointsAndExactCoarseStretch() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        SurfaceGrid full = buildClusteredGrid(world, PAGES, PAGES);
        // Evict a vertical band across the middle: px = 5 and px = 6 for every pz.
        int[] band = new int[2 * PAGES];
        int bi = 0;
        for (int pz = 0; pz < PAGES; pz++) {
            band[bi++] = pz * PAGES + 5;
            band[bi++] = pz * PAGES + 6;
        }
        SurfaceGrid withBand = full.evict(band);

        int from = full.node(8, 5 * 16 + 8, 0); // page (0, 5)
        double gx = 11 * 16 + 8.5; // page (11, 5)
        double gz = 5 * 16 + 8.5;
        PathRequest req = new PathRequest(1, 1, 0, from, 8.5, 5 * 16 + 8.5, gx, gz, 20_000, 0, false);

        PathResult result = new PathJob(withBand, req).run(new JobScratch());
        assertThat(result.status()).isEqualTo(PathStatus.OK);
        CoarseStretch stretch = result.coarse();
        assertThat(stretch).isNotNull();

        List<CoarseStretch.Point> points = stretch.points();
        assertThat(points.size()).isGreaterThanOrEqualTo(4);

        // First point (entry) is on a resident page right before the band; last point (exit) is on a resident page
        // beyond the band.
        CoarseStretch.Point entry = points.getFirst();
        CoarseStretch.Point exit = points.getLast();
        int entryPx = withBand.nodeX(entry.node()) >> 4;
        int entryPz = withBand.nodeZ(entry.node()) >> 4;
        int exitPx = withBand.nodeX(exit.node()) >> 4;
        int exitPz = withBand.nodeZ(exit.node()) >> 4;
        assertThat(withBand.resident(entryPx, entryPz)).isTrue();
        assertThat(entryPx).isEqualTo(4);
        assertThat(withBand.resident(exitPx, exitPz)).isTrue();
        assertThat(exitPx).isEqualTo(7);

        // Waypoints end at the entry point (no waypoints inside or beyond the band).
        PathStore.Waypoints wp = result.waypoints();
        assertThat(wp.count()).isGreaterThan(0);
        assertThat(wp.x(wp.count() - 1)).isEqualTo(entry.x());
        assertThat(wp.z(wp.count() - 1)).isEqualTo(entry.z());
        for (int k = 0; k < wp.count(); k++) {
            int px = (int) Math.floor(wp.x(k)) >> 4;
            int pz = (int) Math.floor(wp.z(k)) >> 4;
            assertThat(withBand.resident(px, pz)).isTrue();
        }

        // stretch.pages() contains the distinct non-resident pages crossed, in order of travel.
        int[] crossedPages = stretch.pages();
        assertThat(crossedPages).hasSize(2);
        assertThat(crossedPages[0] % PAGES).isEqualTo(5);
        assertThat(crossedPages[1] % PAGES).isEqualTo(6);
        for (int k = 1; k < points.size() - 1; k++) {
            int p = (withBand.nodeZ(points.get(k).node()) >> 4) * PAGES
                    + (withBand.nodeX(points.get(k).node()) >> 4);
            assertThat(withBand.resident(p % PAGES, p / PAGES)).isFalse();
            assertThat(crossedPages).contains(p);
        }

        // Leg costs sum to the abstract chain's cost between entry and exit on the full grid.
        double stretchSum = Arrays.stream(stretch.legCosts()).sum();
        double expectedSum = abstractCostBetween(withBand, entry.node(), exit.node(), points);
        assertThat(stretchSum).isCloseTo(expectedSum, within(EPSILON));

        // Also cross-check against HierarchicalSearch's own abstract chain directly.
        HierarchicalSearch direct = new HierarchicalSearch();
        GridAStar.Result raw = direct.search(
                withBand, new GridAStar(), from, 11 * 16 + 8, 5 * 16 + 8, withBand.reachableFrom(from), 20_000);
        assertThat(raw).isNotNull();
        assertThat(direct.lastCoarse()).isEqualTo(stretch);
        int[] chain = direct.lastChain();
        int chainLen = direct.lastChainLength();
        double chainStretchCost = 0;
        boolean inStretch = false;
        for (int i = 1; i < chainLen && chain[i] >= 0; i++) {
            if (chain[i] == entry.node()) {
                inStretch = true;
                continue;
            }
            if (inStretch) {
                chainStretchCost += abstractEdgeCost(withBand, chain[i - 1], chain[i]);
                if (chain[i] == exit.node()) {
                    break;
                }
            }
        }
        assertThat(stretchSum).isCloseTo(chainStretchCost, within(EPSILON));
    }

    @Test
    void multipleNonResidentBandsTakeOnlyFirstRunAndClusteredLevel2Works() {
        // 20 x 4 clustered grid (>= CLUSTER_PAGES = 16) with two separate summary bands: px=4 and px=12.
        int pagesX = 20;
        int pagesZ = 4;
        VoxelWorld world = VoxelFixtures.flat(pagesX * 16, pagesZ * 16, 16, 1);
        SurfaceGrid full = buildClusteredGrid(world, pagesX, pagesZ);
        int[] bands = new int[2 * pagesZ];
        for (int pz = 0; pz < pagesZ; pz++) {
            bands[pz] = pz * pagesX + 4;
            bands[pagesZ + pz] = pz * pagesX + 12;
        }
        SurfaceGrid withBands = full.evict(bands);

        int from = full.node(8, 24, 0);
        PathRequest req = new PathRequest(2, 1, 0, from, 8.5, 24.5, 19 * 16 + 8.5, 24.5, 20_000, 0, false);
        PathResult result = new PathJob(withBands, req).run(new JobScratch());

        assertThat(result.status()).isEqualTo(PathStatus.OK);
        CoarseStretch stretch = result.coarse();
        assertThat(stretch).isNotNull();
        // Only the FIRST run (px = 4) becomes the stretch; exit lies on px = 5 (resident).
        for (int p : stretch.pages()) {
            assertThat(p % pagesX).isEqualTo(4);
        }
        assertThat(withBandPageX(withBands, stretch.points().getLast().node())).isEqualTo(5);
    }

    @Test
    void stretchPointsCarryFrozenAbsoluteFloorY() {
        // 6 x 2 clustered grid where summary pages (2, 0) and (3, 0) have different band bases and raised terrain.
        int pagesX = 6;
        int pagesZ = 2;
        int sizeX = pagesX * 16;
        int sizeZ = pagesZ * 16;
        VoxelWorld world = new VoxelWorld(sizeX, 80, sizeZ);
        // Base ground at world y = 30 -> surface floor = 30. Raise px = 3 to y = 31 (1-block step).
        world.fill(0, 0, 0, sizeX - 1, 29, sizeZ - 1, VoxelFixtures.SOLID);
        world.fill(3 * 16, 30, 0, 4 * 16 - 1, 30, sizeZ - 1, VoxelFixtures.SOLID);
        world.fill(4 * 16, 30, 0, sizeX - 1, 30, sizeZ - 1, VoxelFixtures.SOLID);

        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        List<SurfacePage> built = new ArrayList<>();
        for (int pz = 0; pz < pagesZ; pz++) {
            for (int px = 0; px < pagesX; px++) {
                PageCoord coord = new PageCoord(px, pz);
                int base = (px == 2) ? 10 : (px == 3) ? 20 : 0;
                built.add(buildWithBase(world, coord, base, builder));
            }
        }
        SurfaceGrid full =
                SurfaceGrid.empty(sizeX, sizeZ, MobilityClass.INFANTRY, true).publishAll(built);
        SurfaceGrid withBand = full.evict(new int[] {2, pagesX + 2, 3, pagesX + 3});

        int from = full.node(8, 8, 0);
        PathRequest req = new PathRequest(3, 1, 0, from, 8.5, 8.5, 5 * 16 + 8.5, 8.5, 20_000, 0, false);
        PathResult result = new PathJob(withBand, req).run(new JobScratch());

        assertThat(result.status()).isEqualTo(PathStatus.OK);
        CoarseStretch stretch = result.coarse();
        assertThat(stretch).isNotNull();
        for (CoarseStretch.Point pt : stretch.points()) {
            // Frozen absFloor on full grid equals the point's absFloor (16 * 30 = 480 on px <= 2, 16 * 31 = 496 on px
            // >= 3).
            assertThat(pt.absFloor()).isEqualTo(full.absFloor(pt.node()));
            int px = withBand.nodeX(pt.node()) >> 4;
            int expectedY = px >= 3 ? 31 * 16 : 30 * 16;
            assertThat(pt.absFloor()).isEqualTo(expectedY);
            assertThat(pt.x()).isEqualTo(withBand.nodeX(pt.node()) + 0.5);
            assertThat(pt.z()).isEqualTo(withBand.nodeZ(pt.node()) + 0.5);
        }
    }

    @Test
    void goalOnSummaryPageConnectsWhenReachableAndFailsWhenUnreachable() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        // Wall off page (8, 5) on all four sides inside its borders so its interior component is isolated.
        int wx0 = 8 * 16 + 2;
        int wz0 = 5 * 16 + 2;
        world.fill(wx0, 1, wz0, wx0 + 11, 4, wz0 + 11, VoxelFixtures.SOLID);
        // Also seal a moat of walls on (9, 5) entirely at its outer edge so (9, 5) has no crossing from anywhere.
        world.fill(9 * 16, 1, 5 * 16, 9 * 16, 4, 5 * 16 + 15, VoxelFixtures.SOLID);
        world.fill(9 * 16 + 15, 1, 5 * 16, 9 * 16 + 15, 4, 5 * 16 + 15, VoxelFixtures.SOLID);
        world.fill(9 * 16, 1, 5 * 16, 9 * 16 + 15, 4, 5 * 16, VoxelFixtures.SOLID);
        world.fill(9 * 16, 1, 5 * 16 + 15, 9 * 16 + 15, 4, 5 * 16 + 15, VoxelFixtures.SOLID);

        SurfaceGrid full = buildClusteredGrid(world, PAGES, PAGES);
        int reachableGoalPage = 5 * PAGES + 6;
        int isolatedGoalPage = 5 * PAGES + 9;
        SurfaceGrid evicted = full.evict(new int[] {5 * PAGES + 5, reachableGoalPage, isolatedGoalPage});

        int from = full.node(8, 5 * 16 + 8, 0);

        // Reachable summary goal page (6, 5): OK, waypoints end at entry on (4, 5), stretch ends on portal of (6, 5).
        PathRequest reachableReq =
                new PathRequest(4, 1, 0, from, 8.5, 5 * 16 + 8.5, 6 * 16 + 8.5, 5 * 16 + 8.5, 20_000, 0, false);
        PathResult ok = new PathJob(evicted, reachableReq).run(new JobScratch());
        assertThat(ok.status()).isEqualTo(PathStatus.OK);
        assertThat(ok.coarse()).isNotNull();
        CoarseStretch stretch = ok.coarse();
        int lastNode = stretch.points().getLast().node();
        int lastPage = (evicted.nodeZ(lastNode) >> 4) * PAGES + (evicted.nodeX(lastNode) >> 4);
        assertThat(lastPage).isEqualTo(reachableGoalPage);
        assertThat(evicted.portals().page(reachableGoalPage).indexOf(lastNode)).isGreaterThanOrEqualTo(0);
        assertThat(stretch.pages()).containsExactly(5 * PAGES + 5, reachableGoalPage);

        // Unreachable summary goal page (9, 5): NO_PATH, no stretch.
        PathRequest isolatedReq =
                new PathRequest(5, 1, 0, from, 8.5, 5 * 16 + 8.5, 9 * 16 + 8.5, 5 * 16 + 8.5, 20_000, 0, false);
        PathResult blocked = new PathJob(evicted, isolatedReq).run(new JobScratch());
        assertThat(blocked.status()).isEqualTo(PathStatus.NO_PATH);
        assertThat(blocked.coarse()).isNull();

        // Unclustered grid keeps early NO_PATH on non-resident goal.
        SurfaceGrid unclustered = world.grid().evict(new int[] {5 * PAGES + 6});
        PathResult unclusteredGoal = new PathJob(
                        unclustered,
                        new PathRequest(6, 1, 0, from, 8.5, 5 * 16 + 8.5, 6 * 16 + 8.5, 5 * 16 + 8.5, 20_000, 0, false))
                .run(new JobScratch());
        assertThat(unclusteredGoal.status()).isEqualTo(PathStatus.NO_PATH);
        assertThat(unclusteredGoal.coarse()).isNull();
    }

    @Test
    void pathServiceDeliveryAcrossSummaryBandMarchesAbstractlyAndArrives() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        int cap = 64;
        MatchRules rules = MatchRules.DEFAULTS
                .withPlay(new PlayRules(Victory.NONE, false, true, false))
                .withResidentPages(cap);
        MatchBounds bounds = new MatchBounds(SIZE, SIZE, 0, 16, 1.0, ChunkMask.full(PAGES, PAGES));
        SimHarness h = SimHarness.builder().bounds(bounds).rules(rules).build();
        h.publishAll(world);
        // Ticks 1..5 evict pages 0..79 (rows 0..5 and part of row 6); rows 7..11 (and px=8..11 on row 6) stay
        // resident.
        h.runTicks(5);

        // Publish row pz=7..11 on px=0..11? Actually row 6 px=8..11 is resident, row 7..11 is resident,
        // and let's re-publish (2, 2) and (3, 2) as a resident pocket on the far side of summary row 5 / 6!
        // Specifically: publish (0, 0), (1, 0), (2, 0) at tick 6 -> residentCount exceeds cap -> evicts from 80..82,
        // while (0..11, 7..11) are resident. Spawn unit on (0, 0), order to (6, 0) or (11, 11)!
        // Let's keep it clean: re-publish (0, 0) and (8, 0) (both > 4 pages apart across summary px=1..7 on row 0).
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        h.publish(TerrainPage.build(new PageCoord(0, 0), world.slice(new PageCoord(0, 0)), builder));
        h.publish(TerrainPage.build(new PageCoord(11, 0), world.slice(new PageCoord(11, 0)), builder));
        h.step(); // tick 6: (0, 0) and (11, 0) resident; (1..10, 0) and (0..11, 1..5) are SUMMARY!

        int[] unit = h.spawn(new FactionSlot(0), new Vec2d(8.5, 8.5), 1, 0);
        int wantedBefore = h.events(PageWanted.class).size();
        // Move from resident (0, 0) to resident (11, 0) across summary band (1..10, 0): T10 delivers the stretch as a
        // path, and the unit crosses it abstractly instead of being refused (M13 section 1.6 row 11 no longer applies).
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(unit), new Vec2d(11 * 16 + 8.5, 8.5)));
        h.runTicks(rules.pathK() + 2);

        assertThat(h.queries().pathStats().noPath()).isZero();
        assertThat(h.queries().unit(unit[0]).state()).isEqualTo(UnitState.WALKING);
        assertThat(h.runUntil(() -> h.queries().unit(unit[0]).state() == UnitState.IDLE, 3_000))
                .as("the unit arrives")
                .isTrue();
        UnitView arrived = h.queries().unit(unit[0]);
        assertThat(Math.hypot(arrived.x() - (11 * 16 + 8.5), arrived.z() - 8.5)).isLessThan(2);
        List<PageWanted> wanted = h.events(PageWanted.class);
        assertThat(wanted.subList(wantedBefore, wanted.size()))
                .as("no page was needed, only the follow wants of the march across the band (T11)")
                .allMatch(PageWanted::follow);
    }

    @Test
    void allResidentGridProducesNullCoarseAndIdenticalPath() {
        VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        world.fill(90, 1, 16, 90, 4, 150, VoxelFixtures.SOLID);
        SurfaceGrid unclustered = world.grid();
        SurfaceGrid clustered = buildClusteredGrid(world, PAGES, PAGES);

        int from = unclustered.node(8, 40, 0);
        PathRequest req = new PathRequest(6, 1, 0, from, 8.5, 40.5, 11 * 16 + 8.5, 40.5, 20_000, 0, false);

        PathResult arenaResult = new PathJob(unclustered, req).run(new JobScratch());
        PathResult clusteredResult = new PathJob(clustered, req).run(new JobScratch());

        assertThat(arenaResult.status()).isEqualTo(PathStatus.OK);
        assertThat(arenaResult.coarse()).isNull();
        assertThat(clusteredResult.status()).isEqualTo(PathStatus.OK);
        assertThat(clusteredResult.coarse()).isNull();
        assertThat(clusteredResult.waypoints()).isEqualTo(arenaResult.waypoints());

        // Compare raw grid nodes and cost on the unclustered grid against level 1 directly.
        GridAStar.Result jobRaw = new PathJob(unclustered, req).search(new JobScratch(), PathJob.CLUSTER_PAGES);
        GridAStar.Result l1Raw = new HierarchicalSearch()
                .search(unclustered, new GridAStar(), from, 11 * 16 + 8, 40, unclustered.reachableFrom(from), 20_000);
        assertThat(l1Raw).isNotNull();
        assertThat(jobRaw.nodes()).isEqualTo(l1Raw.nodes());
        assertThat(jobRaw.cost()).isCloseTo(l1Raw.cost(), within(EPSILON));
    }

    private static int withBandPageX(SurfaceGrid grid, int node) {
        return grid.nodeX(node) >> 4;
    }

    private static SurfaceGrid buildClusteredGrid(VoxelWorld world, int pagesX, int pagesZ) {
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        List<SurfacePage> pages = new ArrayList<>(pagesX * pagesZ);
        for (int pz = 0; pz < pagesZ; pz++) {
            for (int px = 0; px < pagesX; px++) {
                PageCoord coord = new PageCoord(px, pz);
                pages.add(builder.build(world.slice(coord), NavOverlay.EMPTY, coord));
            }
        }
        return SurfaceGrid.empty(pagesX * VoxelSlice.SIDE, pagesZ * VoxelSlice.SIDE, MobilityClass.INFANTRY, true)
                .publishAll(pages);
    }

    private static SurfacePage buildWithBase(VoxelWorld world, PageCoord coord, int base, PageBuilder builder) {
        int height = 60;
        short[] voxels = new short[VoxelSlice.SIDE * VoxelSlice.SIDE * height];
        Arrays.fill(voxels, BlockClass.AIR);
        for (int x = 0; x < VoxelSlice.SIDE; x++) {
            for (int z = 0; z < VoxelSlice.SIDE; z++) {
                for (int y = 0; y < height; y++) {
                    voxels[VoxelSlice.index(x, y, z, height)] =
                            world.get(coord.x() * 16 + x, y + base, coord.z() * 16 + z);
                }
            }
        }
        VoxelSlice slice = new VoxelSlice(height, base, voxels, SliceMaterials.none());
        return builder.build(slice, NavOverlay.EMPTY, coord);
    }

    private static double abstractEdgeCost(SurfaceGrid grid, int u, int v) {
        Portals portals = grid.portals();
        int pu = (grid.nodeZ(u) >> 4) * grid.pagesX() + (grid.nodeX(u) >> 4);
        int pv = (grid.nodeZ(v) >> 4) * grid.pagesX() + (grid.nodeX(v) >> 4);
        Portals.Node nu = portals.page(pu);
        int iu = nu.indexOf(u);
        if (pu == pv) {
            return nu.cost[iu * nu.nodes.length + nu.indexOf(v)];
        }
        for (int e = nu.crossStart[iu]; e < nu.crossStart[iu + 1]; e++) {
            if (nu.crossNode[e] == v) {
                return nu.crossCost[e];
            }
        }
        return Portals.NONE;
    }

    private static double abstractCostBetween(SurfaceGrid grid, int entry, int exit, List<CoarseStretch.Point> points) {
        double sum = 0;
        for (int i = 1; i < points.size(); i++) {
            sum += abstractEdgeCost(
                    grid, points.get(i - 1).node(), points.get(i).node());
        }
        assertThat(points.getFirst().node()).isEqualTo(entry);
        assertThat(points.getLast().node()).isEqualTo(exit);
        return sum;
    }
}
