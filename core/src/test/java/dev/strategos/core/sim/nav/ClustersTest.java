package dev.strategos.core.sim.nav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import dev.strategos.core.port.JobScratch;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * M13 T6: {@link Clusters} entrances, intra-cluster costs, copy-on-write updates and eviction preservation.
 */
class ClustersTest {
    private static final int PAGES_X = 12;
    private static final int PAGES_Z = 12;
    private static final int SIZE = PAGES_X * VoxelSlice.SIDE;
    private static final double EPSILON = 1e-9;

    @Test
    void entrancesKeepOnePerSegmentPerComponentPair() {
        SurfaceGrid grid = walledGrid();
        Clusters clusters = grid.clusters();
        assertThat(clusters).isNotNull();
        Portals portals = grid.portals();

        int cxCount = clusters.clustersX();
        int czCount = clusters.clustersZ();
        assertThat(cxCount).isEqualTo(3);
        assertThat(czCount).isEqualTo(3);

        for (int cz = 0; cz < czCount; cz++) {
            for (int cx = 0; cx < cxCount; cx++) {
                int c = cz * cxCount + cx;
                Clusters.Cluster cluster = clusters.cluster(c);

                int px0 = cx * Clusters.SIDE;
                int px1 = Math.min(px0 + Clusters.SIDE, PAGES_X);
                int pz0 = cz * Clusters.SIDE;
                int pz1 = Math.min(pz0 + Clusters.SIDE, PAGES_Z);

                Set<Integer> expected = new HashSet<>();
                Map<Integer, Map<Integer, Double>> expectedCross = new HashMap<>();

                if (cx > 0) {
                    for (int pz = pz0; pz < pz1; pz++) {
                        Portals.Border west = portals.east(pz * PAGES_X + (px0 - 1));
                        int limit = Math.min(VoxelSlice.SIDE, grid.sizeZ() - pz * VoxelSlice.SIDE);
                        for (int idx : expectedKeptSegmentIndices(grid, west, true, limit)) {
                            int ent = west.b[idx];
                            expected.add(ent);
                            if (west.ba[idx] < Portals.NONE) {
                                expectedCross
                                        .computeIfAbsent(ent, ignored -> new HashMap<>())
                                        .put(west.a[idx], west.ba[idx]);
                            }
                        }
                    }
                }
                if (cx + 1 < cxCount) {
                    int px = px1 - 1;
                    for (int pz = pz0; pz < pz1; pz++) {
                        Portals.Border east = portals.east(pz * PAGES_X + px);
                        int limit = Math.min(VoxelSlice.SIDE, grid.sizeZ() - pz * VoxelSlice.SIDE);
                        for (int idx : expectedKeptSegmentIndices(grid, east, true, limit)) {
                            int ent = east.a[idx];
                            expected.add(ent);
                            if (east.ab[idx] < Portals.NONE) {
                                expectedCross
                                        .computeIfAbsent(ent, ignored -> new HashMap<>())
                                        .put(east.b[idx], east.ab[idx]);
                            }
                        }
                    }
                }
                if (cz > 0) {
                    for (int px = px0; px < px1; px++) {
                        Portals.Border north = portals.south((pz0 - 1) * PAGES_X + px);
                        int limit = Math.min(VoxelSlice.SIDE, grid.sizeX() - px * VoxelSlice.SIDE);
                        for (int idx : expectedKeptSegmentIndices(grid, north, false, limit)) {
                            int ent = north.b[idx];
                            expected.add(ent);
                            if (north.ba[idx] < Portals.NONE) {
                                expectedCross
                                        .computeIfAbsent(ent, ignored -> new HashMap<>())
                                        .put(north.a[idx], north.ba[idx]);
                            }
                        }
                    }
                }
                if (cz + 1 < czCount) {
                    int pz = pz1 - 1;
                    for (int px = px0; px < px1; px++) {
                        Portals.Border south = portals.south(pz * PAGES_X + px);
                        int limit = Math.min(VoxelSlice.SIDE, grid.sizeX() - px * VoxelSlice.SIDE);
                        for (int idx : expectedKeptSegmentIndices(grid, south, false, limit)) {
                            int ent = south.a[idx];
                            expected.add(ent);
                            if (south.ab[idx] < Portals.NONE) {
                                expectedCross
                                        .computeIfAbsent(ent, ignored -> new HashMap<>())
                                        .put(south.b[idx], south.ab[idx]);
                            }
                        }
                    }
                }

                int[] expectedSorted =
                        expected.stream().mapToInt(Integer::intValue).sorted().toArray();
                assertThat(cluster.nodes)
                        .as("cluster (%d, %d) entrances", cx, cz)
                        .isEqualTo(expectedSorted);

                for (int i = 0; i < cluster.nodes.length; i++) {
                    int node = cluster.nodes[i];
                    Map<Integer, Double> actualCross = new HashMap<>();
                    for (int e = cluster.crossStart[i]; e < cluster.crossStart[i + 1]; e++) {
                        actualCross.put(cluster.crossNode[e], cluster.crossCost[e]);
                    }
                    assertThat(actualCross)
                            .as("crossings of entrance %d", node)
                            .isEqualTo(expectedCross.getOrDefault(node, Map.of()));
                }
            }
        }
    }

