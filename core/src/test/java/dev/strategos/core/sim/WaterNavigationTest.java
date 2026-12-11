package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.nav.GridAStar;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.NavOverlay;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.PathStatus;
import dev.strategos.core.sim.nav.PathStore;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * PATH-14 (ADR-0035): the water grid's own rules beside {@link WaterReachTest}'s definitions: the SHORE value and its
 * cost, no shore without a probe, publication and skipping, eviction on an open-world terrain, a ship's path request.
 */
class WaterNavigationTest {
    private static final int SIZE = 64;

    @Test
    void shoreHasItsOwnPassableKindThatCostsAShipNothingExtra() {
        assertThat(Surface.SHORE)
                .as("pinned: 6 is free on land grids, 3 is the door's")
                .isEqualTo(6);
        assertThat(Surface.SHORE)
                .isNotIn(
                        Surface.GROUND,
                        Surface.SHALLOW_WATER,
                        Surface.DEEP_WATER,
                        Surface.DOOR,
                        Surface.SLOW,
                        Surface.HAZARD);
        VoxelWorld w = VoxelFixtures.flat(16, 16, 12, 4);
        for (int x = 2; x <= 13; x++) {
            for (int z = 2; z <= 13; z++) {
                WaterReachTest.deep(w, x, z, 3);
            }
        }
        SurfaceGrid grid = w.grid(MobilityClass.NAVAL, NavOverlay.EMPTY);
        assertThat(Surface.kind(grid.surface(5, 2, 0))).isEqualTo(Surface.SHORE);
        assertThat(Surface.passable(grid.surface(5, 2, 0))).isTrue();

        GridAStar.Result in = new GridAStar().search(grid, grid.node(5, 5, 0), 5, 2, 10_000);

        // three steps north; the last onto a shore cell with one blocked side: 3 + 0.1, no door's 1.5 factor
        assertThat(in.status()).isEqualTo(PathStatus.OK);
        assertThat(in.cost()).isEqualTo(3.1, org.assertj.core.api.Assertions.within(1e-9));
    }

    @Test
    void aNavalGridBuiltOutsideTheWaterNavigationMarksNoShoreAtAPageEdge() {
        VoxelWorld w = VoxelFixtures.flat(48, 48, 12, 4);
        for (int x = 0; x < 48; x++) {
            for (int z = 0; z < 48; z++) {
                WaterReachTest.deep(w, x, z, 3);
            }
        }
        SurfaceGrid grid = w.grid(MobilityClass.NAVAL, NavOverlay.EMPTY);
        PageBuilder builder = new PageBuilder(MobilityClass.NAVAL);
        for (int x = 0; x < 48; x++) {
            for (int z = 0; z < 48; z++) {
                assertThat(Surface.kind(grid.surface(x, z, 0)))
                        .as("%d,%d", x, z)
                        .isEqualTo(Surface.GROUND);
            }
        }
        PageCoord middle = new PageCoord(1, 1);
        var page = builder.build(w.slice(middle), NavOverlay.EMPTY, middle);
        for (int column = 0; column < 256; column++) {
            assertThat(Surface.kind(page.surface(column, 0))).isEqualTo(Surface.GROUND);
        }
    }

    @ParameterizedTest(name = "a ship lives: {0}")
    @ValueSource(booleans = {false, true})
    void aFilledChannelSplitsTheLakeAsAFreshBuildDoes(boolean ship) {
        VoxelWorld world = WaterReachTest.twoBasins();
        SimHarness h = WaterReachTest.harness(world, true, ship);
        MatchState s = KernelAccess.state(h.core());
        int k = s.config().rules().pageK();
        for (short cls : new short[] {VoxelFixtures.SOLID, VoxelFixtures.WATER}) {
            for (int y = 2; y <= 3; y++) {
                world.set(33, y, 32, cls);
                s.editVoxel(33, y, 32, cls);
            }
            h.runTicks(k);
            SurfaceGrid now = s.surfaces(MobilityClass.NAVAL);
            assertThat(now.component(now.node(10, 32, 0)) == now.component(now.node(54, 32, 0)))
                    .isEqualTo(cls == VoxelFixtures.WATER);
            WaterReachTest.sameGrid(WaterReachTest.navalGrid(WaterReachTest.harness(world, true, ship)), now, "fill");
        }
    }

