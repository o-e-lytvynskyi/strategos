package dev.strategos.core.sim.nav;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.CorePaths;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.Stuck;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.build.GateDoor;
import dev.strategos.core.sim.build.WallGates;
import dev.strategos.core.sim.stats.Modifier;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * BLD-14 in L1: the stone gate is two blocks thick, so its gate is four columns (two along the run, two across); an
 * allied unit's path goes front to back through it and only through its columns, an enemy's never does, and a gate that
 * is gone leaves the wall shut to everyone.
 */
class StoneGateMovementTest {
    static final TemplateId WALL = new TemplateId("strategos:building/stone_wall");
    static final TemplateId GATE = new TemplateId("strategos:building/stone_wall_gate");
    static final int SIZE = 96;

    final SimHarness h =
            SimHarness.builder().size(SIZE, SIZE).yBand(0, 31, 1).factions(3).build();
    final MatchState s;

    StoneGateMovementTest() {
        h.publishAll(VoxelFixtures.flat(SIZE, SIZE, 32, 1));
        h.step();
        s = KernelAccess.state(h.core());
        KernelAccess.teams(s, 0, 0, 1); // 0 and 1 allied, 2 against them
        for (int z = 0; z < SIZE; z += 4) { // a wall x 40..41 across the map, its gate over z 48..51: columns 49 and 50
            h.submit(PlayerSlot.ADMIN, new SpawnBuilding(z == 48 ? GATE : WALL, new FactionSlot(0), 40, z, 1));
        }
        h.runTicks(10);
    }

    UnitView unit(int handle) {
        UnitView v = h.queries().unit(handle);
        assertThat(v).isNotNull();
        return v;
    }

    int soldier(int faction, double x, double z) {
        return h.spawn(new FactionSlot(faction), new Vec2d(x, z), 1, 0)[0];
    }

    /** What a walk did: whether it ended idle, where, and the z range of the unit while it was within the wall's x. */
    private record Walk(boolean arrived, double endX, double zMin, double zMax) {}

