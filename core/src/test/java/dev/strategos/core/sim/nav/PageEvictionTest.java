package dev.strategos.core.sim.nav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.port.JobScratch;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * M13 T5.1: {@link SurfaceGrid} eviction, summaries, restore {@link SurfaceGrid#install}, and {@link
 * SurfaceGrid#wanted()}.
 */
class PageEvictionTest {
    private static final int PAGES_X = 4;
    private static final int PAGES_Z = 4;
    private static final int SIZE = PAGES_X * VoxelSlice.SIDE;

    @Test
    void evictingThenUpdatingResidentNeighbourMatchesNeverEvicting() {
        TerrainSetup setup = variedTerrain();
        SurfaceGrid baseline = setup.grid;
        int evictedIdx = pageIndex(1, 1);

        // Evict page (1, 1) — Components and Portals stay the exact same objects.
        SurfaceGrid evicted = baseline.evict(new int[] {evictedIdx});
        assertThat(evicted.components()).isSameAs(baseline.components());
        assertThat(evicted.portals()).isSameAs(baseline.portals());
        assertThat(evicted.version()).isEqualTo(baseline.version());
        assertThat(evicted.wanted()).isEmpty();
        assertThat(evicted.bytes()).isLessThan(baseline.bytes());

        // Publish a changed version of resident neighbour (2, 1): a wall partially blocking its interior,
        // without changing the shared border's portals on (1, 1).
        setup.world.fill(36, 51, 20, 36, 56, 27, VoxelFixtures.SOLID);
        PageCoord neighbourCoord = new PageCoord(2, 1);
        SurfacePage changedNeighbour = buildWithBase(setup.world, neighbourCoord, 100, setup.builder);

        SurfaceGrid expectedAfterNeighbour = baseline.publish(changedNeighbour);
        SurfaceGrid actualAfterNeighbour = evicted.publish(changedNeighbour);

        assertThat(actualAfterNeighbour.wanted()).isEmpty();
        assertComponentsEqual(actualAfterNeighbour, expectedAfterNeighbour);
        assertPortalsEqual(actualAfterNeighbour, expectedAfterNeighbour, false);

        // Also update the neighbour across the band-offset edge: (1, 0) has base 100 while (1, 1) has base 150.
        // Raise ground slightly in (1, 0)'s interior so its portals stay the same.
        setup.world.fill(20, 51, 5, 22, 53, 7, VoxelFixtures.SOLID);
        PageCoord northCoord = new PageCoord(1, 0);
        SurfacePage changedNorth = buildWithBase(setup.world, northCoord, 100, setup.builder);

        SurfaceGrid expectedAfterNorth = expectedAfterNeighbour.publish(changedNorth);
        SurfaceGrid actualAfterNorth = actualAfterNeighbour.publish(changedNorth);

        assertThat(actualAfterNorth.wanted()).isEmpty();
        assertComponentsEqual(actualAfterNorth, expectedAfterNorth);
        assertPortalsEqual(actualAfterNorth, expectedAfterNorth, false);

        // Republishing the evicted page (1, 1) restores full equality everywhere.
        SurfacePage restoredPage = baseline.page(1, 1);
        SurfaceGrid expectedRestored = expectedAfterNorth.publish(restoredPage);
        SurfaceGrid actualRestored = actualAfterNorth.publish(restoredPage);

        assertThat(actualRestored.resident(1, 1)).isTrue();
        assertThat(actualRestored.wanted()).isEmpty();
        assertComponentsEqual(actualRestored, expectedRestored);
        assertPortalsEqual(actualRestored, expectedRestored, true);
        assertThat(actualRestored.bytes()).isEqualTo(expectedRestored.bytes());
    }

    @Test
    void nonResidentAccessorsAndSearchesRefuseEvictedPageWhileResidentPathsStayUnchanged() {
        VoxelWorld world = VoxelFixtures.flat(64, 64, 16, 1);
        SurfaceGrid full = world.grid();
        int evictedPage = pageIndex(1, 1);
        SurfaceGrid evicted = full.evict(new int[] {evictedPage});

        assertThat(evicted.resident(1, 1)).isFalse();
        assertThat(evicted.resident(0, 0)).isTrue();
        assertThat(evicted.count(20, 20)).isZero();
        assertThatThrownBy(() -> evicted.page(1, 1)).isInstanceOf(IllegalStateException.class);

        // Public neighbour returns -1 into and out of the evicted page.
        assertThat(evicted.neighbour(15, 20, 0, Dir.E)).isEqualTo(-1);
        assertThat(evicted.neighbour(20, 20, 0, Dir.E)).isEqualTo(-1);
        assertThat(evicted.neighbour(16, 20, 0, Dir.W)).isEqualTo(-1);
        assertThat(evicted.neighbour(32, 20, 0, Dir.W)).isEqualTo(-1);

        // GridAStar and HierarchicalSearch to a target inside the evicted page find no path.
        GridAStar flat = new GridAStar();
        HierarchicalSearch hierarchical = new HierarchicalSearch();
        int start = full.node(2, 2, 0);
        GridAStar.Result flatIntoEvicted = flat.search(evicted, start, 20, 20, 20_000);
        assertThat(flatIntoEvicted.status()).isEqualTo(PathStatus.NO_PATH);

        GridAStar.Result hierIntoEvicted =
                hierarchical.search(evicted, flat, start, 20, 20, evicted.reachableFrom(start), 20_000);
        assertThat(hierIntoEvicted).isNull();

        // A path between resident pages that never enters the evicted page is unchanged.
        int residentStart = full.node(2, 2, 0);
        GridAStar.Result expectedFlat = flat.search(full, residentStart, 60, 2, 20_000);
        GridAStar.Result actualFlat = flat.search(evicted, residentStart, 60, 2, 20_000);
        assertThat(actualFlat.status()).isEqualTo(expectedFlat.status());
        assertThat(actualFlat.nodes()).isEqualTo(expectedFlat.nodes());
        assertThat(actualFlat.cost()).isEqualTo(expectedFlat.cost());

        GridAStar.Result expectedHier =
                hierarchical.search(full, flat, residentStart, 60, 2, full.reachableFrom(residentStart), 20_000);
        GridAStar.Result actualHier =
                hierarchical.search(evicted, flat, residentStart, 60, 2, evicted.reachableFrom(residentStart), 20_000);
        assertThat(actualHier).isNotNull();
        assertThat(expectedHier).isNotNull();
        assertThat(actualHier.status()).isEqualTo(expectedHier.status());
        assertThat(actualHier.nodes()).isEqualTo(expectedHier.nodes());
        assertThat(actualHier.cost()).isEqualTo(expectedHier.cost());
    }

    @Test
    void neighbourChangeAlteringEvictedNodeSetKeepsBasisCostsGivesNewNodesNoInPageEdgeAndWantsPage() {
        VoxelWorld world = new VoxelWorld(64, 24, 64);
        world.fill(0, 0, 0, 63, 1, 63, VoxelFixtures.SOLID);
        // Page (1, 1) has an upper bridge at y = 5 along x = 31, z = 20..24, connected inside (1, 1) via steps so a
        // Dijkstra would have found finite costs between the upper bridge and ground portals if it had run.
        world.fill(24, 5, 20, 31, 5, 24, VoxelFixtures.SOLID);
        world.fill(23, 4, 21, 23, 4, 23, VoxelFixtures.SOLID);
        world.fill(22, 3, 21, 22, 3, 23, VoxelFixtures.SOLID);
        world.fill(21, 2, 21, 21, 2, 23, VoxelFixtures.SOLID);

        SurfaceGrid baseline = world.grid();
        int evictedIdx = pageIndex(1, 1);
        Portals.Node basis = baseline.portals().page(evictedIdx);
        SurfaceGrid evicted = baseline.evict(new int[] {evictedIdx});

        // Now build a matching upper bridge on resident neighbour (2, 1) at x = 32, z = 20..24 so new portals appear.
        world.fill(32, 5, 20, 35, 5, 24, VoxelFixtures.SOLID);
        PageCoord neighbourCoord = new PageCoord(2, 1);
        SurfacePage changedNeighbour = new PageBuilder(MobilityClass.INFANTRY)
                .build(world.slice(neighbourCoord), NavOverlay.EMPTY, neighbourCoord);

        SurfaceGrid updated = evicted.publish(changedNeighbour);

        assertThat(updated.wanted()).containsExactly(evictedIdx);
        Portals.Node after = updated.portals().page(evictedIdx);
        assertThat(after.nodes.length).isGreaterThan(basis.nodes.length);

        int newBridgeNode = updated.node(31, 20, 0);
        assertThat(after.indexOf(newBridgeNode)).isNotNegative();
        assertThat(Arrays.binarySearch(basis.nodes, newBridgeNode)).isNegative();

        int k = after.nodes.length;
        int bk = basis.nodes.length;
        for (int i = 0; i < k; i++) {
            int bi = Arrays.binarySearch(basis.nodes, after.nodes[i]);
            for (int j = 0; j < k; j++) {
                int bj = Arrays.binarySearch(basis.nodes, after.nodes[j]);
                double actualCost = after.cost[i * k + j];
                if (i == j) {
                    assertThat(actualCost).isZero();
                } else if (bi >= 0 && bj >= 0) {
                    assertThat(actualCost)
                            .as("kept pair (%d, %d) preserves basis cost", i, j)
                            .isEqualTo(basis.cost[bi * bk + bj]);
                } else {
                    assertThat(actualCost)
                            .as("new node pair (%d, %d) has no in-page edge (Dijkstra never ran)", i, j)
                            .isEqualTo(Portals.NONE);
                }
            }
        }

        // Publishing an unrelated page leaves wanted() empty because (1, 1) was not re-evaluated.
        SurfaceGrid afterUnrelated = updated.publish(baseline.page(0, 0));
        assertThat(afterUnrelated.wanted()).isEmpty();

        // Reverting (2, 1) restores the exact basis node set, so wanted() is empty and basis cost returns.
        SurfaceGrid reverted = afterUnrelated.publish(baseline.page(2, 1));
        assertThat(reverted.wanted()).isEmpty();
        assertThat(reverted.portals().page(evictedIdx).nodes).isEqualTo(basis.nodes);
        assertThat(reverted.portals().page(evictedIdx).cost).isEqualTo(basis.cost);
    }

    @Test
    void installSummariesThenRepublishingResidentPagesEqualsLiveEvictedGrid() {
        TerrainSetup setup = variedTerrain();
        SurfaceGrid full = setup.grid;
        int evictedA = pageIndex(1, 1);
        int evictedB = pageIndex(2, 2);
        SurfaceGrid liveEvicted = full.evict(new int[] {evictedA, evictedB});

        List<PageSummary> summaries = List.of(
                PageSummary.decode(PageSummary.of(full, evictedA).encode()),
                PageSummary.decode(PageSummary.of(full, evictedB).encode()));
        List<SurfacePage> residentPages = new ArrayList<>();
        for (int pz = 0; pz < PAGES_Z; pz++) {
            for (int px = 0; px < PAGES_X; px++) {
                int idx = pageIndex(px, pz);
                if (idx != evictedA && idx != evictedB) {
                    residentPages.add(full.page(px, pz));
                }
            }
        }

        // Order 1: install summaries first, then publish resident pages.
        SurfaceGrid restored = SurfaceGrid.empty(SIZE, SIZE, MobilityClass.INFANTRY)
                .install(summaries)
                .publishAll(residentPages);
        assertThat(restored.wanted()).isEmpty();
        assertThat(restored.resident(1, 1)).isFalse();
        assertThat(restored.resident(2, 2)).isFalse();
        assertComponentsEqual(restored, liveEvicted);
        assertPortalsEqual(restored, liveEvicted, true);

        // Order 2: publish resident pages first, then install summaries.
        SurfaceGrid restoredReverse = SurfaceGrid.empty(SIZE, SIZE, MobilityClass.INFANTRY)
                .publishAll(residentPages)
                .install(summaries);
        assertThat(restoredReverse.wanted()).isEmpty();
        assertComponentsEqual(restoredReverse, liveEvicted);
        assertPortalsEqual(restoredReverse, liveEvicted, true);
    }

    @Test
    void adjacentEvictionAndPartialBorderPageMatchNeverEvictingAndRestore() {
        int size = 56; // not a multiple of 16 -> partial boundary pages have non-null Local.labels
        VoxelWorld world = new VoxelWorld(64, 16, 64);
        world.fill(0, 0, 0, 63, 1, 63, VoxelFixtures.SOLID);
        world.fill(40, 2, 40, 50, 3, 50, VoxelFixtures.SOLID);
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        SurfaceGrid baseline = SurfaceGrid.empty(size, size, MobilityClass.INFANTRY);
        List<SurfacePage> pages = new ArrayList<>();
        for (int pz = 0; pz < baseline.pagesZ(); pz++) {
            for (int px = 0; px < baseline.pagesX(); px++) {
                PageCoord coord = new PageCoord(px, pz);
                pages.add(builder.build(world.slice(coord), NavOverlay.EMPTY, coord));
            }
        }
        baseline = baseline.publishAll(pages);

        // Evict two adjacent pages including partial corner page (3, 3) and (2, 3).
        int p23 = pageIndex(2, 3);
        int p33 = pageIndex(3, 3);
        assertThat(baseline.components().local(p33).labels).isNotNull();
        SurfaceGrid evicted = baseline.evict(new int[] {p23, p33});

        // Update resident neighbour (1, 3) in its interior (does not change portals on (2, 3)).
        world.fill(20, 2, 50, 22, 5, 52, VoxelFixtures.SOLID);
        PageCoord nCoord = new PageCoord(1, 3);
        SurfacePage changed = builder.build(world.slice(nCoord), NavOverlay.EMPTY, nCoord);

        SurfaceGrid expected = baseline.publish(changed);
        SurfaceGrid actual = evicted.publish(changed);
        assertThat(actual.wanted()).isEmpty();
        assertComponentsEqual(actual, expected);
        assertPortalsEqual(actual, expected, false);

        // Install the encoded summaries (preserving non-null Local.labels) and republish resident pages.
        List<PageSummary> summaries = List.of(
                PageSummary.decode(PageSummary.of(baseline, p23).encode()),
                PageSummary.decode(PageSummary.of(baseline, p33).encode()));
        List<SurfacePage> resident = new ArrayList<>();
        for (int pz = 0; pz < actual.pagesZ(); pz++) {
            for (int px = 0; px < actual.pagesX(); px++) {
                if (actual.resident(px, pz)) {
                    resident.add(actual.page(px, pz));
                }
            }
        }
        SurfaceGrid restored = SurfaceGrid.empty(size, size, MobilityClass.INFANTRY)
                .install(summaries)
                .publishAll(resident);
        assertThat(restored.wanted()).isEmpty();
        assertComponentsEqual(restored, actual);
        assertPortalsEqual(restored, actual, true);
    }

    @Test
    void hierarchicalSearchCrossingOnlyEvictedPageReturnsNoPathWithoutThrowing() {
        VoxelWorld world = VoxelFixtures.flat(96, 32, 16, 1);
        SurfaceGrid full = world.grid(); // 6 x 2 pages
        int pagesX = full.pagesX();
        SurfaceGrid evicted = full.evict(new int[] {2, pagesX + 2}); // evict entire x=2 column

        int start = full.node(8, 8, 0); // page (0, 0); goal on (5, 0) -> 5 pages >= HIERARCHICAL_PAGES
        GridAStar flat = new GridAStar();
        HierarchicalSearch hierarchical = new HierarchicalSearch();
        assertThat(hierarchical.search(evicted, flat, start, 88, 8, evicted.reachableFrom(start), 20_000))
                .isNull();

        PathResult result = new PathJob(evicted, new PathRequest(1, 1, 0, start, 8.5, 8.5, 88.5, 8.5, 20_000, 0, false))
                .run(new JobScratch());
        assertThat(result.status()).isEqualTo(PathStatus.NO_PATH);

        // Diagonal corner across an evicted orthogonal neighbour must also refuse.
        SurfaceGrid cornerEvicted = full.evict(new int[] {1});
        assertThat(cornerEvicted.neighbour(15, 15, 0, Dir.SE)).isEqualTo(-1);
    }

    private static int pageIndex(int px, int pz) {
        return pz * PAGES_X + px;
    }

    private record TerrainSetup(VoxelWorld world, SurfaceGrid grid, PageBuilder builder) {}

    /**
     * 4x4 pages: varied ground, a two-layer bridge, a two-block drop ledge, and a band-base offset between (1, 0) at
     * base 100 and (1, 1) at base 150 over ground 151 blocks up (PageBandTest style).
     */
    private static TerrainSetup variedTerrain() {
        VoxelWorld world = new VoxelWorld(SIZE, 64, SIZE);
        // Base ground at y = 51 (so band base 100 + 51 = 151, matching band base 150 + 1 = 151!).
        world.fill(0, 0, 0, SIZE - 1, 50, SIZE - 1, VoxelFixtures.SOLID);
        // Two-block drop ledge inside (1, 1) and (2, 1)
        world.fill(18, 51, 20, 35, 52, 24, VoxelFixtures.SOLID);
        // Elevated bridge (second layer) spanning across (1, 1) and (2, 1)
        world.fill(20, 55, 18, 35, 55, 19, VoxelFixtures.SOLID);
        // Wall blocking part of (0, 1) -> (1, 1)
        world.fill(10, 51, 16, 15, 55, 20, VoxelFixtures.SOLID);

        SurfaceGrid grid = SurfaceGrid.empty(SIZE, SIZE, MobilityClass.INFANTRY);
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        List<SurfacePage> pages = new ArrayList<>();
        for (int pz = 0; pz < PAGES_Z; pz++) {
            for (int px = 0; px < PAGES_X; px++) {
                PageCoord coord = new PageCoord(px, pz);
                int base = (px == 1 && pz == 1) ? 150 : 100;
                pages.add(buildWithBase(world, coord, base, builder));
            }
        }
        return new TerrainSetup(world, grid.publishAll(pages), builder);
    }

    private static SurfacePage buildWithBase(VoxelWorld world, PageCoord coord, int base, PageBuilder builder) {
        int height = base == 150 ? 20 : 60;
        short[] voxels = new short[VoxelSlice.SIDE * VoxelSlice.SIDE * height];
        Arrays.fill(voxels, BlockClass.AIR);
        int baseDelta = base - 100;
        for (int x = 0; x < VoxelSlice.SIDE; x++) {
            for (int z = 0; z < VoxelSlice.SIDE; z++) {
                for (int y = 0; y < height; y++) {
                    voxels[VoxelSlice.index(x, y, z, height)] =
                            world.get(coord.x() * 16 + x, y + baseDelta, coord.z() * 16 + z);
                }
            }
        }
        VoxelSlice slice = new VoxelSlice(height, base, voxels, SliceMaterials.none());
        return builder.build(slice, NavOverlay.EMPTY, coord);
    }

    private static void assertComponentsEqual(SurfaceGrid actual, SurfaceGrid expected) {
        for (int pz = 0; pz < actual.pagesZ(); pz++) {
            for (int px = 0; px < actual.pagesX(); px++) {
                if (!actual.resident(px, pz)) {
                    continue;
                }
                for (int x = 0; x < VoxelSlice.SIDE; x++) {
                    for (int z = 0; z < VoxelSlice.SIDE; z++) {
                        int lx = px * VoxelSlice.SIDE + x;
                        int lz = pz * VoxelSlice.SIDE + z;
                        int count = actual.count(lx, lz);
                        assertThat(count).isEqualTo(expected.count(lx, lz));
                        for (int layer = 0; layer < count; layer++) {
                            int node = actual.node(lx, lz, layer);
                            int actualComp = actual.component(node);
                            int expectedComp = expected.component(node);
                            assertThat(actualComp)
                                    .as("component of (%d, %d, %d)", lx, lz, layer)
                                    .isEqualTo(expectedComp);
                            assertThat(actual.reachableFrom(node))
                                    .as("reachableFrom(%d, %d, %d)", lx, lz, layer)
                                    .isEqualTo(expected.reachableFrom(node));
                        }
                    }
                }
            }
        }
    }

    private static void assertPortalsEqual(SurfaceGrid actual, SurfaceGrid expected, boolean checkAllPages) {
        Portals ap = actual.portals();
        Portals ep = expected.portals();
        int totalPages = actual.pagesX() * actual.pagesZ();
        for (int p = 0; p < totalPages; p++) {
            int px = p % actual.pagesX();
            int pz = p / actual.pagesX();
            assertBorderEqual(ap.east(p), ep.east(p), "east " + p);
            assertBorderEqual(ap.south(p), ep.south(p), "south " + p);
            if (!checkAllPages && !actual.resident(px, pz)) {
                continue;
            }
            Portals.Node an = ap.page(p);
            Portals.Node en = ep.page(p);
            assertThat(an.nodes).as("page %d nodes", p).isEqualTo(en.nodes);
            assertThat(an.cost).as("page %d cost", p).isEqualTo(en.cost);
            assertThat(an.crossStart).as("page %d crossStart", p).isEqualTo(en.crossStart);
            assertThat(an.crossNode).as("page %d crossNode", p).isEqualTo(en.crossNode);
            assertThat(an.crossCost).as("page %d crossCost", p).isEqualTo(en.crossCost);
        }
    }

    private static void assertBorderEqual(Portals.Border actual, Portals.Border expected, String label) {
        assertThat(actual.a).as("%s a", label).isEqualTo(expected.a);
        assertThat(actual.b).as("%s b", label).isEqualTo(expected.b);
        assertThat(actual.ab).as("%s ab", label).isEqualTo(expected.ab);
        assertThat(actual.ba).as("%s ba", label).isEqualTo(expected.ba);
    }
}