    @Test
    void editsWhileNoShipLivedAreAllThereWhenOneAppears() {
        VoxelWorld world = WaterReachTest.twoBasins();
        SimHarness h = WaterReachTest.harness(world, true, false);
        MatchState s = KernelAccess.state(h.core());
        for (int y = 2; y <= 3; y++) {
            world.set(33, y, 32, VoxelFixtures.SOLID);
            s.editVoxel(33, y, 32, VoxelFixtures.SOLID);
        }
        world.set(5, 3, 32, VoxelFixtures.SOLID); // land beside the basin: a shore appears nowhere new, a block rises
        s.editVoxel(5, 3, 32, VoxelFixtures.SOLID);
        h.runTicks(s.config().rules().pageK());
        h.spawn(new FactionSlot(0), new Vec2d(1.5, 1.5), 1, 0); // no naval template here: nothing lives on water
        SurfaceGrid asked = s.surfaces(MobilityClass.NAVAL);

        WaterReachTest.sameGrid(
                WaterReachTest.navalGrid(WaterReachTest.harness(world, true, true)), asked, "caught up");
    }

    @Test
    void aFarLandEditRepublishesNoWaterPageButANearOneDoes() {
        VoxelWorld world = WaterReachTest.twoBasins();
        SimHarness h = WaterReachTest.harness(world, true, true);
        MatchState s = KernelAccess.state(h.core());
        int k = s.config().rules().pageK();
        s.editVoxel(60, 3, 60, VoxelFixtures.AIR); // a land column in page (3, 3), far from either basin
        int far = 0;
        for (int t = 0; t < k + 1; t++) {
            h.step();
            far += s.changedPageCount(MobilityClass.NAVAL);
        }
        assertThat(far).as("no water page changed").isZero();

        s.editVoxel(5, 3, 32, VoxelFixtures.SOLID); // next to the basin: its shore cell gains a higher bank
        int near = 0;
        s.editVoxel(5, 4, 32, VoxelFixtures.SOLID);
        s.editVoxel(5, 5, 32, VoxelFixtures.SOLID); // a wall of 3 above: no longer within a rise of 1
        for (int t = 0; t < k + 1; t++) {
            h.step();
            near += s.changedPageCount(MobilityClass.NAVAL);
        }
        assertThat(near).as("the basin's page changed").isPositive();
    }

    @ParameterizedTest(name = "a ship lives: {0}")
    @ValueSource(booleans = {false, true})
    void aFootprintOnTheBankChangesTheShoreAsAFreshBuildDoes(boolean ship) {
        VoxelWorld world = WaterReachTest.twoBasins();
        SimHarness h = WaterReachTest.harness(world, true, ship);
        MatchState s = KernelAccess.state(h.core());
        int k = s.config().rules().pageK();
        assertThat(Surface.kind(s.surfaces(MobilityClass.NAVAL).surface(6, 32, 0)))
                .isEqualTo(Surface.SHORE);

        s.blockColumn(5, 32);
        s.blockColumn(6, 27);
        h.runTicks(k);
        SurfaceGrid blocked = s.surfaces(MobilityClass.NAVAL);
        SimHarness fresh = WaterReachTest.harness(world, false, ship);
        KernelAccess.state(fresh.core()).restoreColumn(5, 32);
        KernelAccess.state(fresh.core()).restoreColumn(6, 27);
        fresh.publishAll(world);
        fresh.runTicks(2);
        WaterReachTest.sameGrid(WaterReachTest.navalGrid(fresh), blocked, "footprints");
        assertThat(Surface.kind(blocked.surface(6, 32, 0)))
                .as("a building is no land to land on")
                .isEqualTo(Surface.GROUND);

        s.releaseColumn(5, 32);
        s.releaseColumn(6, 27);
        h.runTicks(k);
        WaterReachTest.sameGrid(
                WaterReachTest.navalGrid(WaterReachTest.harness(world, true, ship)),
                s.surfaces(MobilityClass.NAVAL),
                "released");
    }

    @Test
    void aShipsMoveOrderGetsAPathThroughTheWater() {
        VoxelWorld world = WaterReachTest.twoBasins();
        SimHarness h = SimHarness.builder()
                .size(SIZE, SIZE)
                .yBand(0, 12, 1)
                .templates(NavalMobilityTest.ships())
                .build();
        h.publishAll(world);
        h.step();
        int[] ship = h.spawn(new FactionSlot(0), new Vec2d(10.5, 32.5), 1, 0);
        MatchState s = KernelAccess.state(h.core());
        assertThat(s.mobility(dev.strategos.core.shared.Handle.index(ship[0]))).isEqualTo(MobilityClass.NAVAL);
        h.submit(PlayerSlot.ADMIN, new Move(UnitSet.of(ship[0]), new Vec2d(54.5, 32.5), QueueMode.REPLACE, 0));
        PathStore.UnitPath path = null;
        for (int t = 0; t < 200 && (path == null || path.waypoints().count() == 0); t++) {
            h.step();
            path = h.queries().path(ship[0]);
        }

        assertThat(path).isNotNull();
        assertThat(path.status()).isEqualTo(PathStatus.OK);
        assertThat(path.waypoints().count()).isPositive();
        SurfaceGrid water = s.surfaces(MobilityClass.NAVAL);
        for (int i = 0; i < path.waypoints().count(); i++) {
            int x = (int) Math.floor(path.waypoints().x(i));
            int z = (int) Math.floor(path.waypoints().z(i));
            assertThat(water.count(x, z))
                    .as("waypoint %d at %d,%d is on water", i, x, z)
                    .isPositive();
        }
        assertThat(s.navigationBytes()).isPositive();
    }