    @Test
    void straightOpenBorderKeepsOneEntrancePerSegmentPerComponentPair() {
        int pagesX = 8;
        int pagesZ = 4;
        VoxelWorld w = VoxelFixtures.flat(pagesX * 16, pagesZ * 16, 16, 1);
        SurfaceGrid grid = publishAll(w, pagesX, pagesZ);
        Clusters clusters = grid.clusters();
        assertThat(clusters).isNotNull();
        assertThat(clusters.clustersX()).isEqualTo(2);
        assertThat(clusters.clustersZ()).isEqualTo(1);

        // 4 page-border segments between cluster (0, 0) and cluster (1, 0): 1 entrance per segment.
        // Portals.SPACING = 5 places portals at z = 0, 5, 10, 15; closest to middle (7.5) with lower near node id is 5.
        Clusters.Cluster west = clusters.cluster(0);
        Clusters.Cluster east = clusters.cluster(1);
        assertThat(west.nodes).hasSize(4);
        assertThat(east.nodes).hasSize(4);
        for (int pz = 0; pz < pagesZ; pz++) {
            assertThat(west.nodes[pz]).isEqualTo(grid.node(63, pz * 16 + 5, 0));
            assertThat(east.nodes[pz]).isEqualTo(grid.node(64, pz * 16 + 5, 0));
        }
    }

    @Test
    void segmentWithTwoSeparateWalkableRunsInDifferentComponentsKeepsTwoEntrances() {
        int pagesX = 8;
        int pagesZ = 4;
        VoxelWorld w = VoxelFixtures.flat(pagesX * 16, pagesZ * 16, 16, 1);
        // Split the world along z = 7 (chasm with zero surfaces) so z = 0..6 and z = 8..15 are separate
        // components, and seal pz = 1..3 border at x = 64.
        w.fill(0, 0, 7, pagesX * 16 - 1, 15, 7, VoxelFixtures.AIR);
        w.fill(64, 0, 16, 64, 15, pagesZ * 16 - 1, VoxelFixtures.AIR);
        SurfaceGrid grid = publishAll(w, pagesX, pagesZ);
        Clusters clusters = grid.clusters();
        assertThat(clusters).isNotNull();

        Clusters.Cluster west = clusters.cluster(0);
        Clusters.Cluster east = clusters.cluster(1);
        assertThat(west.nodes).hasSize(2);
        assertThat(east.nodes).hasSize(2);
        assertThat(grid.component(west.nodes[0])).isNotEqualTo(grid.component(west.nodes[1]));
        assertThat(grid.component(east.nodes[0])).isNotEqualTo(grid.component(east.nodes[1]));
    }

    @Test
    void intraClusterCostsMatchBruteForceDijkstraOverRestrictedLevel1Graph() {
        SurfaceGrid grid = walledGrid();
        Clusters clusters = grid.clusters();
        assertThat(clusters).isNotNull();
        Portals portals = grid.portals();

        for (int cz = 0; cz < clusters.clustersZ(); cz++) {
            for (int cx = 0; cx < clusters.clustersX(); cx++) {
                int c = cz * clusters.clustersX() + cx;
                Clusters.Cluster cluster = clusters.cluster(c);
                int k = cluster.nodes.length;
                assertThat(k).isGreaterThan(0);

                for (int i = 0; i < k; i++) {
                    Map<Integer, Double> dist = bruteForceClusterDijkstra(grid, portals, clusters, c, cluster.nodes[i]);
                    for (int j = 0; j < k; j++) {
                        double expected = dist.getOrDefault(cluster.nodes[j], Portals.NONE);
                        double actual = cluster.cost[i * k + j];
                        if (expected == Portals.NONE) {
                            assertThat(actual).isEqualTo(Portals.NONE);
                        } else {
                            assertThat(actual).isCloseTo(expected, within(EPSILON));
                        }
                    }
                }
            }
        }
    }

    @Test
    void publishingOnePageUpdatesOnlyClustersWhosePortalsChangedAndMatchesFreshBuild() {
        VoxelWorld world = walledWorld();
        SurfaceGrid grid = buildClustered(world);
        Clusters before = grid.clusters();
        assertThat(before).isNotNull();
        assertThat(before.bytes()).isGreaterThan(0L);

        // Publish an interior page (1, 1) of cluster (0, 0): its 4 neighbours stay inside cluster (0, 0).
        world.fill(20, 1, 20, 26, 4, 26, VoxelFixtures.SOLID);
        PageCoord interior = new PageCoord(1, 1);
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        SurfaceGrid afterInterior = grid.publish(builder.build(world.slice(interior), NavOverlay.EMPTY, interior));
        Clusters updatedInterior = afterInterior.clusters();
        assertThat(updatedInterior).isNotNull();

        assertClusterIdentitiesAndEquality(afterInterior, grid.portals(), before, updatedInterior);

        // Now publish border page (3, 1) on the east edge of cluster (0, 0): neighbour (4, 1) in cluster (1, 0)
        // changes.
        world.fill(58, 1, 18, 62, 4, 26, VoxelFixtures.SOLID);
        PageCoord border = new PageCoord(3, 1);
        SurfaceGrid afterBorder = afterInterior.publish(builder.build(world.slice(border), NavOverlay.EMPTY, border));
        Clusters updatedBorder = afterBorder.clusters();
        assertThat(updatedBorder).isNotNull();

        assertClusterIdentitiesAndEquality(afterBorder, afterInterior.portals(), updatedInterior, updatedBorder);
    }

    @Test
    void evictionKeepsSameClustersObjectWhileArenaHasNone() {
        SurfaceGrid arena = SurfaceGrid.empty(SIZE, SIZE, MobilityClass.INFANTRY);
        assertThat(arena.clusters()).isNull();

        SurfaceGrid clustered = walledGrid();
        Clusters before = clustered.clusters();
        assertThat(before).isNotNull();

        SurfaceGrid evicted = clustered.evict(new int[] {5 * PAGES_X + 5});
        assertThat(evicted.clusters()).isSameAs(before);
        assertThat(evicted.bytes()).isLessThan(clustered.bytes());
    }

