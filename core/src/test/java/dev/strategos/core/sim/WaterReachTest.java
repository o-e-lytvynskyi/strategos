package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.GridAStar;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.NavOverlay;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.PathStatus;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * PATH-14.1: the water grid (ADR-0035). On generated lakes (irregular shapes, islands, channels one to three wide,
 * one-deep fringes, overhangs that leave less than two clear, a perched pool at another level) the naval surfaces, their
 * shore marks and the reachability between water cells equal a plain reading of the definition: a run of water at least
 * two deep with two clear voxels over it, joined to a neighbour at the same level, SHORE beside dry land within a rise
 * of 1. The land grids do not change for the water grid's presence, and an edit rebuilds it as a fresh build would.
 */
class WaterReachTest {
    private static final int SIZE = 64;
    private static final int HEIGHT = 12;
    private static final int LAKES = 20;

    /** Land reaches y = 3 (floor 64); water voxels sit at y = 2..3 over a seabed. */
    private static final int LEVEL = 3;

    @Test
    void naval_surfaces_shores_and_reachability_equal_the_definition_on_generated_lakes() {
        int joined = 0;
        int apart = 0;
        for (int seed = 1; seed <= LAKES; seed++) {
            VoxelWorld world = lake(seed);
            SurfaceGrid grid = navalGrid(harness(world, true));
            String at = "lake " + seed;

            int cells = 0;
            int shores = 0;
            for (int x = 0; x < SIZE; x++) {
                for (int z = 0; z < SIZE; z++) {
                    List<int[]> expected = expectedSurfaces(world, x, z);
                    assertThat(grid.count(x, z))
                            .as("%s: surfaces at %d,%d", at, x, z)
                            .isEqualTo(expected.size());
                    for (int layer = 0; layer < expected.size(); layer++) {
                        int surface = grid.surface(x, z, layer);
                        assertThat(Surface.floor(surface))
                                .as("%s: floor at %d,%d", at, x, z)
                                .isEqualTo(expected.get(layer)[0]);
                        assertThat(Surface.kind(surface))
                                .as("%s: kind at %d,%d", at, x, z)
                                .isEqualTo(expected.get(layer)[1] == 1 ? Surface.SHORE : Surface.GROUND);
                        cells++;
                        shores += expected.get(layer)[1];
                    }
                }
            }
            assertThat(cells).as("%s has water", at).isGreaterThan(150);
            assertThat(shores).as("%s has shores", at).isPositive();
            int[] pairs = assertReach(world, grid, new Random(seed), at);
            joined += pairs[0];
            apart += pairs[1];
        }
        assertThat(joined).as("pairs in one body of water").isGreaterThan(1_000);
        assertThat(apart)
                .as("pairs in two bodies, by islands, levels and overhangs")
                .isGreaterThan(100);
    }

    @Test
    void a_fringe_one_deep_or_an_overhang_is_no_naval_cell_and_two_levels_do_not_join() {
        VoxelWorld w = VoxelFixtures.flat(16, 16, HEIGHT, LEVEL + 1);
        for (int x = 2; x <= 13; x++) {
            for (int z = 2; z <= 13; z++) {
                deep(w, x, z, LEVEL);
            }
        }
        shallow(w, 2, 2); // a fringe cell
        w.set(5, LEVEL + 2, 5, VoxelFixtures.SOLID); // an overhang with one clear voxel left
        w.set(6, LEVEL + 3, 6, VoxelFixtures.SOLID); // two clear: still water
        for (int z = 2; z <= 13; z++) {
            deep(w, 9, z, LEVEL + 1); // a pool a block higher, next to the lake
        }
        SurfaceGrid grid = w.grid(MobilityClass.NAVAL, NavOverlay.EMPTY);

        assertThat(grid.count(2, 2)).as("one deep").isZero();
        assertThat(grid.count(5, 5)).as("under an overhang").isZero();
        assertThat(grid.count(6, 6)).as("with two clear").isEqualTo(1);
        assertThat(grid.count(0, 0)).as("land").isZero();
        assertThat(grid.component(grid.node(8, 8, 0)))
                .as("the same level joins")
                .isEqualTo(grid.component(grid.node(3, 8, 0)));
        assertThat(grid.component(grid.node(9, 8, 0)))
                .as("a block higher does not")
                .isNotEqualTo(grid.component(grid.node(8, 8, 0)));
        assertThat(Surface.floor(grid.surface(9, 8, 0)) - Surface.floor(grid.surface(8, 8, 0)))
                .isEqualTo(16);
    }