    @Test
    void evictedPagesLeaveTheWaterGridAndAReloadedOneEqualsAFreshBuild() throws ReflectiveOperationException {
        int chunks = 12;
        int size = chunks * ChunkMask.CHUNK;
        VoxelWorld world = VoxelFixtures.flat(size, size, 16, 4);
        for (int x = 10; x < 180; x++) {
            for (int z = 60; z < 120; z++) {
                WaterReachTest.deep(world, x, z, 3);
            }
        }
        for (int x = 40; x < 60; x++) { // an island
            for (int z = 80; z < 100; z++) {
                WaterReachTest.land(world, x, z, 3);
            }
        }
        SimHarness live = open(size, chunks, world);
        live.step();
        live.spawn(new FactionSlot(0), new Vec2d(8.5, 8.5), 1, 0);
        MatchState s = KernelAccess.state(live.core());
        assertThat(s.surfaces(MobilityClass.NAVAL).count(30, 70))
                .as("built with evictions to come")
                .isEqualTo(1);
        long full = waterBytes(s);
        live.runTicks(3);
        SimHarness fresh = open(size, chunks, world);
        fresh.step();
        fresh.spawn(new FactionSlot(0), new Vec2d(8.5, 8.5), 1, 0);
        fresh.runTicks(3);
        MatchState f = KernelAccess.state(fresh.core());

        SurfaceGrid evicted = s.surfaces(MobilityClass.NAVAL);
        assertThat(s.terrain().residency().residentCount()).isEqualTo(64);
        assertThat(evicted.count(30, 70))
                .as("a lake page that was evicted holds no water surface")
                .isZero();
        assertThat(evicted.count(100, 115)).as("a resident one does").isEqualTo(1);
        WaterReachTest.sameGrid(f.surfaces(MobilityClass.NAVAL), evicted, "after eviction");
        assertThat(s.navigationBytes()).as("the same memory as a fresh build").isEqualTo(f.navigationBytes());
        assertThat(waterBytes(s)).isEqualTo(waterBytes(f)).isLessThan(full);

        int[] page = {2, 5}; // a lake page that was evicted comes back
        PageCoord coord = new PageCoord(page[0], page[1]);
        for (SimHarness h : new SimHarness[] {live, fresh}) {
            h.publish(TerrainPage.build(coord, world.slice(coord), new PageBuilder(MobilityClass.INFANTRY)));
            h.runTicks(3);
        }
        WaterReachTest.sameGrid(f.surfaces(MobilityClass.NAVAL), s.surfaces(MobilityClass.NAVAL), "after reload");
        assertThat(s.surfaces(MobilityClass.NAVAL).count(2 * 16 + 5, 5 * 16 + 9))
                .as("page (2, 5) is back")
                .isEqualTo(1);
        assertThat(s.navigationBytes()).isEqualTo(f.navigationBytes());
    }

    @Test
    void theFirstBuildOnALargeTerrainIsMeasured() {
        int size = 384;
        VoxelWorld world = VoxelFixtures.flat(size, size, 12, 4);
        for (int x = 96; x < 288; x++) {
            for (int z = 96; z < 288; z++) {
                WaterReachTest.deep(world, x, z, 3);
            }
        }
        SimHarness h = SimHarness.builder().size(size, size).yBand(0, 12, 1).build();
        h.publishAll(world);
        h.step();
        MatchState s = KernelAccess.state(h.core());

        long start = System.nanoTime();
        SurfaceGrid water = s.surfaces(MobilityClass.NAVAL);
        long ms = (System.nanoTime() - start) / 1_000_000;

        System.out.println("PATH-14 first water build on 384 x 384, 576 pages: " + ms + " ms");
        assertThat(water.count(192, 192)).isEqualTo(1);
    }

    private static SimHarness open(int size, int chunks, VoxelWorld world) {
        MatchBounds bounds = new MatchBounds(size, size, 0, 16, 1.0, ChunkMask.full(chunks, chunks));
        MatchRules rules = MatchRules.DEFAULTS
                .withPlay(new PlayRules(Victory.NONE, false, true, false))
                .withResidentPages(64);
        SimHarness h = SimHarness.builder()
                .bounds(bounds)
                .rules(rules)
                .templates(NavalMobilityTest.ships())
                .build();
        h.publishAll(world);
        return h;
    }

    private static long waterBytes(MatchState s) throws ReflectiveOperationException {
        java.lang.reflect.Field field = MatchTerrain.class.getDeclaredField("water");
        field.setAccessible(true);
        return ((WaterNavigation) field.get(s.terrain())).bytes();
    }
}