    @Test
    void nonResidentSummaryColumnAcrossLongClusteredSearchProducesCoarseStretch() {
        // 20 x 4 pages (320 x 64): start at page (0, 1), goal at page (19, 1) -> 19 >= CLUSTER_PAGES.
        int pagesX = 20;
        int pagesZ = 4;
        VoxelWorld w = VoxelFixtures.flat(pagesX * 16, pagesZ * 16, 16, 1);
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        List<SurfacePage> pages = new ArrayList<>(pagesX * pagesZ);
        for (int pz = 0; pz < pagesZ; pz++) {
            for (int px = 0; px < pagesX; px++) {
                PageCoord coord = new PageCoord(px, pz);
                pages.add(builder.build(w.slice(coord), NavOverlay.EMPTY, coord));
            }
        }
        SurfaceGrid full = SurfaceGrid.empty(pagesX * 16, pagesZ * 16, MobilityClass.INFANTRY, true)
                .publishAll(pages);
        // Evict entire column px = 8 across all z so every route must cross a non-resident summary page.
        int[] victims = new int[pagesZ];
        for (int pz = 0; pz < pagesZ; pz++) {
            victims[pz] = pz * pagesX + 8;
        }
        SurfaceGrid evicted = full.evict(victims);
        assertThat(evicted.clusters()).isSameAs(full.clusters());

        int from = full.node(8, 24, 0);
        PathResult result = new PathJob(
                        evicted,
                        new PathRequest(1, 1, 0, from, 8.5, 24.5, (pagesX - 1) * 16 + 8.5, 24.5, 20_000, 0, false))
                .run(new JobScratch());
        assertThat(result.status()).isEqualTo(PathStatus.OK);
        assertThat(result.coarse()).isNotNull();
        assertThat(result.coarse().pages()).hasSize(1);
        assertThat(result.coarse().pages()[0] % pagesX).isEqualTo(8);

        // Non-resident start still returns NO_PATH with 0 expansions.
        int nonResidentStart = full.node(8 * 16 + 4, 24, 0);
        PathResult startEvicted = new PathJob(
                        evicted,
                        new PathRequest(
                                2,
                                1,
                                0,
                                nonResidentStart,
                                8 * 16 + 4.5,
                                24.5,
                                (pagesX - 1) * 16 + 8.5,
                                24.5,
                                20_000,
                                0,
                                false))
                .run(new JobScratch());
        assertThat(startEvicted.status()).isEqualTo(PathStatus.NO_PATH);
        assertThat(startEvicted.expansions()).isZero();
        assertThat(startEvicted.coarse()).isNull();

        // Reachable goal on a non-resident summary page returns OK with a stretch ending on a portal of that page.
        PathResult goalEvicted = new PathJob(
                        evicted, new PathRequest(3, 1, 0, from, 8.5, 24.5, 8 * 16 + 4.5, 24.5, 20_000, 0, false))
                .run(new JobScratch());
        assertThat(goalEvicted.status()).isEqualTo(PathStatus.OK);
        assertThat(goalEvicted.coarse()).isNotNull();
        int goalEndNode = goalEvicted.coarse().points().getLast().node();
        assertThat(evicted.nodeX(goalEndNode) >> 4).isEqualTo(8);
    }

    @Test
    void partialEdgeClustersAndOneWayDropsAreHandledCleanly() {
        // 5 x 5 pages (80 x 80): 2 x 2 clusters where right/bottom edge clusters are 1 x 4, 4 x 1, and 1 x 1 pages.
        VoxelWorld w = new VoxelWorld(80, 16, 80);
        w.fill(0, 0, 0, 79, 1, 79, VoxelFixtures.SOLID);
        // Raise west cluster (0..63) to height 4 so crossing east into x=64 is a 2-block one-way drop!
        w.fill(0, 2, 0, 63, 3, 79, VoxelFixtures.SOLID);
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        List<SurfacePage> pages = new ArrayList<>(25);
        for (int pz = 0; pz < 5; pz++) {
            for (int px = 0; px < 5; px++) {
                PageCoord coord = new PageCoord(px, pz);
                pages.add(builder.build(w.slice(coord), NavOverlay.EMPTY, coord));
            }
        }
        SurfaceGrid grid =
                SurfaceGrid.empty(80, 80, MobilityClass.INFANTRY, true).publishAll(pages);
        Clusters clusters = grid.clusters();
        assertThat(clusters).isNotNull();
        assertThat(clusters.clustersX()).isEqualTo(2);
        assertThat(clusters.clustersZ()).isEqualTo(2);
        // East cluster (1, 0) receives one-way drops from (0, 0), so it still has entrances for level 2.
        assertThat(clusters.cluster(0 * 2 + 1).nodes).isNotEmpty();

        // Search from west plateau (8, 8) down the drop to (72, 72) with level 2 forced.
        int from = grid.node(8, 8, 0);
        GridAStar.Result res = new PathJob(grid, new PathRequest(1, 1, 0, from, 72.5, 72.5, 20_000, 0, false))
                .search(new JobScratch(), PathJob.HIERARCHICAL_PAGES);
        assertThat(res.status()).isEqualTo(PathStatus.OK);
        assertThat(grid.nodeX(res.nodes()[res.nodes().length - 1])).isEqualTo(72);
        assertThat(grid.nodeZ(res.nodes()[res.nodes().length - 1])).isEqualTo(72);

        // Reverse direction (up the 2-block cliff): pass a reachable set containing the plateau so searchClustered
        // enters the cluster graph (ClusterSearch and unrestricted level 1) rather than returning at goalSurfaces.
        int lowStart = grid.node(72, 72, 0);
        BitSet plateauReachable = grid.reachableFrom(lowStart);
        plateauReachable.or(grid.reachableFrom(from));
        HierarchicalSearch reverseSearch = new HierarchicalSearch();
        GridAStar.Result reverse =
                reverseSearch.searchClustered(grid, new GridAStar(), lowStart, 8, 8, plateauReachable, 20_000);
        assertThat(reverse).isNull();
        assertThat(reverseSearch.lastFailedExpansions()).isGreaterThan(0);
    }

