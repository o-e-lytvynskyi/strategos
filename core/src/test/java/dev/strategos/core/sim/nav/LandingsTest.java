package dev.strategos.core.sim.nav;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.nav.Landings.Landing;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.Random;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * PATH-14: the landing nearest a land goal. A 128 x 64 land with two lakes, each with an island: the ship sails the
 * west lake (x 4..60), whose neighbour on the east (x 70..120) is a pond of its own water component.
 */
class LandingsTest {
    private static final int GROUND = 8;
    private static SurfaceGrid land;
    private static SurfaceGrid water;

    @BeforeAll
    static void build() {
        VoxelWorld w = new VoxelWorld(128, 16, 64);
        w.fill(0, 0, 0, 127, GROUND, 63, VoxelFixtures.SOLID);
        w.fill(4, GROUND - 2, 4, 60, GROUND, 59, VoxelFixtures.WATER);
        w.fill(70, GROUND - 2, 4, 120, GROUND, 59, VoxelFixtures.WATER);
        w.fill(28, GROUND - 2, 28, 36, GROUND, 36, VoxelFixtures.SOLID); // the west lake's island
        w.fill(90, GROUND - 2, 28, 98, GROUND, 36, VoxelFixtures.SOLID); // the pond's island
        land = w.grid(MobilityClass.INFANTRY, NavOverlay.EMPTY);
        water = w.waterGrid(NavOverlay.EMPTY);
    }

    private static int ship() {
        return water.node(8, 30, 0);
    }

    private static int goal(int x, int z) {
        return land.node(x, z, 0);
    }

    @Test
    void aGoalAcrossTheLakeLandsOnTheNearShoreOfItsOwnWater() {
        // (65, 32) lies between the lakes: the pond's shore at x 69 is nearer, but the ship cannot sail there
        assertThat(Landings.nearest(water, ship(), land, goal(65, 32))).isEqualTo(new Landing(60, 32, 61, 32));
    }

    @Test
    void aGoalOnAnIslandLandsOnTheIslandsNearestEdge() {
        assertThat(Landings.nearest(water, ship(), land, goal(32, 32))).isEqualTo(new Landing(27, 32, 28, 32));
    }

    @Test
    void aGoalWhoseLandTouchesNoReachableWaterHasNoLanding() {
        assertThat(Landings.nearest(water, ship(), land, goal(94, 32))).isNull();
    }

    @Test
    void aShipOnTheOtherWaterLandsOnTheOtherIsland() {
        assertThat(Landings.nearest(water, water.node(100, 10, 0), land, goal(94, 32)))
                .isEqualTo(new Landing(89, 32, 90, 32));
    }

    @Test
    void theLandingIsAsNearAsAnyShoreOfTheComponentAndTheSameOnEveryCall() {
        Random random = new Random(14);
        for (int k = 0; k < 60; k++) {
            int x = random.nextInt(128);
            int z = random.nextInt(64);
            if (land.count(x, z) == 0 || Surface.kind(land.surface(x, z, 0)) != Surface.GROUND) {
                continue;
            }
            Landing landing = Landings.nearest(water, ship(), land, goal(x, z));
            long best = brute(x, z);
            if (best == Long.MAX_VALUE) {
                assertThat(landing).as("goal (%d, %d)", x, z).isNull();
                continue;
            }
            assertThat(landing).as("goal (%d, %d)", x, z).isNotNull();
            long dx = (long) landing.landX() - x;
            long dz = (long) landing.landZ() - z;
            assertThat(dx * dx + dz * dz).as("goal (%d, %d)", x, z).isEqualTo(best);
            assertThat(Surface.kind(water.surface(landing.shoreX(), landing.shoreZ(), 0)))
                    .isEqualTo(Surface.SHORE);
            assertThat(Math.abs(landing.shoreX() - landing.landX()) + Math.abs(landing.shoreZ() - landing.landZ()))
                    .isEqualTo(1);
            assertThat(Landings.nearest(water, ship(), land, goal(x, z))).isEqualTo(landing);
        }
    }

    @Test
    void anUnreachableGoalOnALargeGridReturnsAfterTheCappedScan() {
        int size = 1024;
        VoxelWorld big = new VoxelWorld(size, 16, size);
        big.fill(0, 0, 0, size - 1, GROUND, size - 1, VoxelFixtures.SOLID);
        big.fill(2, GROUND - 2, 2, 20, GROUND, 20, VoxelFixtures.WATER); // a pond in the corner
        SurfaceGrid bigLand = big.grid(MobilityClass.INFANTRY, NavOverlay.EMPTY);
        SurfaceGrid bigWater = big.waterGrid(NavOverlay.EMPTY);
        int ship = bigWater.node(10, 10, 0);
        int far = bigLand.node(700, 700, 0);
        long start = System.nanoTime();
        assertThat(Landings.nearest(bigWater, ship, bigLand, far)).isNull();
        long micros = (System.nanoTime() - start) / 1_000;
        System.out.println("landings: an unreachable goal on a 1024 x 1024 grid took " + micros + " us");
        assertThat(micros).as("a scan of at most MAX_RING rings").isLessThan(50_000);
        int edge = bigLand.node(20 + Landings.MAX_RING, 10, 0);
        assertThat(Landings.nearest(bigWater, ship, bigLand, edge))
                .as("a landing on the ring's edge is found")
                .isNotNull();
        assertThat(Landings.nearest(bigWater, ship, bigLand, bigLand.node(22 + Landings.MAX_RING, 10, 0)))
                .as("one past the ring is not")
                .isNull();
    }

    /** The least squared distance from the goal to a land cell of its component beside a shore of the ship's water. */
    private static long brute(int gx, int gz) {
        int goalComponent = land.component(goal(gx, gz));
        int waterComponent = water.component(ship());
        long best = Long.MAX_VALUE;
        for (int x = 0; x < 128; x++) {
            for (int z = 0; z < 64; z++) {
                if (land.count(x, z) == 0 || land.component(land.node(x, z, 0)) != goalComponent) {
                    continue;
                }
                for (int dir = 0; dir < Dir.COUNT; dir += 2) {
                    int nx = x + Dir.dx(dir);
                    int nz = z + Dir.dz(dir);
                    if (water.count(nx, nz) > 0
                            && Surface.kind(water.surface(nx, nz, 0)) == Surface.SHORE
                            && water.component(water.node(nx, nz, 0)) == waterComponent) {
                        long dx = (long) x - gx;
                        long dz = (long) z - gz;
                        if (Math.max(Math.abs(dx), Math.abs(dz)) > Landings.MAX_RING) {
                            continue; // past the scan's ring
                        }
                        best = Math.min(best, dx * dx + dz * dz);
                    }
                }
            }
        }
        return best;
    }
}