    @Test
    void the_land_grids_are_the_same_with_and_without_the_water_grid() {
        VoxelWorld world = lake(7);
        SimHarness plain = harness(world, false);
        SimHarness wet = harness(world, true);
        MatchState a = KernelAccess.state(plain.core());
        MatchState b = KernelAccess.state(wet.core());

        assertThat(b.surfaces(MobilityClass.NAVAL).count(32, 32)).isGreaterThanOrEqualTo(0);
        for (MobilityClass land : MobilityClass.land()) {
            sameGrid(a.surfaces(land), b.surfaces(land), land.name());
        }
        assertThat(b.navigationBytes()).as("the water grid takes memory").isGreaterThan(a.navigationBytes());
    }

    @Test
    void a_match_that_never_asks_for_water_holds_no_water_grid() throws ReflectiveOperationException {
        VoxelWorld world = lake(3);
        SimHarness h = harness(world, false);
        MatchState s = KernelAccess.state(h.core());
        h.runTicks(40);
        s.blockColumn(20, 20);
        h.runTicks(s.config().rules().pageK());
        long before = s.navigationBytes();
        h.runTicks(40);

        java.lang.reflect.Field field = MatchTerrain.class.getDeclaredField("water");
        field.setAccessible(true);
        assertThat(field.get(s.terrain())).as("no water grid object").isNull();
        assertThat(s.navigationBytes()).isEqualTo(before);
        assertThat(s.changedPageCount(MobilityClass.NAVAL))
                .as("no naval page changed")
                .isZero();
        assertThat(field.get(s.terrain()))
                .as("not even by asking for the count")
                .isNull();
    }

    @Test
    void filling_a_channel_splits_the_lake_and_the_incremental_grid_equals_a_fresh_one() {
        VoxelWorld world = twoBasins();
        SimHarness h = harness(world, true);
        MatchState s = KernelAccess.state(h.core());
        SurfaceGrid before = s.surfaces(MobilityClass.NAVAL);
        assertThat(before.component(before.node(10, 32, 0)))
                .as("joined by the channel")
                .isEqualTo(before.component(before.node(54, 32, 0)));

        int k = s.config().rules().pageK();
        // the channel crosses the border of pages 1 and 2 (x = 32); fill it on the far side of the border, then undo
        for (short cls : new short[] {VoxelFixtures.SOLID, VoxelFixtures.WATER}) {
            for (int y = 2; y <= LEVEL; y++) {
                world.set(33, y, 32, cls);
                s.editVoxel(33, y, 32, cls);
            }
            h.runTicks(k);
            SurfaceGrid now = s.surfaces(MobilityClass.NAVAL);
            if (cls == VoxelFixtures.SOLID) {
                assertThat(now.component(now.node(10, 32, 0)))
                        .as("the filled channel splits the lake")
                        .isNotEqualTo(now.component(now.node(54, 32, 0)));
            } else {
                assertThat(now.component(now.node(10, 32, 0))).isEqualTo(now.component(now.node(54, 32, 0)));
            }
            sameGrid(navalGrid(harness(world, true)), now, "after " + cls);
        }
    }

    @Test
    void a_published_page_changes_the_shore_of_its_neighbour() {
        VoxelWorld world = VoxelFixtures.flat(48, 48, HEIGHT, LEVEL + 1);
        for (int x = 8; x <= 15; x++) { // water up to the page border at x = 16
            for (int z = 8; z <= 15; z++) {
                deep(world, x, z, LEVEL);
            }
        }
        SimHarness h = harness(world, true);
        MatchState s = KernelAccess.state(h.core());
        assertThat(Surface.kind(s.surfaces(MobilityClass.NAVAL).surface(15, 10, 0)))
                .as("land next door")
                .isEqualTo(Surface.SHORE);

        for (int z = 0; z < 16; z++) { // the column in page (1, 0) only, which is the page captured again
            deep(world, 16, z, LEVEL);
        }
        PageCoord next = new PageCoord(1, 0);
        h.publish(TerrainPage.build(next, world.slice(next), new PageBuilder(MobilityClass.INFANTRY)));
        h.runTicks(s.config().rules().pageK());
        SurfaceGrid grid = s.surfaces(MobilityClass.NAVAL);

        assertThat(Surface.kind(grid.surface(15, 10, 0)))
                .as("water next door, no shore")
                .isEqualTo(Surface.GROUND);
        sameGrid(navalGrid(harness(world, true)), grid, "after the neighbour's capture");
    }