    @Test
    void handComputedOneWayDropEntrancesHaveExpectedLiteralNodeIds() {
        // 8 x 1 pages (128 x 16): cluster 0 = px 0..3, cluster 1 = px 4..7; single segment at x = 63 -> 64.
        VoxelWorld w = new VoxelWorld(128, 16, 16);
        w.fill(0, 0, 0, 127, 1, 15, VoxelFixtures.SOLID); // base height 2
        w.fill(0, 0, 7, 127, 15, 7, VoxelFixtures.AIR); // chasm splitting z = 0..6 and z = 8..15
        w.fill(0, 2, 8, 63, 3, 15, VoxelFixtures.SOLID); // west height 4 -> 2-block one-way drop at x = 63 -> 64
        SurfaceGrid grid = publishAll(w, 8, 1);
        Clusters clusters = grid.clusters();
        assertThat(clusters).isNotNull();

        // Segment middle = 7.5: z = 0..6 keeps z = 6; z = 8..15 keeps z = 8.
        // page 3 (x = 63 -> lx = 15): (3 * 256 + 15 * 16 + z) * 4 -> z = 6: 4056, z = 8: 4064.
        // page 4 (x = 64 -> lx = 0):  (4 * 256 + 0 * 16 + z) * 4  -> z = 6: 4120, z = 8: 4128.
        Clusters.Cluster west = clusters.cluster(0);
        Clusters.Cluster east = clusters.cluster(1);
        assertThat(west.nodes).containsExactly(4056, 4064);
        assertThat(east.nodes).containsExactly(4120, 4128);
        assertThat(west.crossNode).containsExactly(4120, 4128);
        // East has outgoing crossing only at 4120 -> 4056; 4128 has no reverse edge up the drop.
        assertThat(east.crossNode).containsExactly(4056);
    }

    @Test
    void farPageMergingAndSplittingGlobalComponentsLeavesUpdateMatchingFreshBuild() {
        int pagesX = 12;
        int pagesZ = 4;
        VoxelWorld w = VoxelFixtures.flat(pagesX * 16, pagesZ * 16, 16, 1);
        w.fill(0, 1, 7, pagesX * 16 - 1, 4, 7, VoxelFixtures.SOLID);
        SurfaceGrid initial = publishAll(w, pagesX, pagesZ);
        Clusters initialClusters = initial.clusters();
        assertThat(initialClusters).isNotNull();
        assertThat(initial.component(initial.node(8, 2, 0))).isNotEqualTo(initial.component(initial.node(8, 12, 0)));

        // Publish far page (10, 0) in cluster (2, 0) with a gap that merges the two global components.
        w.fill(165, 1, 7, 170, 4, 7, VoxelFixtures.AIR);
        PageCoord farCoord = new PageCoord(10, 0);
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        SurfaceGrid merged = initial.publish(builder.build(w.slice(farCoord), NavOverlay.EMPTY, farCoord));
        assertThat(merged.component(merged.node(8, 2, 0))).isEqualTo(merged.component(merged.node(8, 12, 0)));
        Clusters mergedClusters = merged.clusters();
        assertThat(mergedClusters).isNotNull();
        assertThat(mergedClusters.cluster(0)).isSameAs(initialClusters.cluster(0));
        assertThat(mergedClusters.cluster(1)).isSameAs(initialClusters.cluster(1));
        assertClustersEqual(mergedClusters, Clusters.of(merged, merged.portals()));

        // Publish far page (10, 0) again sealing the gap to split the two global components back.
        w.fill(165, 1, 7, 170, 4, 7, VoxelFixtures.SOLID);
        SurfaceGrid split = merged.publish(builder.build(w.slice(farCoord), NavOverlay.EMPTY, farCoord));
        assertThat(split.component(split.node(8, 2, 0))).isNotEqualTo(split.component(split.node(8, 12, 0)));
        Clusters splitClusters = split.clusters();
        assertThat(splitClusters).isNotNull();
        assertThat(splitClusters.cluster(0)).isSameAs(initialClusters.cluster(0));
        assertThat(splitClusters.cluster(1)).isSameAs(initialClusters.cluster(1));
        assertClustersEqual(splitClusters, Clusters.of(split, split.portals()));
    }

