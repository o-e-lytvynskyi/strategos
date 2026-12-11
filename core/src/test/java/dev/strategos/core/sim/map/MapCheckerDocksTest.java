package dev.strategos.core.sim.map;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.MapWaypoint;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.NavOverlay;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * PATH-14: on a map that declares water (its {@code dock_<n>} sites), every dock site lies on a naval surface and
 * reaches every other by water. Two lakes on a 64 x 32 land: with a channel between them the docks meet, without one
 * the checker reports the pair.
 */
final class MapCheckerDocksTest {
    private static final int GROUND = 8;
    private static final List<StartSlot> STARTS =
            List.of(new StartSlot(1, GROUND + 1, 2, 0f), new StartSlot(62, GROUND + 1, 2, 0f));

    /** Land to Y 8, a lake of three deep in each half (x 4..25 and 38..59), joined at z 14..17 when {@code channel}. */
    private static VoxelWorld lakes(boolean channel) {
        VoxelWorld w = new VoxelWorld(64, 16, 32);
        w.fill(0, 0, 0, 63, GROUND, 31, VoxelFixtures.SOLID);
        w.fill(4, GROUND - 2, 4, 25, GROUND, 27, VoxelFixtures.WATER);
        w.fill(38, GROUND - 2, 4, 59, GROUND, 27, VoxelFixtures.WATER);
        if (channel) {
            w.fill(26, GROUND - 2, 14, 37, GROUND, 17, VoxelFixtures.WATER);
        }
        return w;
    }

    private static MapChecker.Input input(VoxelWorld w, List<MapWaypoint> docks) {
        Map<MobilityClass, SurfaceGrid> grids = new EnumMap<>(MobilityClass.class);
        for (MobilityClass m : MobilityClass.land()) {
            grids.put(m, w.grid(m, NavOverlay.EMPTY));
        }
        grids.put(MobilityClass.NAVAL, w.waterGrid(NavOverlay.EMPTY));
        MapChecker.Columns columns = new MapChecker.Columns() {
            @Override
            public int groundTop(int x, int z) {
                return GROUND;
            }

            @Override
            public boolean clear(int x, int z) {
                return true;
            }
        };
        return new MapChecker.Input(STARTS, grids, columns, List.of(), List.of(), List.of(), docks);
    }

    private static final MapWaypoint WEST = new MapWaypoint(10, GROUND + 1, 15);
    private static final MapWaypoint EAST = new MapWaypoint(50, GROUND + 1, 15);

    @Test
    void docksJoinedByWaterPass() {
        MapChecker.Report report = MapChecker.check(input(lakes(true), List.of(WEST, EAST)));
        assertThat(report.problems()).as(String.join("\n", report.measures())).isEmpty();
        assertThat(report.measures()).anyMatch(m -> m.contains("reach NAVAL: 2 of 2"));
    }

    @Test
    void docksInSeparateLakesFail() {
        MapChecker.Report report = MapChecker.check(input(lakes(false), List.of(WEST, EAST)));
        assertThat(report.problems())
                .containsExactlyInAnyOrder(
                        "dock site 1 is not reached from dock site 0 by NAVAL",
                        "dock site 0 is not reached from dock site 1 by NAVAL");
    }

    @Test
    void aDockOnLandFails() {
        MapChecker.Report report = MapChecker.check(input(lakes(true), List.of(WEST, new MapWaypoint(30, 9, 3))));
        assertThat(report.problems()).singleElement().asString().contains("dock site 1 lies on no water surface");
    }

    @Test
    void aMapWithoutDocksIsNotAskedForWater() {
        assertThat(MapChecker.check(input(lakes(false), List.of())).problems()).isEmpty();
    }

    @Test
    void docksAreTheDockWaypointsInOrder() {
        assertThat(MapChecker.docks(Map.of("dock_10", EAST, "dock_2", WEST, "west", STARTS_WAYPOINT)))
                .containsExactly(WEST, EAST);
    }

    private static final MapWaypoint STARTS_WAYPOINT = new MapWaypoint(1, 9, 2);
}