    // --- the definition, read straight from the voxels ---------------------------------------------------------

    /** The naval surfaces of a column, topmost first, as {floor, shore 0/1}. */
    private static List<int[]> expectedSurfaces(VoxelWorld w, int x, int z) {
        List<int[]> out = new ArrayList<>();
        int y = w.height() - 1;
        while (y >= 0) {
            if (!BlockClass.is(w.get(x, y, z), BlockClass.WATER)) {
                y--;
                continue;
            }
            int top = y;
            while (y >= 0 && BlockClass.is(w.get(x, y, z), BlockClass.WATER)) {
                y--;
            }
            boolean clear = true;
            for (int above = top + 1; above <= top + 2 && above < w.height(); above++) {
                short c = w.get(x, above, z);
                clear &= BlockClass.is(c, BlockClass.PASSABLE)
                        && !BlockClass.is(c, BlockClass.WATER)
                        && !BlockClass.is(c, BlockClass.HAZARD);
            }
            if (top - y >= 2 && clear) {
                int floor = (top + 1) * 16;
                out.add(new int[] {floor, shoreAt(w, x, z, floor) ? 1 : 0});
            }
        }
        return out;
    }

    private static boolean shoreAt(VoxelWorld w, int x, int z, int waterFloor) {
        int[][] around = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] d : around) {
            int nx = x + d[0];
            int nz = z + d[1];
            if (nx < 0 || nz < 0 || nx >= SIZE || nz >= SIZE) {
                continue;
            }
            for (int y = 0; y < w.height(); y++) {
                short c = w.get(nx, y, nz);
                if (!BlockClass.is(c, BlockClass.STANDABLE)
                        || BlockClass.top(c) == 0
                        || BlockClass.is(c, BlockClass.HAZARD)) {
                    continue;
                }
                int floor = y * 16 + BlockClass.top(c);
                boolean dry = true;
                for (int above = y + 1; above <= y + 2 && above < w.height(); above++) {
                    short a = w.get(nx, above, nz);
                    dry &= BlockClass.is(a, BlockClass.PASSABLE)
                            && !BlockClass.is(a, BlockClass.WATER)
                            && !BlockClass.is(a, BlockClass.HAZARD);
                }
                if (dry && Math.abs(floor - waterFloor) <= 16) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Reachability by a plain flood fill over equal-level 4-neighbours, against components and path queries. */
    private static int[] assertReach(VoxelWorld world, SurfaceGrid grid, Random random, String at) {
        int[] label = new int[SIZE * SIZE]; // the flood fill's component of each naval column; 0 for none
        int[] floor = new int[SIZE * SIZE];
        int labels = 0;
        List<int[]> cells = new ArrayList<>();
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                List<int[]> found = expectedSurfaces(world, x, z);
                if (!found.isEmpty()) {
                    floor[x * SIZE + z] = found.get(0)[0];
                    cells.add(new int[] {x, z});
                }
            }
        }
        for (int[] cell : cells) {
            if (label[cell[0] * SIZE + cell[1]] != 0) {
                continue;
            }
            labels++;
            ArrayDeque<int[]> queue = new ArrayDeque<>();
            queue.add(cell);
            label[cell[0] * SIZE + cell[1]] = labels;
            while (!queue.isEmpty()) {
                int[] c = queue.poll();
                for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int nx = c[0] + d[0];
                    int nz = c[1] + d[1];
                    if (nx >= 0
                            && nz >= 0
                            && nx < SIZE
                            && nz < SIZE
                            && label[nx * SIZE + nz] == 0
                            && floor[nx * SIZE + nz] == floor[c[0] * SIZE + c[1]]
                            && floor[nx * SIZE + nz] != 0) {
                        label[nx * SIZE + nz] = labels;
                        queue.add(new int[] {nx, nz});
                    }
                }
            }
        }
        assertThat(labels).as("%s has water in more than one body or one", at).isPositive();

        List<int[]> sample = new ArrayList<>();
        for (int k = 0; k < 40; k++) {
            sample.add(cells.get(random.nextInt(cells.size())));
        }
        GridAStar search = new GridAStar();
        int paths = 0;
        int[] counts = new int[2]; // pairs joined, pairs apart
        for (int[] from : sample) {
            int fromNode = grid.node(from[0], from[1], 0);
            BitSet reach = grid.reachableFrom(fromNode);
            for (int[] to : sample) {
                boolean joined = label[from[0] * SIZE + from[1]] == label[to[0] * SIZE + to[1]];
                int toNode = grid.node(to[0], to[1], 0);
                counts[joined ? 0 : 1]++;
                assertThat(grid.component(fromNode) == grid.component(toNode))
                        .as(
                                "%s: component of %s and %s",
                                at, java.util.Arrays.toString(from), java.util.Arrays.toString(to))
                        .isEqualTo(joined);
                assertThat(reach.get(grid.component(toNode)))
                        .as("%s: reachableFrom", at)
                        .isEqualTo(joined);
                if (paths++ % 7 == 0) {
                    GridAStar.Result result = search.search(grid, fromNode, to[0], to[1], 200_000);
                    assertThat(result.status() == PathStatus.OK)
                            .as(
                                    "%s: a path from %s to %s",
                                    at, java.util.Arrays.toString(from), java.util.Arrays.toString(to))
                            .isEqualTo(joined);
                }
            }
        }
        return counts;
    }

    // --- the lakes ------------------------------------------------------------------------------------------------

    static void deep(VoxelWorld w, int x, int z, int level) {
        w.fill(x, 0, z, x, level - 2, z, VoxelFixtures.SOLID);
        w.fill(x, level - 1, z, x, level, z, VoxelFixtures.WATER);
        w.fill(x, level + 1, z, x, w.height() - 1, z, VoxelFixtures.AIR);
    }

    static void shallow(VoxelWorld w, int x, int z) {
        w.fill(x, 0, z, x, LEVEL - 1, z, VoxelFixtures.SOLID);
        w.set(x, LEVEL, z, VoxelFixtures.WATER);
        w.fill(x, LEVEL + 1, z, x, w.height() - 1, z, VoxelFixtures.AIR);
    }

    static void land(VoxelWorld w, int x, int z, int top) {
        w.fill(x, 0, z, x, top, z, VoxelFixtures.SOLID);
        w.fill(x, top + 1, z, x, w.height() - 1, z, VoxelFixtures.AIR);
    }

    private static void carve(boolean[][] water, int x, int z) {
        if (x >= 1 && z >= 1 && x < SIZE - 1 && z < SIZE - 1) {
            water[x][z] = true;
        }
    }

    /** A lake of {@code seed}: blobs, channels of width 1 to 3, islands, fringes, overhangs and a perched pool. */
    static VoxelWorld lake(int seed) {
        Random r = new Random(seed * 7919L);
        VoxelWorld w = VoxelFixtures.flat(SIZE, SIZE, HEIGHT, LEVEL + 1);
        boolean[][] water = new boolean[SIZE][SIZE];
        int[][] centres = new int[3 + r.nextInt(3)][];
        for (int b = 0; b < centres.length; b++) {
            centres[b] = new int[] {10 + r.nextInt(SIZE - 20), 10 + r.nextInt(SIZE - 20)};
            int rx = 3 + r.nextInt(7);
            int rz = 3 + r.nextInt(7);
            for (int x = -rx; x <= rx; x++) {
                for (int z = -rz; z <= rz; z++) {
                    if (x * x * rz * rz + z * z * rx * rx <= rx * rx * rz * rz * (0.7 + 0.3 * r.nextDouble())) {
                        carve(water, centres[b][0] + x, centres[b][1] + z);
                    }
                }
            }
        }
        for (int b = 1; b < centres.length; b++) { // channels, one to three wide, between blob centres
            int width = 1 + r.nextInt(3);
            int x = centres[b - 1][0];
            int z = centres[b - 1][1];
            while (x != centres[b][0] || z != centres[b][1]) {
                if (x != centres[b][0] && (z == centres[b][1] || r.nextBoolean())) {
                    x += Integer.signum(centres[b][0] - x);
                } else {
                    z += Integer.signum(centres[b][1] - z);
                }
                for (int a = 0; a < width; a++) {
                    for (int c = 0; c < width; c++) {
                        carve(water, x + a, z + c);
                    }
                }
            }
        }
        for (int i = 0; i < 3; i++) { // islands: land again
            int ix = 8 + r.nextInt(SIZE - 16);
            int iz = 8 + r.nextInt(SIZE - 16);
            int ir = 1 + r.nextInt(3);
            for (int x = -ir; x <= ir; x++) {
                for (int z = -ir; z <= ir; z++) {
                    if (x * x + z * z <= ir * ir) {
                        water[ix + x][iz + z] = false;
                    }
                }
            }
        }
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                if (!water[x][z]) {
                    int roll = r.nextInt(20);
                    land(w, x, z, roll == 0 ? LEVEL + 2 : roll < 4 ? LEVEL + 1 : LEVEL);
                    continue;
                }
                boolean edge = false;
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int nx = x + dx;
                        int nz = z + dz;
                        edge |= nx < 0 || nz < 0 || nx >= SIZE || nz >= SIZE || !water[nx][nz];
                    }
                }
                if (edge && r.nextInt(3) == 0) {
                    shallow(w, x, z);
                } else {
                    deep(w, x, z, LEVEL);
                    int roll = r.nextInt(40);
                    if (roll == 0) {
                        w.set(x, LEVEL + 2, z, VoxelFixtures.SOLID); // one clear left
                    } else if (roll == 1) {
                        w.set(x, LEVEL + 3, z, VoxelFixtures.SOLID); // two clear left
                    } else if (roll == 2) {
                        w.set(x, 1, z, VoxelFixtures.WATER); // three deep
                    }
                }
            }
        }
        if (seed % 2 == 0) { // a perched pool a block higher, in the first blob's reach
            int px = centres[0][0];
            int pz = centres[0][1];
            for (int x = px; x < px + 4; x++) {
                for (int z = pz; z < pz + 3; z++) {
                    if (water[x][z]) {
                        deep(w, x, z, LEVEL + 1);
                    }
                }
            }
        }
        return w;
    }

    /** Two basins on either side of the page border at x = 32, joined by a one-wide channel along z = 32. */
    static VoxelWorld twoBasins() {
        VoxelWorld w = VoxelFixtures.flat(SIZE, SIZE, HEIGHT, LEVEL + 1);
        for (int x = 6; x <= 14; x++) {
            for (int z = 28; z <= 36; z++) {
                deep(w, x, z, LEVEL);
                deep(w, x + 40, z, LEVEL);
            }
        }
        for (int x = 15; x < 50; x++) {
            deep(w, x, 32, LEVEL);
        }
        return w;
    }

    static SimHarness harness(VoxelWorld world, boolean water) {
        return harness(world, water, false);
    }

    /** A match over {@code world}; with {@code ship} it holds a naval template and a live ship. */
    static SimHarness harness(VoxelWorld world, boolean water, boolean ship) {
        SimHarness.Builder b = SimHarness.builder().size(SIZE, SIZE).yBand(0, HEIGHT, 1);
        if (ship) {
            b.templates(NavalMobilityTest.ships());
        }
        SimHarness h = b.build();
        h.publishAll(world);
        h.step();
        if (ship) {
            h.spawn(new FactionSlot(0), new Vec2d(1.5, 1.5), 1, 0);
        }
        if (water) {
            KernelAccess.state(h.core()).surfaces(MobilityClass.NAVAL);
            h.step();
        }
        return h;
    }

    static SurfaceGrid navalGrid(SimHarness h) {
        return KernelAccess.state(h.core()).surfaces(MobilityClass.NAVAL);
    }

    static void sameGrid(SurfaceGrid expected, SurfaceGrid actual, String what) {
        assertThat(actual.pagesX()).isEqualTo(expected.pagesX());
        for (int pz = 0; pz < expected.pagesZ(); pz++) {
            for (int px = 0; px < expected.pagesX(); px++) {
                assertThat(actual.resident(px, pz))
                        .as("%s resident %d,%d", what, px, pz)
                        .isEqualTo(expected.resident(px, pz));
                if (expected.resident(px, pz)) {
                    assertThat(actual.page(px, pz).hash())
                            .as("%s page %d,%d", what, px, pz)
                            .isEqualTo(expected.page(px, pz).hash());
                }
            }
        }
    }
}