    @Test
    void corridorExcludesOptimumWhenOutsideOneRingAndTakesCorridorForOptimumInside() {
        // 6 x 6 clusters (24 x 24 pages = 384 x 384):
        // - cz = 0 (z = 0..63): z = 0..1 is a dry grass highway, while z = 2..15 at each cluster border has a 30-col
        //   water band (x = 64*k - 15 .. 64*k + 14) and z = 16..63 is blocked by a solid wall at x = 64*k.
        //   Thus ClusterSearch (forced through z = 5) pays ~450 extra across the 5 borders, while level 1 walks z = 0.
        // - cz = 1..5 (z = 64..383): a 128-wide water band at x = 128..255 adds +384 cost so cz = 0 is the true
        //   optimum for crossing from (8, 136) to (376, 136), whereas ClusterSearch picks cz = 2 and its 1-ring
        //   corridor (cz = 1..3) excludes cz = 0.
        SurfaceGrid grid = sixBySixDetourGrid();

        // Request 1: optimum lies in cz = 0 outside the 1-ring corridor around cz = 3.
        int fromDetour = grid.node(8, 200, 0);
        HierarchicalSearch l1 = new HierarchicalSearch();
        GridAStar.Result l1Optimum =
                l1.search(grid, new GridAStar(), fromDetour, 376, 200, grid.reachableFrom(fromDetour), 20_000);
        assertThat(l1Optimum).isNotNull();
        assertThat(l1Optimum.status()).isEqualTo(PathStatus.OK);

        HierarchicalSearch l2Excluded = new HierarchicalSearch();
        GridAStar.Result excludedResult = l2Excluded.searchClustered(
                grid, new GridAStar(), fromDetour, 376, 200, grid.reachableFrom(fromDetour), 20_000);
        assertThat(excludedResult).isNotNull();
        assertThat(excludedResult.status()).isEqualTo(PathStatus.OK);
        assertThat(l2Excluded.lastRoute()).isEqualTo(HierarchicalSearch.Route.CORRIDOR);
        assertThat(excludedResult.cost()).isGreaterThan(l1Optimum.cost() + 50.0);

        // Request 2 (a): CORRIDOR along z = 0 crosses far from the kept z = 5 entrances and gives level-1 optimum.
        int fromTop = grid.node(8, 0, 0);
        GridAStar.Result topOptimum =
                l1.search(grid, new GridAStar(), fromTop, 376, 0, grid.reachableFrom(fromTop), 20_000);
        assertThat(topOptimum).isNotNull();
        assertThat(topOptimum.status()).isEqualTo(PathStatus.OK);

        HierarchicalSearch l2Corridor = new HierarchicalSearch();
        GridAStar.Result corridorResult =
                l2Corridor.searchClustered(grid, new GridAStar(), fromTop, 376, 0, grid.reachableFrom(fromTop), 20_000);
        assertThat(corridorResult).isNotNull();
        assertThat(corridorResult.status()).isEqualTo(PathStatus.OK);
        assertThat(l2Corridor.lastRoute()).isEqualTo(HierarchicalSearch.Route.CORRIDOR);
        assertThat(corridorResult.cost()).isCloseTo(topOptimum.cost(), within(EPSILON));
        // Stage minimums: start/goal page Dijkstras (>=2) + ClusterSearch (>=9) + corridor (>=24) + refinement (>=368).
        assertThat(corridorResult.expansions()).isGreaterThan(2 + 9 + 24 + 368);

        // Request 3 (c): a winding interior in px = 12 across cz = 2..5 (pz = 8..23) exceeds per-page cap = 100
        // during refinement in CORRIDOR and LEGS, forcing UNRESTRICTED to route north through cz = 0.
        int pagesX = 24;
        int pagesZ = 24;
        int size = pagesX * VoxelSlice.SIDE;
        VoxelWorld snakeWorld = VoxelFixtures.flat(size, size, 16, 1);
        for (int k = 1; k <= 5; k++) {
            int bx = k * 64;
            snakeWorld.fill(bx - 15, 0, 1, bx + 14, 15, 1, VoxelFixtures.AIR);
            snakeWorld.fill(bx - 15, 1, 2, bx + 14, 1, 15, VoxelFixtures.WATER);
            snakeWorld.fill(bx, 0, 16, bx, 15, 63, VoxelFixtures.AIR);
        }
        snakeWorld.fill(128, 0, 16, 255, 15, 127, VoxelFixtures.AIR);
        snakeWorld.fill(128, 1, 128, 255, 1, size - 1, VoxelFixtures.WATER);
        for (int pz = 8; pz < 24; pz++) {
            int z0 = pz * 16;
            for (int lx = 2; lx <= 12; lx += 2) {
                int x = 12 * 16 + lx;
                if (((lx / 2) & 1) == 1) {
                    snakeWorld.fill(x, 1, z0, x, 4, z0 + 14, VoxelFixtures.SOLID);
                } else {
                    snakeWorld.fill(x, 1, z0 + 1, x, 4, z0 + 15, VoxelFixtures.SOLID);
                }
            }
        }
        SurfaceGrid blockedCorridor = publishAll(snakeWorld, pagesX, pagesZ);
        int perPageCap = 100;
        GridAStar.Result unresL1 = l1.search(
                blockedCorridor,
                new GridAStar(),
                fromDetour,
                376,
                200,
                blockedCorridor.reachableFrom(fromDetour),
                perPageCap);
        assertThat(unresL1).isNotNull();
        assertThat(unresL1.status()).isEqualTo(PathStatus.OK);

        HierarchicalSearch l2Unrestricted = new HierarchicalSearch();
        GridAStar.Result unrestrictedResult = l2Unrestricted.searchClustered(
                blockedCorridor,
                new GridAStar(),
                fromDetour,
                376,
                200,
                blockedCorridor.reachableFrom(fromDetour),
                perPageCap);
        assertThat(unrestrictedResult).isNotNull();
        assertThat(unrestrictedResult.status()).isEqualTo(PathStatus.OK);
        assertThat(l2Unrestricted.lastRoute()).isEqualTo(HierarchicalSearch.Route.UNRESTRICTED);
        assertThat(unrestrictedResult.cost()).isCloseTo(unresL1.cost(), within(EPSILON));
        // Unrestricted runs on top of level-2 Dijkstras + A* + failed corridor + failed legs.
        assertThat(unrestrictedResult.expansions()).isGreaterThan(unresL1.expansions());
    }

