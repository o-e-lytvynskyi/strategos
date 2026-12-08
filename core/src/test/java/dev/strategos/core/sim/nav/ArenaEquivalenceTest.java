package dev.strategos.core.sim.nav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import dev.strategos.core.port.JobScratch;
import dev.strategos.core.testkit.ProvingGround;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * M13 T6: equivalence of {@link PathJob} with and without the second HPA* level. Unforced arena grids have no clusters
 * and produce node-for-node identical paths; with clusters forced down to {@link PathJob#HIERARCHICAL_PAGES}, every
 * request reaches the same status and final node within 1 % of today's cost.
 *
 * <p>Note that the unforced check compares {@link PathJob} against {@link HierarchicalSearch} in the same edited
 * codebase, so a regression shared by both sides would not be caught here; arena paths and hashes are guarded
 * independently by the PATH-03 / PATH-08 corpus tests ({@link GridAStarTest}, {@link LineOfWalkTest}, {@link
 * StringPullerTest}, {@link PathServiceTest}, {@link HierarchicalSearchTest}) and by the pinned golden journal and
 * deterministic hash tests ({@code GoldenJournalTest}, {@link ThreadCountHashTest}, {@link GateThreadCountHashTest}).
 */
class ArenaEquivalenceTest {
    private static final double EPSILON = 1e-9;

    @Test
    void path03CorpusMatchesNodeForNodeUnforcedAndWithinOnePercentWithLevel2Forced() {
        // 1. ProvingGround 384 (crossing + 40 random long requests) and 512 crossing
        SurfaceGrid pg384 = ProvingGround.generate(384).voxels().grid();
        List<PathRequest> pg384Reqs = new ArrayList<>();
        pg384Reqs.add(new PathRequest(1, 1, 0, pg384.node(24, 192, 0), 24.5, 192.5, 360.5, 192.5, 20_000, 0, false));
        Random pgRand = new Random(8L);
        int pgId = 2;
        while (pg384Reqs.size() < 41) {
            int from = randomPassableNode(pg384, pgRand);
            int gx = pgRand.nextInt(pg384.sizeX());
            int gz = pgRand.nextInt(pg384.sizeZ());
            if (pagesApart(pg384, from, gx, gz) < PathJob.HIERARCHICAL_PAGES
                    || !holds(pg384, gx, gz, pg384.reachableFrom(from))) {
                continue;
            }
            pg384Reqs.add(new PathRequest(pgId++, 1, 0, from, gx + 0.5, gz + 0.5, 20_000, 0, false));
        }
        verifyCorpus(pg384, pg384Reqs, "ProvingGround-384");

        SurfaceGrid pg512 = ProvingGround.generate(512).voxels().grid();
        verifyCorpus(
                pg512,
                List.of(new PathRequest(1, 1, 0, pg512.node(24, 256, 0), 24.5, 256.5, 488.5, 256.5, 20_000, 0, false)),
                "ProvingGround-512-crossing");

        // 2. Serpentine 160 x 32 (10 x 2 pages)
        SurfaceGrid serpentine = PathServiceTest.serpentine().grid();
        verifyCorpus(
                serpentine,
                List.of(new PathRequest(1, 1, 0, serpentine.node(0, 16, 0), 0.5, 16.5, 159.5, 16.5, 20_000, 0, false)),
                "serpentine");

        // 3. Random terrain 96 x 96 across seeds 1..10
        for (int seed = 1; seed <= 10; seed++) {
            SurfaceGrid arena = GridAStarTest.randomTerrain(seed, 96);
            Random r = new Random(seed * 3L);
            List<PathRequest> requests = new ArrayList<>();
            for (int pair = 0; pair < 8; pair++) {
                int from = randomPassableNode(arena, r);
                int gx = r.nextInt(96);
                int gz = r.nextInt(96);
                if (pagesApart(arena, from, gx, gz) >= PathJob.HIERARCHICAL_PAGES
                        && holds(arena, gx, gz, arena.reachableFrom(from))) {
                    requests.add(new PathRequest(pair + 1, 1, 0, from, gx + 0.5, gz + 0.5, 20_000, 0, false));
                }
            }
            verifyCorpus(arena, requests, "randomTerrain-" + seed);
        }
    }

    @Test
    void synthetic64x64PageVariedMapMatchesWithinOnePercentWithLevel2Forced() {
        SurfaceGrid arena = variedMosaic(64, 64, false, 17L);
        SurfaceGrid clustered = variedMosaic(64, 64, true, 17L);
        assertThat(arena.clusters()).isNull();
        assertThat(clustered.clusters()).isNotNull();

        Random r = new Random(20261206L);
        JobScratch arenaScratch = new JobScratch();
        JobScratch forcedScratch = new JobScratch();
        GridAStar flat = new GridAStar();
        HierarchicalSearch level1Only = new HierarchicalSearch();
        List<PathRequest> equivalenceRequests = new ArrayList<>(200);
        List<GridAStar.Result> expectedResults = new ArrayList<>(200);
        int id = 1;
        while (equivalenceRequests.size() < 200) {
            int from = randomPassableNode(arena, r);
            int gx = r.nextInt(arena.sizeX());
            int gz = r.nextInt(arena.sizeZ());
            int pages = pagesApart(arena, from, gx, gz);
            if (pages < 4 || !holds(arena, gx, gz, arena.reachableFrom(from))) {
                continue;
            }
            PathRequest req = new PathRequest(id++, 1, 0, from, gx + 0.5, gz + 0.5, 20_000, 0, false);
            GridAStar.Result expected = baselineLevel1(arena, flat, level1Only, req);
            if (expected.status() != PathStatus.OK) {
                continue;
            }
            equivalenceRequests.add(req);
            expectedResults.add(expected);
        }

        for (int i = 0; i < equivalenceRequests.size(); i++) {
            PathRequest req = equivalenceRequests.get(i);
            GridAStar.Result expected = expectedResults.get(i);
            GridAStar.Result unforced = new PathJob(arena, req).search(arenaScratch, PathJob.CLUSTER_PAGES);
            assertThat(unforced.status()).isEqualTo(expected.status());
            assertThat(unforced.nodes()).isEqualTo(expected.nodes());
            assertThat(unforced.cost()).isCloseTo(expected.cost(), within(EPSILON));

            GridAStar.Result forced = new PathJob(clustered, req).search(forcedScratch, PathJob.HIERARCHICAL_PAGES);
            assertThat(forced.status()).as("req %d status", req.id()).isEqualTo(expected.status());
            assertThat(forced.nodes()).isNotEmpty();
            assertThat(forced.nodes()[forced.nodes().length - 1])
                    .as("req %d final node", req.id())
                    .isEqualTo(expected.nodes()[expected.nodes().length - 1]);
            assertThat(forced.cost())
                    .as("req %d cost within 1%%", req.id())
                    .isLessThanOrEqualTo(expected.cost() * 1.01 + EPSILON)
                    .isGreaterThanOrEqualTo(expected.cost() * 0.99 - EPSILON);
        }
    }

    private static void verifyCorpus(SurfaceGrid arena, List<PathRequest> requests, String label) {
        assertThat(arena.clusters()).as("%s arena has no clusters", label).isNull();
        SurfaceGrid clustered = withClusters(arena);
        assertThat(clustered.clusters()).as("%s clustered grid", label).isNotNull();

        JobScratch arenaScratch = new JobScratch();
        JobScratch forcedScratch = new JobScratch();
        GridAStar flat = new GridAStar();
        HierarchicalSearch level1Only = new HierarchicalSearch();

        for (PathRequest req : requests) {
            GridAStar.Result expected = baselineLevel1(arena, flat, level1Only, req);
            GridAStar.Result unforced = new PathJob(arena, req).search(arenaScratch, PathJob.CLUSTER_PAGES);
            assertThat(unforced.status())
                    .as("%s req %d status", label, req.id())
                    .isEqualTo(expected.status());
            assertThat(unforced.nodes()).as("%s req %d nodes", label, req.id()).isEqualTo(expected.nodes());

            GridAStar.Result forced = new PathJob(clustered, req).search(forcedScratch, PathJob.HIERARCHICAL_PAGES);
            assertThat(forced.status())
                    .as("%s req %d forced status", label, req.id())
                    .isEqualTo(expected.status());
            if (expected.nodes().length == 0) {
                assertThat(forced.nodes()).isEmpty();
            } else {
                assertThat(forced.nodes()).isNotEmpty();
                assertThat(forced.nodes()[forced.nodes().length - 1])
                        .as("%s req %d final node", label, req.id())
                        .isEqualTo(expected.nodes()[expected.nodes().length - 1]);
            }
            assertThat(forced.cost())
                    .as("%s req %d forced cost within 1%%", label, req.id())
                    .isLessThanOrEqualTo(expected.cost() * 1.01 + EPSILON)
                    .isGreaterThanOrEqualTo(expected.cost() * 0.99 - EPSILON);
        }
    }

    private static GridAStar.Result baselineLevel1(
            SurfaceGrid grid, GridAStar flat, HierarchicalSearch hierarchical, PathRequest req) {
        int from = req.fromNode();
        BitSet reachable = grid.reachableFrom(from);
        PathJob.Goal goal = PathJob.makeGoalReachable(grid, reachable, req.goalX(), req.goalZ());
        int pages = pagesApart(grid, from, goal.columnX(), goal.columnZ());
        GridAStar.Result found;
        if (pages >= PathJob.HIERARCHICAL_PAGES) {
            GridAStar.Result far =
                    hierarchical.search(grid, flat, from, goal.columnX(), goal.columnZ(), reachable, req.cap());
            found = far != null ? far : flat.search(grid, from, goal.columnX(), goal.columnZ(), req.cap());
        } else {
            found = flat.search(grid, from, goal.columnX(), goal.columnZ(), Math.min(req.cap(), PathJob.NEAR_CAP));
            if (found.status() == PathStatus.PARTIAL && pages > 0) {
                GridAStar.Result far =
                        hierarchical.search(grid, flat, from, goal.columnX(), goal.columnZ(), reachable, req.cap());
                if (far != null) {
                    found = new GridAStar.Result(
                            far.status(), far.nodes(), far.cost(), far.expansions() + found.expansions());
                }
            }
        }
        return new GridAStar.Result(found.status(), found.nodes(), found.cost(), found.expansions() + goal.inspected());
    }

    private static SurfaceGrid withClusters(SurfaceGrid arena) {
        List<SurfacePage> pages = new ArrayList<>(arena.pagesX() * arena.pagesZ());
        for (int pz = 0; pz < arena.pagesZ(); pz++) {
            for (int px = 0; px < arena.pagesX(); px++) {
                pages.add(arena.page(px, pz));
            }
        }
        return SurfaceGrid.empty(arena.sizeX(), arena.sizeZ(), arena.mobility(), true)
                .publishAll(pages);
    }

    /** Builds a {@code pagesX x pagesZ}-page synthetic mosaic of varied terrain (walls, water, slopes). */
    static SurfaceGrid variedMosaic(int pagesX, int pagesZ, boolean clustered, long seed) {
        // 8 distinct 4x4-page (64x64) tile templates with open seams and smooth hills, water, slow ground and walls.
        final int tilePages = 4;
        final int tileSide = tilePages * VoxelSlice.SIDE;
        final int variants = 8;
        VoxelSlice[][] tileSlices = new VoxelSlice[variants][tilePages * tilePages];
        Random r = new Random(seed);
        for (int v = 0; v < variants; v++) {
            VoxelWorld w = new VoxelWorld(tileSide, 16, tileSide);
            double phaseX = r.nextDouble() * Math.PI * 2;
            double phaseZ = r.nextDouble() * Math.PI * 2;
            for (int x = 0; x < tileSide; x++) {
                for (int z = 0; z < tileSide; z++) {
                    // Taper hills to ground 1 near the tile border so neighbouring tiles always match smoothly.
                    int edgeDist = Math.min(Math.min(x, tileSide - 1 - x), Math.min(z, tileSide - 1 - z));
                    int ground = 1;
                    if (edgeDist > 4 && (v & 1) == 0) {
                        double hill = Math.sin(x * 0.06 + phaseX) + Math.cos(z * 0.06 + phaseZ);
                        ground = Math.max(1, Math.min(3, 1 + (int) Math.round(hill)));
                    }
                    w.fill(x, 0, z, x, ground - 1, z, VoxelFixtures.SOLID);
                    if (edgeDist > 5 && v % 4 == 0 && Math.abs(x - 28) <= 3 && Math.abs(z - 28) <= 8) {
                        w.set(x, ground, z, VoxelFixtures.WATER); // shallow pond/ford
                    } else if (edgeDist > 5 && v % 4 == 2 && Math.abs(x - 42) <= 4 && Math.abs(z - 18) <= 4) {
                        w.set(x, ground - 1, z, VoxelFixtures.SOUL_SAND); // slow ground patch
                    }
                }
            }
            if ((v & 1) == 1) {
                int wallX = 16 + (v % 3) * 12;
                int wallZStart = 12 + ((v * 7) % 16);
                w.fill(wallX, 1, wallZStart, wallX, 6, wallZStart + 18, VoxelFixtures.SOLID);

                int wallZ = 18 + ((v + 1) % 3) * 12;
                int wallXStart = 14 + ((v * 11) % 16);
                w.fill(wallXStart, 1, wallZ, wallXStart + 18, 6, wallZ, VoxelFixtures.SOLID);
            }
            for (int tpz = 0; tpz < tilePages; tpz++) {
                for (int tpx = 0; tpx < tilePages; tpx++) {
                    tileSlices[v][tpz * tilePages + tpx] = w.slice(new PageCoord(tpx, tpz));
                }
            }
        }
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        List<SurfacePage> pages = new ArrayList<>(pagesX * pagesZ);
        for (int pz = 0; pz < pagesZ; pz++) {
            for (int px = 0; px < pagesX; px++) {
                int tx = px / tilePages;
                int tz = pz / tilePages;
                int variant = ((tx * 5 + tz * 3 + (tx ^ tz)) & 0x7FFFFFFF) % variants;
                VoxelSlice slice = tileSlices[variant][(pz % tilePages) * tilePages + (px % tilePages)];
                pages.add(builder.build(slice, NavOverlay.EMPTY, new PageCoord(px, pz)));
            }
        }
        return SurfaceGrid.empty(pagesX * VoxelSlice.SIDE, pagesZ * VoxelSlice.SIDE, MobilityClass.INFANTRY, clustered)
                .publishAll(pages);
    }

    private static int pagesApart(SurfaceGrid grid, int from, int gx, int gz) {
        return Math.max(Math.abs((grid.nodeX(from) >> 4) - (gx >> 4)), Math.abs((grid.nodeZ(from) >> 4) - (gz >> 4)));
    }

    private static int randomPassableNode(SurfaceGrid grid, Random r) {
        while (true) {
            int x = r.nextInt(grid.sizeX());
            int z = r.nextInt(grid.sizeZ());
            if (grid.count(x, z) > 0 && Surface.passable(grid.surface(x, z, 0))) {
                return grid.node(x, z, 0);
            }
        }
    }

    private static boolean holds(SurfaceGrid grid, int x, int z, BitSet reachable) {
        for (int layer = 0; layer < grid.count(x, z); layer++) {
            if (reachable.get(grid.component(grid.node(x, z, layer)))) {
                return true;
            }
        }
        return false;
    }
}