    Walk walk(int unit, double x, double z, int ticks) {
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(unit), new Vec2d(x, z)));
        h.step();
        double zMin = Double.POSITIVE_INFINITY;
        double zMax = Double.NEGATIVE_INFINITY;
        for (int t = 0; t < ticks; t++) {
            h.step();
            UnitView v = unit(unit);
            if (v.x() > 40.1 && v.x() < 41.9) {
                zMin = Math.min(zMin, v.z());
                zMax = Math.max(zMax, v.z());
            }
            if (v.state() == UnitState.IDLE) {
                return new Walk(true, v.x(), zMin, zMax);
            }
        }
        return new Walk(false, unit(unit).x(), zMin, zMax);
    }

    @Test
    void theGateIsFourColumnsAndShutUntilAnAllyIsNear() {
        assertThat(s.play().gates().count()).isEqualTo(1);
        int id = s.play().gates().ids()[0];
        assertThat(s.play().gates().columns(id))
                .containsExactlyInAnyOrder(40 << 16 | 49, 40 << 16 | 50, 41 << 16 | 49, 41 << 16 | 50);
        GateDoor door = h.queries().gateDoors().get(0);
        assertThat(door.open()).as("nobody near: shut").isFalse();
        assertThat(door.layers()).isEqualTo(3);
        int ally = soldier(1, 37.5, 49.5);
        h.runTicks(10);
        assertThat(h.queries().gateDoors().get(0).open())
                .as("an ally within 3 blocks: open")
                .isTrue();
        int enemy = soldier(2, 90.5, 10.5);
        h.runTicks(2);
        assertThat(unit(enemy).x()).isGreaterThan(80);
        assertThat(unit(ally)).isNotNull();
    }

    @Test
    void anOwnUnitWalksThroughTheOpenGateAndBackOnlyThroughItsColumns() {
        int u = soldier(0, 30.5, 49.5);
        Walk there = walk(u, 50.5, 50.5, 300);
        assertThat(there.arrived()).isTrue();
        assertThat(there.endX()).isEqualTo(50.5);
        assertThat(there.zMin()).as("it was seen inside the wall").isFinite();
        assertThat(there.zMin()).as("through the gate's rows").isGreaterThanOrEqualTo(48.9);
        assertThat(there.zMax()).isLessThanOrEqualTo(51.1);
        Walk back = walk(u, 30.5, 49.5, 300);
        assertThat(back.arrived()).as("and back").isTrue();
        assertThat(back.endX()).isEqualTo(30.5);
    }

    @Test
    void anAlliedUnitIsLetThroughTooButNeverByAWallCell() {
        int u = soldier(1, 30.5, 20.5); // far from the gate: its path must find the gate, not a wall cell
        Walk there = walk(u, 50.5, 20.5, 700);
        assertThat(there.arrived()).isTrue();
        assertThat(there.endX()).isEqualTo(50.5);
        assertThat(there.zMin()).as("it was seen inside the wall").isFinite();
        assertThat(there.zMin()).as("it went round by the gate").isGreaterThanOrEqualTo(48.9);
        assertThat(there.zMax()).isLessThanOrEqualTo(51.1);
    }

    @Test
    void anEnemyNeverGetsThroughTheOpenGate() {
        int friend = soldier(0, 38.5, 49.5); // its owner stands at the gate: the door is open
        h.runTicks(10);
        assertThat(h.queries().gateDoors().get(0).open()).isTrue();
        int enemy = soldier(2, 30.5, 49.5);
        Walk there = walk(enemy, 50.5, 49.5, 400);
        assertThat(there.endX()).as("it stops at the foot of the wall").isLessThan(40);
        assertThat(unit(friend)).isNotNull();
    }

    @Test
    void aGateThatIsGoneLeavesTheWallShutToEveryone() {
        int id = s.play().gates().ids()[0];
        s.play().removeGate(id);
        int[] columns = {40 << 16 | 49, 40 << 16 | 50, 41 << 16 | 49, 41 << 16 | 50};
        assertThat(WallGates.find(s, java.util.Arrays.stream(columns).sorted().toArray()))
                .isEqualTo(-1);
        int ally = soldier(1, 30.5, 49.5);
        Walk there = walk(ally, 50.5, 49.5, 400);
        assertThat(there.endX())
                .as("the building's own footprint still blocks it")
                .isLessThan(40);
        int own = soldier(0, 30.5, 55.5);
        assertThat(walk(own, 50.5, 55.5, 400).endX()).isLessThan(40);
    }

    @Test
    void twoAlliedInfantryInsideAnOpenStoneGateGroupMoveBeyondTheWall() {
        int u0 = soldier(1, 40.5, 49.5);
        int u1 = soldier(1, 41.5, 50.5);
        h.runTicks(10);
        assertThat(h.queries().gateDoors().get(0).open()).isTrue();
        assertThat(unit(u0).y()).isEqualTo(1.0);
        assertThat(unit(u1).y()).isEqualTo(1.0);

        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(u0, u1), new Vec2d(55.5, 49.5)));
        h.step();
        boolean arrived =
                h.runUntil(() -> unit(u0).state() == UnitState.IDLE && unit(u1).state() == UnitState.IDLE, 400);

        assertThat(arrived).isTrue();
        assertThat(unit(u0).x()).isGreaterThan(53);
        assertThat(unit(u1).x()).isGreaterThan(53);
        assertThat(unit(u0).y()).isEqualTo(1.0);
        assertThat(unit(u1).y()).isEqualTo(1.0);
        assertThat(h.queries().ladderRungs()).containsOnly(0);
    }

    @Test
    void aGroupedOrderFromInsideAnOpenStoneGateReachesBeyondTheWall() {
        MatchRules d = MatchRules.DEFAULTS;
        MatchRules groupTwo = new MatchRules(
                d.commandsPerTick(),
                d.unitCap(),
                d.delivery(),
                d.pathK(),
                d.pageK(),
                d.admissionW(),
                d.maxOutstanding(),
                d.busyRetry(),
                d.searchCap(),
                d.joinCap(),
                d.shortMove(),
                2);
        SimHarness grouped = SimHarness.builder()
                .size(SIZE, SIZE)
                .yBand(0, 31, 1)
                .factions(3)
                .rules(groupTwo)
                .build();
        grouped.publishAll(VoxelFixtures.flat(SIZE, SIZE, 32, 1));
        grouped.step();
        KernelAccess.teams(KernelAccess.state(grouped.core()), 0, 0, 1);
        for (int z = 0; z < SIZE; z += 4) {
            grouped.submit(PlayerSlot.ADMIN, new SpawnBuilding(z == 48 ? GATE : WALL, new FactionSlot(0), 40, z, 1));
        }
        grouped.runTicks(10);
        int u0 = grouped.spawn(new FactionSlot(1), new Vec2d(40.5, 49.5), 1, 0)[0];
        int u1 = grouped.spawn(new FactionSlot(1), new Vec2d(41.5, 50.5), 1, 0)[0];
        grouped.runTicks(10);

        grouped.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(u0, u1), new Vec2d(65.5, 49.5)));
        grouped.step();
        boolean arrived = grouped.runUntil(
                () -> grouped.queries().unit(u0).state() == UnitState.IDLE
                        && grouped.queries().unit(u1).state() == UnitState.IDLE,
                500);

        assertThat(arrived).isTrue();
        assertThat(grouped.queries().pathStats().groupRequests()).isGreaterThanOrEqualTo(1);
        assertThat(grouped.queries().unit(u0).x()).isGreaterThan(63);
        assertThat(grouped.queries().unit(u1).x()).isGreaterThan(63);
        assertThat(grouped.queries().unit(u0).y()).isEqualTo(1.0);
        assertThat(grouped.queries().unit(u1).y()).isEqualTo(1.0);
        assertThat(grouped.queries().ladderRungs()).containsOnly(0);
    }

    @Test
    void aUnitJammedInAStoneGateFreesItselfAtGroundLevel() {
        int jammed = soldier(1, 40.5, 49.5);
        // Held allies jam the east exit and south lane so (39, 49) behind is the nearest free ground.
        for (Vec2d spot : List.of(
                new Vec2d(41.5, 49.5),
                new Vec2d(42.5, 48.5),
                new Vec2d(42.5, 49.5),
                new Vec2d(42.5, 50.5),
                new Vec2d(42.5, 51.5),
                new Vec2d(41.5, 50.5),
                new Vec2d(40.5, 50.5))) {
            int blocker = soldier(1, spot.x(), spot.z());
            s.stats().addPersonal(blocker, Modifier.replace(CorePaths.WALK_SPEED, 0, 7));
        }
        h.runTicks(10);
        List<int[]> detours = new ArrayList<>();
        int idx = Handle.index(jammed);
        s.bus().subscribe(Stuck.class, m -> {
            if (m.handle() == jammed && m.rung() == 2) {
                detours.add(new int[] {
                    s.motion().detourTicks(idx),
                    (int) Math.floor(s.motion().detourX(idx)),
                    (int) Math.floor(s.motion().detourZ(idx))
                });
            }
        });

        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(jammed), new Vec2d(55.5, 49.5)));
        h.step();
        assertThat(h.runUntil(() -> !detours.isEmpty(), 200)).isTrue();
        assertThat(h.runUntil(() -> unit(jammed).x() < 40, 40)).isTrue();

        assertThat(detours.get(0)[0]).as("rung 2 sets a ground-level detour").isPositive();
        int dx = detours.get(0)[1];
        int dz = detours.get(0)[2];
        assertThat(dx).as("free ground column behind the gate").isLessThan(40);
        assertThat(s.surfaces().count(dx, dz)).isGreaterThanOrEqualTo(1);
        assertThat(s.surfaces().absFloor(dx, dz, 0)).isEqualTo(16);
        assertThat(unit(jammed).x()).as("freed onto ground outside the gate").isLessThan(40);
        assertThat(unit(jammed).y()).as("stays at ground level").isEqualTo(1.0);
    }
}