    @Test
    void corridorCapHitFallsBackToLegsWithContinuousStitchedPathAndExpectedCost() {
        // 12 x 6 clusters (48 x 24 pages = 768 x 384): comb-bordered pages give ~31 portals per page (~496 per
        // cluster) while keeping 1 entrance per cluster-border segment. A large east-facing U-trap spanning
        // cx = 1..10, cz = 1..3 holds > 5,000 portals inside the 1-ring corridor of the cz = 0 bypass, so CORRIDOR
        // hits ABSTRACT_CAP (4,000) and LEGS refines the cluster chain around the trap.
        int pagesX = 48;
        int pagesZ = 24;
        int width = pagesX * VoxelSlice.SIDE;
        int height = pagesZ * VoxelSlice.SIDE;
        VoxelWorld w = VoxelFixtures.flat(width, height, 16, 1);
        for (int x = 0; x < width; x++) {
            for (int z = 0; z < height; z++) {
                boolean onPageXEdge = (x & 15) == 0 || (x & 15) == 15;
                boolean onPageZEdge = (z & 15) == 0 || (z & 15) == 15;
                if ((onPageXEdge && (z & 1) == 1 && (z & 15) >= 2 && (z & 15) <= 13)
                        || (onPageZEdge && (x & 1) == 1 && (x & 15) >= 2 && (x & 15) <= 13)) {
                    w.fill(x, 1, z, x, 4, z, VoxelFixtures.SOLID);
                }
            }
        }
        // U-trap opening west: north arm z = 64, east back wall x = 703, south arm z = 255.
        w.fill(64, 1, 64, 703, 4, 64, VoxelFixtures.SOLID);
        w.fill(703, 1, 64, 703, 4, 255, VoxelFixtures.SOLID);
        w.fill(64, 1, 255, 703, 4, 255, VoxelFixtures.SOLID);

        SurfaceGrid grid = publishAll(w, pagesX, pagesZ);
        int from = grid.node(36, 164, 0);
        int goalX = 740;
        int goalZ = 164;
        BitSet reachable = grid.reachableFrom(from);

        HierarchicalSearch l2 = new HierarchicalSearch();
        GridAStar.Result legs = l2.searchClustered(grid, new GridAStar(), from, goalX, goalZ, reachable, 20_000);
        assertThat(legs).isNotNull();
        assertThat(legs.status()).isEqualTo(PathStatus.OK);
        assertThat(l2.lastRoute()).isEqualTo(HierarchicalSearch.Route.LEGS);
        assertContinuousPath(grid, legs.nodes(), from, goalX, goalZ);
        assertThat(legs.cost()).isCloseTo(GridAStarTest.walkedCost(grid, legs.nodes()), within(EPSILON));

        GridAStar.Result level1 =
                new HierarchicalSearch().search(grid, new GridAStar(), from, goalX, goalZ, reachable, 20_000);
        assertThat(level1).isNotNull();
        assertThat(legs.cost()).isGreaterThanOrEqualTo(level1.cost() - EPSILON);
        // Corridor exhausted ABSTRACT_CAP (4,000) before LEGS ran its cluster legs and grid refinements.
        assertThat(legs.expansions()).isGreaterThan(HierarchicalSearch.ABSTRACT_CAP + legs.nodes().length);
    }

    private static SurfaceGrid sixBySixDetourGrid() {
        int pagesX = 24;
        int pagesZ = 24;
        int size = pagesX * VoxelSlice.SIDE;
        VoxelWorld w = VoxelFixtures.flat(size, size, 16, 1);
        for (int k = 1; k <= 5; k++) {
            int bx = k * 64;
            w.fill(bx - 15, 0, 1, bx + 14, 15, 1, VoxelFixtures.AIR);
            w.fill(bx - 15, 1, 2, bx + 14, 1, 15, VoxelFixtures.WATER);
            w.fill(bx, 0, 16, bx, 15, 63, VoxelFixtures.AIR);
        }
        w.fill(128, 0, 16, 255, 15, 127, VoxelFixtures.AIR);
        w.fill(128, 1, 128, 255, 1, size - 1, VoxelFixtures.WATER);
        return publishAll(w, pagesX, pagesZ);
    }

    private static void assertContinuousPath(SurfaceGrid grid, int[] nodes, int from, int goalX, int goalZ) {
        assertThat(nodes).isNotEmpty();
        assertThat(nodes[0]).isEqualTo(from);
        assertThat(grid.nodeX(nodes[nodes.length - 1])).isEqualTo(goalX);
        assertThat(grid.nodeZ(nodes[nodes.length - 1])).isEqualTo(goalZ);
        for (int i = 0; i < nodes.length - 1; i++) {
            int a = nodes[i];
            int b = nodes[i + 1];
            int ax = grid.nodeX(a);
            int az = grid.nodeZ(a);
            int al = SurfaceGrid.nodeLayer(a);
            int bx = grid.nodeX(b);
            int bz = grid.nodeZ(b);
            int bl = SurfaceGrid.nodeLayer(b);
            int dir = -1;
            for (int d = 0; d < Dir.COUNT; d++) {
                if (Dir.dx(d) == bx - ax && Dir.dz(d) == bz - az) {
                    dir = d;
                    break;
                }
            }
            assertThat(dir)
                    .as("step %d from (%d,%d) to (%d,%d)", i, ax, az, bx, bz)
                    .isNotNegative();
            assertThat(grid.neighbour(ax, az, al, dir)).as("link at step %d", i).isEqualTo(bl);
        }
    }

