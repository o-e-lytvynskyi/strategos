package dev.strategos.core.sim.nav;

import static org.assertj.core.api.Assertions.assertThat;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * BLD-14 in L1 (M14 spec §2.3): a wall of stone with a tower at each end and a gate between, finished. Infantry reach
 * a point on its top only through a tower's stair, walk the top across the gate's, and stay on it when another piece
 * is finished beside them; a large body (cavalry) finds no way onto it; a fallen wall puts its top away.
 */
class WallTopMovementTest {
    static final TemplateId WALL = new TemplateId("strategos:building/stone_wall");
    static final TemplateId GATE = new TemplateId("strategos:building/stone_wall_gate");
    static final TemplateId TOWER = new TemplateId("strategos:building/stone_tower");
    static final TemplateId HORSEMAN = new TemplateId("strategos:unit/horseman");
    static final int SIZE = 96;
    static final double TOP = 3; // the wall is four layers, the lowest in the ground: its top is 3 above the floor

    final SimHarness h =
            SimHarness.builder().size(SIZE, SIZE).yBand(0, 31, 1).factions(2).build();
    final MatchState s;
    final FactionSlot own = new FactionSlot(0);
    final int[] pieces = new int[7];

    WallTopMovementTest() {
        h.publishAll(VoxelFixtures.flat(SIZE, SIZE, 32, 1));
        h.step();
        s = KernelAccess.state(h.core());
        // a wall along x 40..63, its rows z 41..42: a tower (rows 40..43) at each end, a gate in the middle
        int[] xs = {44, 48, 52, 56};
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(TOWER, own, 40, 40, 0));
        for (int i = 0; i < xs.length; i++) {
            h.submit(PlayerSlot.ADMIN, new SpawnBuilding(i == 2 ? GATE : WALL, own, xs[i], 41, 0));
        }
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(TOWER, own, 60, 40, 0));
        h.runTicks(10);
    }

    UnitView unit(int handle) {
        UnitView v = h.queries().unit(handle);
        assertThat(v).isNotNull();
        return v;
    }

    int soldier(double x, double z) {
        return h.spawn(own, new Vec2d(x, z), 1, 0)[0];
    }

    /** A walk: where it ended, the highest y on the way, and the box while on the stair. */
    private record Walk(
            boolean arrived,
            double endX,
            double endZ,
            double endY,
            double maxY,
            double minClimbX,
            double maxClimbX,
            double minClimbZ,
            double maxClimbZ) {}

    Walk walk(int unit, double x, double z, int ticks) {
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(unit), new Vec2d(x, z)));
        h.step();
        double ground = unit(unit).y();
        double maxY = ground;
        double minClimbX = Double.POSITIVE_INFINITY;
        double maxClimbX = Double.NEGATIVE_INFINITY;
        double minClimbZ = Double.POSITIVE_INFINITY;
        double maxClimbZ = Double.NEGATIVE_INFINITY;
        for (int t = 0; t < ticks; t++) {
            h.step();
            UnitView v = unit(unit);
            maxY = Math.max(maxY, v.y());
            if (v.y() > ground + 0.4 && v.y() < ground + TOP - 0.4) {
                minClimbX = Math.min(minClimbX, v.x());
                maxClimbX = Math.max(maxClimbX, v.x());
                minClimbZ = Math.min(minClimbZ, v.z());
                maxClimbZ = Math.max(maxClimbZ, v.z());
            }
            if (v.state() == UnitState.IDLE) {
                return new Walk(true, v.x(), v.z(), v.y(), maxY, minClimbX, maxClimbX, minClimbZ, maxClimbZ);
            }
        }
        UnitView v = unit(unit);
        return new Walk(false, v.x(), v.z(), v.y(), maxY, minClimbX, maxClimbX, minClimbZ, maxClimbZ);
    }

    @Test
    void infantryReachTheTopThroughATowerAndStandFourBlocksUp() {
        int u = soldier(41.5, 36.5);
        double ground = unit(u).y();

        Walk there = walk(u, 47.5, 41.5, 400);

        assertThat(there.arrived()).isTrue();
        assertThat(there.endX()).isEqualTo(47.5);
        assertThat(there.endZ()).isEqualTo(41.5);
        assertThat(there.endY()).as("on the wall's top").isEqualTo(ground + TOP);
        assertThat(there.minClimbX())
                .as("the climb is inside the tower, x 40..43")
                .isGreaterThanOrEqualTo(40);
        assertThat(there.maxClimbX()).isLessThan(44);
        assertThat(there.minClimbZ()).as("from its doorway on row 40").isGreaterThanOrEqualTo(40);
        assertThat(there.maxClimbZ()).isLessThan(43);
    }

    @Test
    void theTopIsWalkedAcrossTheGateAndANeighbourPieceDoesNotEvictIt() {
        int u = soldier(41.5, 36.5);
        double ground = unit(u).y();
        assertThat(walk(u, 47.5, 41.5, 400).arrived()).isTrue();

        Walk across = walk(u, 57.5, 42.5, 400); // the gate is x 52..55

        assertThat(across.arrived()).isTrue();
        assertThat(across.endX()).isEqualTo(57.5);
        assertThat(across.endY()).as("never came down over the gate").isEqualTo(ground + TOP);
        assertThat(across.maxY()).isEqualTo(ground + TOP);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(WALL, own, 64, 41, 0)); // beside the tower, away from it
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(WALL, own, 56, 45, 0)); // beside the unit's own piece
        h.runTicks(40);
        UnitView v = unit(u);
        assertThat(v.x()).isEqualTo(57.5);
        assertThat(v.z()).isEqualTo(42.5);
        assertThat(v.y()).as("still on the top").isEqualTo(ground + TOP);
    }

    @Test
    void aFallenWallPutsItsTopAway() {
        int u = soldier(41.5, 36.5);
        double ground = unit(u).y();
        assertThat(walk(u, 47.5, 41.5, 400).endY()).isEqualTo(ground + TOP);
        int piece = s.buildings().handles()[2]; // the wall piece it stands on, x 48..51 is next: find the one under it
        for (int handle : s.buildings().handles()) {
            if (s.footprintOf(handle).anchorX() == 44) piece = handle;
        }

        dev.strategos.core.sim.build.BuildingLife.destroy(s, piece);
        h.runTicks(40);

        assertThat(unit(u).y()).as("it came down with the wall").isLessThan(ground + 1);
        assertThat(s.topAt(44, 41, (int) ((ground + TOP) * 16))).isFalse();
    }

    @Test
    void cavalryFindNoWayOntoTheTop() {
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(HORSEMAN, own, new Vec2d(41.5, 35.5), 1, 0));
        int horse = h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .findFirst()
                .orElseThrow();
        double ground = unit(horse).y();

        Walk there = walk(horse, 47.5, 41.5, 400);

        assertThat(there.maxY()).as("a horse never leaves the ground").isLessThan(ground + 1);
        assertThat(there.endZ()).as("it stops at the wall's foot").isLessThan(40);
    }

    @Test
    void infantryCanWalkDownFromTheTopToGround() {
        int u = soldier(41.5, 36.5);
        double ground = unit(u).y();
        assertThat(walk(u, 47.5, 41.5, 400).endY()).isEqualTo(ground + TOP);

        Walk back = walk(u, 41.5, 36.5, 500);

        assertThat(back.arrived()).isTrue();
        assertThat(back.endX()).isEqualTo(41.5);
        assertThat(back.endZ()).isEqualTo(36.5);
        assertThat(back.endY()).isEqualTo(ground);
    }

    @Test
    void infantryWalkDownTheStairToTheTowerDoorway() {
        int u = soldier(41.5, 36.5);
        double ground = unit(u).y();
        assertThat(walk(u, 47.5, 41.5, 400).endY()).isEqualTo(ground + TOP);
        assertThat(s.surfaces().count(41, 41))
                .as("stair step 1 has one surface")
                .isEqualTo(1);
        assertThat(s.surfaces().count(42, 41))
                .as("stair step 2 has one surface")
                .isEqualTo(1);

        Walk down = walk(u, 41.5, 40.5, 400);

        assertThat(down.arrived()).isTrue();
        assertThat(down.endX()).isEqualTo(41.5);
        assertThat(down.endZ()).isEqualTo(40.5);
        assertThat(down.endY()).isEqualTo(ground);
        assertThat(down.minClimbX())
                .as("descends through the tower's stair, x 41..42")
                .isGreaterThanOrEqualTo(41);
        assertThat(down.maxClimbX()).isLessThan(43);
        assertThat(down.minClimbZ()).as("on the stair row 41").isGreaterThanOrEqualTo(41);
        assertThat(down.maxClimbZ()).isLessThan(42);
    }

    @Test
    void anAllyWalkingThroughAStoneGateStaysOnTheGround() {
        int u = soldier(53.5, 36.5);
        double ground = unit(u).y();

        Walk through = walk(u, 53.5, 47.5, 300);

        assertThat(through.arrived()).isTrue();
        assertThat(through.endX()).isEqualTo(53.5);
        assertThat(through.endZ()).isEqualTo(47.5);
        assertThat(through.maxY()).as("never rises onto the gate's roof").isLessThan(ground + 0.1);
        assertThat(through.endY()).isEqualTo(ground);
    }

    @Test
    void aRestoredMatchRebuildsTopsAndKeepsSlopedWallsWithoutTops() {
        VoxelWorld w = VoxelFixtures.flat(SIZE, SIZE, 32, 1);
        for (int x = 72; x < 74; x++) {
            for (int z = 40; z < 44; z++) {
                w.set(x, 1, z, VoxelFixtures.SOLID); // 1-block rise across x=70..73
            }
        }
        h.publishAll(w);
        h.runTicks(10);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(WALL, own, 70, 41, 0));
        int u = soldier(41.5, 36.5);
        double ground = unit(u).y();
        assertThat(walk(u, 47.5, 41.5, 400).endY()).isEqualTo(ground + TOP);
        assertThat(s.surfaces().count(70, 41))
                .as("sloped wall has no top before save")
                .isZero();

        MatchSnapshot snap = h.core().snapshot();
        var encoded = MatchSnapshotCodec.encode(JsonOps.INSTANCE, snap);
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, encoded), Migrations.production())
                .getOrThrow();
        Map<Long, byte[]> slices = new HashMap<>();
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        for (int px = 0; px < SIZE / 16; px++) {
            for (int pz = 0; pz < SIZE / 16; pz++) {
                PageCoord coord = new PageCoord(px, pz);
                byte[] bytes = w.slice(coord).encode();
                slices.put(TerrainPage.build(coord, w.slice(coord), builder).sliceHash(), bytes);
            }
        }
        SimHarness restoredHarness = SimHarness.restore(decoded, TemplateSet.builtin(), slices::get);
        MatchState restored = KernelAccess.state(restoredHarness.core());

        assertThat(restored.topAt(47, 41, (int) ((ground + TOP) * 16))).isTrue();
        assertThat(restored.surfaces().count(47, 41)).isEqualTo(1);
        assertThat(restored.surfaces().count(70, 41))
                .as("sloped wall keeps no top after restore")
                .isZero();
        assertThat(restored.motion().y(0)).isEqualTo(ground + TOP);
        // Eviction in restored match still spares the unit on top, and unit can keep walking on top
        dev.strategos.core.sim.build.Construction.evictBlocked(restored);
        assertThat(restored.motion().x(0)).isEqualTo(47.5);
        assertThat(restored.motion().z(0)).isEqualTo(41.5);
        assertThat(restored.motion().y(0)).isEqualTo(ground + TOP);
    }

    @Test
    void aSlopedPieceRoundTripsThroughASaveWithSlopedFlagNoTopsAndSameStateHash() {
        VoxelWorld w = VoxelFixtures.flat(SIZE, SIZE, 32, 1);
        for (int x = 72; x < 74; x++) {
            for (int z = 40; z < 44; z++) {
                w.set(x, 1, z, VoxelFixtures.SOLID);
            }
        }
        h.publishAll(w);
        h.runTicks(10);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(WALL, own, 70, 41, 0));
        h.runTicks(10);
        int slopedWall = -1;
        for (int handle : s.buildings().handles()) {
            if (s.footprintOf(handle).anchorX() == 70) {
                slopedWall = handle;
            }
        }
        assertThat(slopedWall).isNotNegative();
        assertThat(s.buildings().sloped(slopedWall)).isTrue();
        assertThat(s.surfaces().count(70, 41)).isZero();

        long hashBefore = h.stateHash();
        MatchSnapshot snap = h.core().snapshot();
        var encoded = MatchSnapshotCodec.encode(JsonOps.INSTANCE, snap);
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, encoded), Migrations.production())
                .getOrThrow();
        Map<Long, byte[]> slices = new HashMap<>();
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        for (int px = 0; px < SIZE / 16; px++) {
            for (int pz = 0; pz < SIZE / 16; pz++) {
                PageCoord coord = new PageCoord(px, pz);
                byte[] bytes = w.slice(coord).encode();
                slices.put(TerrainPage.build(coord, w.slice(coord), builder).sliceHash(), bytes);
            }
        }
        SimHarness restoredHarness = SimHarness.restore(decoded, TemplateSet.builtin(), slices::get);
        MatchState restored = KernelAccess.state(restoredHarness.core());

        assertThat(restoredHarness.stateHash()).isEqualTo(hashBefore);
        assertThat(restored.buildings().sloped(slopedWall)).isTrue();
        assertThat(restored.surfaces().count(70, 41)).isZero();
        h.step();
        restoredHarness.step();
        assertThat(restoredHarness.stateHash()).isEqualTo(h.stateHash());
    }

    @Test
    void destroyingATowerWhileInfantryStandsOnItsWalkDropsItToAValidSurface() {
        int u = soldier(41.5, 36.5);
        double ground = unit(u).y();
        assertThat(walk(u, 40.5, 42.5, 400).endY()).isEqualTo(ground + TOP);

        int tower = -1;
        for (int handle : s.buildings().handles()) {
            if (s.footprintOf(handle).anchorX() == 40) {
                tower = handle;
            }
        }
        assertThat(tower).isNotNegative();

        dev.strategos.core.sim.build.BuildingLife.destroy(s, tower);
        h.runTicks(20);

        UnitView v = unit(u);
        int cx = (int) Math.floor(v.x());
        int cz = (int) Math.floor(v.z());
        int minY = s.config().bounds().minY();
        assertThat(v.y()).as("dropped onto valid ground, not floating").isEqualTo(ground);
        assertThat(s.topAt(cx, cz, (int) ((ground + TOP) * 16))).isFalse();
        assertThat(s.surfaces().count(cx, cz)).isGreaterThanOrEqualTo(1);
        assertThat(s.surfaces().absFloor(cx, cz, 0)).isEqualTo((int) ((ground - minY) * 16));
    }
}