    private static void assertClustersEqual(Clusters actual, Clusters expected) {
        assertThat(actual.clustersX()).isEqualTo(expected.clustersX());
        assertThat(actual.clustersZ()).isEqualTo(expected.clustersZ());
        for (int c = 0; c < expected.count(); c++) {
            Clusters.Cluster ac = actual.cluster(c);
            Clusters.Cluster ec = expected.cluster(c);
            assertThat(ac.nodes).as("cluster %d nodes", c).isEqualTo(ec.nodes);
            assertThat(ac.cost).as("cluster %d cost", c).isEqualTo(ec.cost);
            assertThat(ac.crossStart).as("cluster %d crossStart", c).isEqualTo(ec.crossStart);
            assertThat(ac.crossNode).as("cluster %d crossNode", c).isEqualTo(ec.crossNode);
            assertThat(ac.crossCost).as("cluster %d crossCost", c).isEqualTo(ec.crossCost);
        }
    }

    @Test
    void corridorFindsLevel1OptimumWhenOptimalPathCrossesFarFromKeptEntrance() {
        int pagesX = 8;
        int pagesZ = 4;
        VoxelWorld w = VoxelFixtures.flat(pagesX * 16, pagesZ * 16, 16, 1);
        // Only segment pz = 0 (z = 0..15) crosses between clusters (0, 0) and (1, 0); Clusters keeps z = 5.
        w.fill(64, 1, 16, 64, 4, pagesZ * 16 - 1, VoxelFixtures.SOLID);
        // Channel along z = 0 forces any detour through the kept entrance at z = 5 to walk around the walls.
        w.fill(40, 1, 1, 62, 4, 1, VoxelFixtures.SOLID);
        w.fill(65, 1, 1, 80, 4, 1, VoxelFixtures.SOLID);
        SurfaceGrid grid = publishAll(w, pagesX, pagesZ);
        Clusters clusters = grid.clusters();
        assertThat(clusters).isNotNull();
        assertThat(clusters.cluster(0).nodes).containsExactly(grid.node(63, 5, 0));

        int from = grid.node(8, 0, 0);
        HierarchicalSearch l1 = new HierarchicalSearch();
        GridAStar.Result optimum = l1.search(grid, new GridAStar(), from, 72, 0, grid.reachableFrom(from), 20_000);
        assertThat(optimum).isNotNull();
        assertThat(optimum.status()).isEqualTo(PathStatus.OK);

        HierarchicalSearch l2 = new HierarchicalSearch();
        GridAStar.Result corridor =
                l2.searchClustered(grid, new GridAStar(), from, 72, 0, grid.reachableFrom(from), 20_000);
        assertThat(corridor).isNotNull();
        assertThat(corridor.status()).isEqualTo(PathStatus.OK);
        assertThat(l2.lastRoute()).isEqualTo(HierarchicalSearch.Route.CORRIDOR);
        assertThat(corridor.cost()).isCloseTo(optimum.cost(), within(EPSILON));
    }

    private static List<Integer> expectedKeptSegmentIndices(
            SurfaceGrid grid, Portals.Border border, boolean east, int limit) {
        Map<Long, List<Integer>> byPair = new HashMap<>();
        for (int i = 0; i < border.a.length; i++) {
            long key =
                    ((long) grid.localComponent(border.a[i]) << 32) | (grid.localComponent(border.b[i]) & 0xFFFFFFFFL);
            byPair.computeIfAbsent(key, ignored -> new ArrayList<>()).add(i);
        }
        List<Integer> kept = new ArrayList<>();
        for (List<Integer> group : byPair.values()) {
            int bestBoth = -1;
            int bestAb = -1;
            int bestBa = -1;
            for (int i : group) {
                if (border.ab[i] < Portals.NONE && border.ba[i] < Portals.NONE) {
                    if (bestBoth < 0 || betterSegmentCrossing(grid, border, east, limit, i, bestBoth)) {
                        bestBoth = i;
                    }
                }
                if (border.ab[i] < Portals.NONE) {
                    if (bestAb < 0 || betterSegmentCrossing(grid, border, east, limit, i, bestAb)) {
                        bestAb = i;
                    }
                }
                if (border.ba[i] < Portals.NONE) {
                    if (bestBa < 0 || betterSegmentCrossing(grid, border, east, limit, i, bestBa)) {
                        bestBa = i;
                    }
                }
            }
            if (bestBoth >= 0) {
                kept.add(bestBoth);
            } else {
                if (bestAb >= 0) {
                    kept.add(bestAb);
                }
                if (bestBa >= 0 && bestBa != bestAb) {
                    kept.add(bestBa);
                }
            }
        }
        return kept;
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

    private static SurfaceGrid publishAll(VoxelWorld w, int pagesX, int pagesZ) {
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        List<SurfacePage> pages = new ArrayList<>(pagesX * pagesZ);
        for (int pz = 0; pz < pagesZ; pz++) {
            for (int px = 0; px < pagesX; px++) {
                PageCoord coord = new PageCoord(px, pz);
                pages.add(builder.build(w.slice(coord), NavOverlay.EMPTY, coord));
            }
        }
        return SurfaceGrid.empty(pagesX * 16, pagesZ * 16, MobilityClass.INFANTRY, true)
                .publishAll(pages);
    }

    private static void assertClusterIdentitiesAndEquality(
            SurfaceGrid updatedGrid, Portals oldPortals, Clusters oldClusters, Clusters updatedClusters) {
        Portals newPortals = updatedGrid.portals();
        Clusters fresh = Clusters.of(updatedGrid, newPortals);

        for (int cz = 0; cz < updatedClusters.clustersZ(); cz++) {
            for (int cx = 0; cx < updatedClusters.clustersX(); cx++) {
                int c = cz * updatedClusters.clustersX() + cx;
                boolean pageNodeChanged = false;
                int px0 = cx * Clusters.SIDE;
                int px1 = Math.min(px0 + Clusters.SIDE, PAGES_X);
                int pz0 = cz * Clusters.SIDE;
                int pz1 = Math.min(pz0 + Clusters.SIDE, PAGES_Z);
                for (int pz = pz0; pz < pz1; pz++) {
                    for (int px = px0; px < px1; px++) {
                        int p = pz * PAGES_X + px;
                        if (newPortals.page(p) != oldPortals.page(p)) {
                            pageNodeChanged = true;
                        }
                    }
                }
                if (pageNodeChanged) {
                    assertThat(updatedClusters.cluster(c))
                            .as("cluster (%d, %d) changed", cx, cz)
                            .isNotSameAs(oldClusters.cluster(c));
                } else {
                    assertThat(updatedClusters.cluster(c))
                            .as("cluster (%d, %d) unchanged -> shared", cx, cz)
                            .isSameAs(oldClusters.cluster(c));
                }

                Clusters.Cluster actual = updatedClusters.cluster(c);
                Clusters.Cluster expected = fresh.cluster(c);
                assertThat(actual.nodes).isEqualTo(expected.nodes);
                assertThat(actual.cost).isEqualTo(expected.cost);
                assertThat(actual.crossStart).isEqualTo(expected.crossStart);
                assertThat(actual.crossNode).isEqualTo(expected.crossNode);
                assertThat(actual.crossCost).isEqualTo(expected.crossCost);
            }
        }
    }

    private static Map<Integer, Double> bruteForceClusterDijkstra(
            SurfaceGrid grid, Portals portals, Clusters clusters, int clusterIdx, int source) {
        Map<Integer, Double> dist = new HashMap<>();
        PriorityQueue<double[]> pq = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
        dist.put(source, 0.0);
        pq.add(new double[] {0.0, source});
        while (!pq.isEmpty()) {
            double[] top = pq.poll();
            double d = top[0];
            int u = (int) top[1];
            if (d > dist.get(u)) {
                continue;
            }
            int p = (grid.nodeZ(u) >> 4) * PAGES_X + (grid.nodeX(u) >> 4);
            Portals.Node pn = portals.page(p);
            int ui = pn.indexOf(u);
            int k = pn.nodes.length;
            for (int j = 0; j < k; j++) {
                double w = pn.cost[ui * k + j];
                if (j != ui && w < Portals.NONE) {
                    int v = pn.nodes[j];
                    if (d + w < dist.getOrDefault(v, Portals.NONE)) {
                        dist.put(v, d + w);
                        pq.add(new double[] {d + w, v});
                    }
                }
            }
            for (int e = pn.crossStart[ui]; e < pn.crossStart[ui + 1]; e++) {
                int v = pn.crossNode[e];
                if (clusters.clusterOf(grid, v) == clusterIdx) {
                    double nd = d + pn.crossCost[e];
                    if (nd < dist.getOrDefault(v, Portals.NONE)) {
                        dist.put(v, nd);
                        pq.add(new double[] {nd, v});
                    }
                }
            }
        }
        return dist;
    }

    private static VoxelWorld walledWorld() {
        VoxelWorld w = VoxelFixtures.flat(SIZE, SIZE, 16, 1);
        // Walls along cluster borders x=64 and z=64 with gaps in every cluster, plus an isolated room in cluster (1,
        // 1).
        w.fill(64, 1, 0, 64, 4, 150, VoxelFixtures.SOLID); // gap at z 151..191
        w.fill(64, 1, 20, 64, 1, 25, VoxelFixtures.AIR); // gap between (0, 0) and (1, 0)
        w.fill(64, 2, 20, 64, 4, 25, VoxelFixtures.AIR);
        w.fill(0, 1, 64, 140, 4, 64, VoxelFixtures.SOLID); // gap at x 141..191
        w.fill(20, 1, 64, 25, 4, 64, VoxelFixtures.AIR); // gap between (0, 0) and (0, 1)
        w.fill(80, 1, 80, 100, 4, 80, VoxelFixtures.SOLID);
        w.fill(80, 1, 100, 100, 4, 100, VoxelFixtures.SOLID);
        w.fill(80, 1, 80, 80, 4, 100, VoxelFixtures.SOLID);
        w.fill(100, 1, 80, 100, 4, 100, VoxelFixtures.SOLID);
        // Shallow water and slopes in cluster (2, 1)
        w.fill(135, 1, 70, 155, 1, 110, VoxelFixtures.WATER);
        w.fill(150, 1, 120, 170, 1, 125, VoxelFixtures.SOLID);
        return w;
    }

    private static SurfaceGrid walledGrid() {
        return buildClustered(walledWorld());
    }

    private static SurfaceGrid buildClustered(VoxelWorld w) {
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        List<SurfacePage> pages = new ArrayList<>(PAGES_X * PAGES_Z);
        for (int pz = 0; pz < PAGES_Z; pz++) {
            for (int px = 0; px < PAGES_X; px++) {
                PageCoord coord = new PageCoord(px, pz);
                pages.add(builder.build(w.slice(coord), NavOverlay.EMPTY, coord));
            }
        }
        return SurfaceGrid.empty(SIZE, SIZE, MobilityClass.INFANTRY, true).publishAll(pages);
    }
}
