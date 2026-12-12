package dev.strategos.core.sim.econ;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonElement;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Gather;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnShoals;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.Material;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageSummary;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * UNIT-08 in L1: a fishing boat trained at a dock steps out on water, gathers a shoal at the data's rate to its
 * capacity and takes the load to the dock nearest by water, not by straight line, crediting the treasury exactly,
 * until the shoal is empty (1); only a ship works a shoal and a ship works nothing else (2); a match saved mid trip
 * resumes with the same hash and the same paths as the live one, the water grid built mid tick or from a restore (3);
 * a match without ships never builds the water grid (4).
 *
 * <p>The world: land with a lake {@code x 8..87, z 20..59} to its south, split by a wall of land {@code x 38..40, z
 * 20..56} whose only way round is the channel at {@code z 57..59}; two docks on the north shore, B west of the wall and
 * A east of it, and a shoal at (34, 34) on B's side, so A is the nearer dock in a straight line and B by water.
 */
class FishingTest {
    private static final TemplateId DOCK = new TemplateId("strategos:building/dock");
    private static final TemplateId BOAT = new TemplateId("strategos:unit/fishing_boat");
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final int SIZE = 96;
    private static final int OPEN_X = 192; // 12 by 6 pages: 64 stay resident, the rest is evicted
    private static final int FLOOR = 4;
    private static final int SHOAL_X = 34;
    private static final int SHOAL_Z = 34;
    private static final PlayerSlot P0 = new PlayerSlot(0);
    private static final int FOOD = 0;
    private static final short BUSH = BlockClass.of(0, BlockClass.PASSABLE | BlockClass.HAZARD);
    private static final int SHOAL_FOOD = 50;

    /** One match: the world, the docks, a shoal of {@code SHOAL_FOOD}. */
    private static final class Lake {
        final VoxelWorld world;
        final int sizeX;
        SimHarness h;
        MatchState s;
        int dockA;
        int dockB;
        int shoal;

        Lake() {
            this(0);
        }

        /** A match whose pages are evicted to {@code cap} resident ones when {@code cap} is positive (open world). */
        Lake(int cap) {
            sizeX = cap > 0 ? OPEN_X : SIZE;
            world = world(sizeX);
            SimHarness.Builder builder = SimHarness.builder().templates(TemplateSet.builtin());
            if (cap > 0) {
                builder.bounds(new MatchBounds(sizeX, SIZE, 0, 12, 1.0, ChunkMask.full(sizeX / 16, SIZE / 16)))
                        .rules(MatchRules.DEFAULTS
                                .withPlay(new PlayRules(Victory.NONE, false, true, false))
                                .withResidentPages(cap));
            } else {
                builder.size(SIZE, SIZE).yBand(0, 12, 1);
            }
            h = builder.build();
            h.publishAll(world);
            h.step();
            s = KernelAccess.state(h.core());
            h.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), "wood", 1_000));
            h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(0), 60, 70, 0));
            h.step();
            dockB = dock(10);
            dockA = dock(44);
            h.submit(
                    PlayerSlot.ADMIN,
                    new SpawnShoals(java.util.List.of(new SpawnShoals.Cell(SHOAL_X, FLOOR, SHOAL_Z)), SHOAL_FOOD));
            h.step();
            shoal = s.nodes().count();
        }

        /** A finished dock of faction 0 on the north shore, turned so its water side faces south. */
        private int dock(int x) {
            h.submit(PlayerSlot.ADMIN, new SpawnBuilding(DOCK, new FactionSlot(0), x, 16, 2));
            h.step();
            int[] handles = s.buildings().handles();
            return handles[handles.length - 1];
        }

        /** Trains a boat at {@code dock}; its unit handle. */
        int boat(int dock) {
            h.submit(P0, new Train(dock, BOAT));
            for (int t = 0; t < 600; t++) {
                for (var e : h.step().events()) {
                    if (e instanceof UnitCreated c
                            && s.templates().byIndex(c.templateIndex()).id().equals(BOAT)) {
                        return c.handle();
                    }
                }
            }
            throw new AssertionError("no boat was trained");
        }

        void fish(int boat) {
            h.submit(P0, Gather.replace(UnitSet.of(boat), SHOAL_X, FLOOR, SHOAL_Z));
            h.step();
        }

        long food() {
            return s.treasury().stock(0, FOOD);
        }

        double x(int unit) {
            return s.motion().x(Handle.index(unit));
        }

        double z(int unit) {
            return s.motion().z(Handle.index(unit));
        }
    }

    private static VoxelWorld world(int sizeX) {
        VoxelWorld w = VoxelFixtures.flat(sizeX, SIZE, 12, FLOOR);
        for (int x = 8; x <= sizeX - 9; x++) {
            for (int z = 20; z <= 59; z++) {
                boolean wall = x >= 38 && x <= 40 && z <= 56;
                if (!wall) {
                    w.fill(x, 2, z, x, 3, z, VoxelFixtures.WATER);
                }
            }
        }
        w.set(20, FLOOR, 10, BUSH);
        w.material(20, FLOOR, 10, new Material(MaterialKind.FORAGE, "food", "fruit", Amount.of(60), Amount.of(0)));
        return w;
    }

    @Test
    void aBoatSpawnsOnWaterGathersToItsCapacityAtTheDatasRateAndFishesTheShoalEmptyForTheNearestDockByWater() {
        Lake l = new Lake();
        assertThat(l.s.nodes().kind(l.shoal)).isEqualTo(MaterialKind.FISH);
        assertThat(l.s.nodes().amount(l.shoal)).isEqualTo(Amount.of(SHOAL_FOOD));
        assertThat(l.s.nodes().blocks(l.shoal)).as("a shoal has no block").isEmpty();
        assertThat(l.s.nodes().slotCount(l.shoal)).isEqualTo(4);
        long wood = l.s.treasury().stock(0, 1);

        int boat = l.boat(l.dockB);
        assertThat(l.s.treasury().stock(0, 1)).as("a boat costs 50 wood").isEqualTo(wood - Amount.of(50));
        int i = Handle.index(boat);
        assertThat(l.s.mobility(i)).isEqualTo(MobilityClass.NAVAL);
        int cx = (int) Math.floor(l.x(boat));
        int cz = (int) Math.floor(l.z(boat));
        assertThat(l.world.get(cx, 3, cz)).as("it steps out on water").isEqualTo(VoxelFixtures.WATER);
        assertThat(Dropsites.distance(l.s.footprintOf(l.dockB), l.x(boat), l.z(boat)))
                .as("at its dock's water side")
                .isLessThanOrEqualTo(2);
        assertThat(l.s.footprintAt(cx, cz)).isFalse();

        l.fish(boat);
        long first = -1;
        long full = -1;
        long capacity = Amount.of(20);
        long start = l.h.tick();
        long deliveredAt = -1;
        double deliveredX = 0;
        double deliveredZ = 0;
        long before = l.food();
        for (int t = 0; t < 4_000 && deliveredAt < 0; t++) {
            l.h.step();
            long carried = l.s.carry().resource(i) == FOOD ? l.s.carry().amount(i) : 0;
            if (carried > 0 && first < 0) {
                first = l.h.tick();
            }
            if (carried == capacity && full < 0) {
                full = l.h.tick();
            }
            if (l.food() > before && deliveredAt < 0) {
                deliveredAt = l.h.tick();
                deliveredX = l.x(boat);
                deliveredZ = l.z(boat);
            }
        }
        assertThat(first).as("it started fishing").isGreaterThan(start);
        assertThat(full - first).as("20 food at 0.6 a second is 667 ticks").isBetween(664L, 670L);
        assertThat(deliveredAt).as("it delivered").isGreaterThan(full);
        assertThat(l.food() - before).as("the treasury got the load, exactly").isEqualTo(capacity);
        assertThat(Dropsites.distance(l.s.footprintOf(l.dockB), deliveredX, deliveredZ))
                .as("at the dock nearer by water, though A is nearer in a straight line")
                .isLessThanOrEqualTo(Dropsites.REACH);
        assertThat(Dropsites.distance(l.s.footprintOf(l.dockA), deliveredX, deliveredZ))
                .isGreaterThan(20);
        assertThat(Dropsites.distance(l.s.footprintOf(l.dockA), SHOAL_X, SHOAL_Z))
                .as("the fixture's point: A is nearer the shoal in a straight line")
                .isLessThan(Dropsites.distance(l.s.footprintOf(l.dockB), SHOAL_X, SHOAL_Z));

        l.h.runUntil(() -> l.s.nodes().amount(l.shoal) == 0 && l.s.carry().amount(i) == 0, 6_000);
        assertThat(l.s.nodes().amount(l.shoal)).as("the shoal is empty").isZero();
        assertThat(l.food() - before)
                .as("all of it reached the treasury: 20, 20 and 10")
                .isEqualTo(Amount.of(SHOAL_FOOD));
        assertThat(l.s.treasury().gathered(0, FOOD)).isEqualTo(Amount.of(SHOAL_FOOD));
        l.h.runTicks(40);
        assertThat(l.h.queries().unit(boat).state().name())
                .as("it stands idle once the shoal is spent")
                .isEqualTo("IDLE");
        l.h.assertInvariants();
        assertThat(l.h.invariantViolations()).isEmpty();
    }

    @Test
    void theNearestDockIsByTheWaterPathAndAUnreachableOneIsNoCandidate() {
        Lake l = new Lake();
        int boat = l.boat(l.dockB);
        l.h.runTicks(2);
        int i = Handle.index(boat);
        l.s.motion().set(i, SHOAL_X - 3.5, l.s.motion().y(i), SHOAL_Z + 0.5, 0f); // west of the wall, by the shoal
        assertThat(Dropsites.nearest(l.s, 0, FOOD, l.x(boat), l.z(boat)))
                .as("by the straight line the dock east of the wall wins")
                .isEqualTo(l.dockA);
        assertThat(Docks.nearest(l.s, 0, FOOD, i))
                .as("by water the dock on the boat's own side wins")
                .isEqualTo(l.dockB);
        double[] side = Docks.waterSide(l.s, l.dockB, l.x(boat), l.z(boat));
        assertThat(side).isNotNull();
        SurfaceGrid water = l.s.surfaces(MobilityClass.NAVAL);
        int sx = (int) Math.floor(side[0]);
        int sz = (int) Math.floor(side[1]);
        assertThat(Surface.passable(water.surface(sx, sz, 0)))
                .as("the water side is a naval cell")
                .isTrue();
        assertThat(l.s.footprintAt(sx, sz)).isFalse();
        assertThat(Dropsites.dropPoint(l.s, l.dockB, l.x(boat), l.z(boat), MobilityClass.NAVAL))
                .as("the ship's drop point is that cell")
                .containsExactly(side[0], side[1]);

        l.s.motion().set(i, 60.5, l.s.motion().y(i), 30.5, 0f);
        assertThat(Docks.nearest(l.s, 0, FOOD, i))
                .as("from the east side the east dock is nearer by water")
                .isEqualTo(l.dockA);
    }

    @Test
    void theShoalCommandIsAdminOnlyAndValidated() {
        Lake l = new Lake();
        int nodes = l.s.nodes().count();
        var cell = java.util.List.of(new SpawnShoals.Cell(SHOAL_X, FLOOR, SHOAL_Z));
        l.h.submit(new PlayerSlot(0), new SpawnShoals(cell, SHOAL_FOOD));
        l.h.step();
        assertThat(l.h.results().getLast().firstReason()).isEqualTo(RejectReason.NOT_PERMITTED);
        l.h.submit(PlayerSlot.ADMIN, new SpawnShoals(java.util.List.of(), SHOAL_FOOD));
        l.h.step();
        assertThat(l.h.results().getLast().firstReason()).isEqualTo(RejectReason.INVALID_ARGUMENT);
        l.h.submit(PlayerSlot.ADMIN, new SpawnShoals(cell, 0));
        l.h.step();
        assertThat(l.h.results().getLast().firstReason()).isEqualTo(RejectReason.INVALID_ARGUMENT);
        l.h.submit(PlayerSlot.ADMIN, new SpawnShoals(cell, SpawnShoals.MAX_AMOUNT + 1));
        l.h.step();
        assertThat(l.h.results().getLast().firstReason()).isEqualTo(RejectReason.INVALID_ARGUMENT);
        assertThat(l.s.nodes().count()).as("nothing placed").isEqualTo(nodes);
    }

    @Test
    void aShoalAtTheShoreHasOnlyTheSlotsThatAreWaterForAShip() {
        Lake l = new Lake();
        l.h.submit(PlayerSlot.ADMIN, new SpawnShoals(java.util.List.of(new SpawnShoals.Cell(34, FLOOR, 20)), 50));
        l.h.step();
        assertThat(l.h.queries().nodes().getLast().freeSlots())
                .as("no ship lives: the water grid is not built for a view")
                .isEqualTo(4);
        l.boat(l.dockB);
        assertThat(l.s.hasLiveNavalUnits()).isTrue();
        assertThat(l.h.queries().nodes().getLast().freeSlots())
                .as("the slot on the land side is no naval cell")
                .isEqualTo(3);
        assertThat(l.h.queries().nodes().get(1).freeSlots())
                .as("the shoal in open water keeps its four")
                .isEqualTo(4);
    }

    @Test
    void aStartCommandSkipsLandAndDuplicateColumnsInsteadOfRefusing() {
        Lake l = new Lake();
        int nodes = l.s.nodes().count();
        var cells = java.util.List.of(
                new SpawnShoals.Cell(30, FLOOR, 10), // dry land north of the lake
                new SpawnShoals.Cell(60, FLOOR, 40),
                new SpawnShoals.Cell(60, FLOOR, 40), // named twice
                new SpawnShoals.Cell(-3, FLOOR, 40), // outside the match
                new SpawnShoals.Cell(39, FLOOR, 30)); // the wall of land across the lake
        l.h.submit(PlayerSlot.ADMIN, new SpawnShoals(cells, SHOAL_FOOD));
        l.h.step();
        assertThat(l.h.results().getLast().rejected()).isZero();
        assertThat(l.s.nodes().count()).as("one shoal of the five columns").isEqualTo(nodes + 1);
        assertThat(l.h.queries().nodes().getLast().kind()).isEqualTo(MaterialKind.FISH);
    }

    @Test
    void aLandWorkerNeverTargetsAShoalAndAShipWorksNothingElse() {
        Lake l = new Lake();
        int[] worker = new int[1];
        l.h.submit(
                PlayerSlot.ADMIN,
                new dev.strategos.core.protocol.SpawnUnits(
                        TemplateSet.WORKER, new FactionSlot(0), new Vec2d(30.5, 10.5), 1, 0));
        for (var e : l.h.step().events()) {
            if (e instanceof UnitCreated c) {
                worker[0] = c.handle();
            }
        }
        l.h.submit(P0, Gather.replace(UnitSet.of(worker[0]), SHOAL_X, FLOOR, SHOAL_Z));
        l.h.step();
        assertThat(l.h.results().getLast().firstReason())
                .as("a worker cannot gather fish")
                .isEqualTo(RejectReason.UNSUPPORTED);
        assertThat(l.s.orders().size(Handle.index(worker[0]))).isZero();

        int boat = l.boat(l.dockB);
        int bush = l.s.nodes().count();
        for (int id = 1; id <= l.s.nodes().count(); id++) {
            if (l.s.nodes().kind(id) == MaterialKind.FORAGE) {
                bush = id;
            }
        }
        assertThat(l.s.nodes().kind(bush)).as("the world's bush").isEqualTo(MaterialKind.FORAGE);
        assertThat(Shoals.mayWork(l.s, Handle.index(boat), l.shoal)).isTrue();
        assertThat(Shoals.mayWork(l.s, Handle.index(boat), bush))
                .as("a ship works no land node")
                .isFalse();
        assertThat(Shoals.mayWork(l.s, Handle.index(worker[0]), l.shoal)).isFalse();
        assertThat(Shoals.mayWork(l.s, Handle.index(worker[0]), bush)).isTrue();
        l.h.submit(P0, Gather.replace(UnitSet.of(boat), 20, FLOOR, 10));
        l.h.step();
        assertThat(l.h.results().getLast().firstReason()).isEqualTo(RejectReason.UNSUPPORTED);
    }

    @Test
    void aMatchSavedMidTripResumesWithTheSameHashAndTheSamePaths() {
        Lake live = new Lake();
        int boat = live.boat(live.dockB);
        live.fish(boat);
        int i = Handle.index(boat);
        assertThat(live.h.runUntil(() -> live.s.carry().amount(i) >= Amount.of(5), 1_500))
                .isTrue();
        // the water grid is built by now; save and restore it where the boat fishes, then again on the way home
        SimHarness restored = restoreOf(live);
        assertThat(restored.stateHash()).as("restored, the same state").isEqualTo(live.h.stateHash());
        compare(live, restored, boat, 120, true);

        assertThat(live.h.runUntil(() -> live.s.carry().amount(i) == Amount.of(20), 1_500))
                .isTrue();
        live.h.runTicks(5); // heading home with a full load
        SimHarness homeward = restoreOf(live);
        assertThat(homeward.stateHash()).isEqualTo(live.h.stateHash());
        compare(live, homeward, boat, 400, true);
        assertThat(live.food()).as("it delivered meanwhile").isGreaterThan(0);
    }

    @Test
    void aWaterGridBuiltMidTickGivesTheShipsTheSamePathsAsOneRestoredWithTheMatch() {
        Lake twin = new Lake();
        long before = twin.s.navigationBytes();
        twin.h.submit(P0, new Train(twin.dockB, BOAT));
        twin.h.runTicks(300);
        assertThat(twin.s.navigationBytes()).as("no ship yet, no water grid").isEqualTo(before);
        SimHarness restored = restoreOf(twin);
        MatchState back = KernelAccess.state(restored.core());
        int boat = 0;
        for (int t = 0; t < 200 && boat == 0; t++) { // the boat steps out, each match building its water grid then
            for (var e : twin.h.step().events()) {
                if (e instanceof UnitCreated c && twin.s.mobility(Handle.index(c.handle())) == MobilityClass.NAVAL) {
                    boat = c.handle();
                }
            }
            restored.step();
            assertThat(restored.stateHash()).as("hash at +%d", t).isEqualTo(twin.h.stateHash());
        }
        assertThat(boat).isNotZero();
        assertThat(twin.s.navigationBytes()).isGreaterThan(before);
        assertThat(back.navigationBytes())
                .as("the restored match built the same grid")
                .isEqualTo(twin.s.navigationBytes());
        twin.fish(boat);
        restored.submit(P0, Gather.replace(UnitSet.of(boat), SHOAL_X, FLOOR, SHOAL_Z));
        restored.step();
        compare(twin, restored, boat, 400, true);
    }

    @Test
    void aHouseCommittedTheTickBeforeTheFirstShipAsksIsInTheGridItBuildsAsInARestoredOne() {
        Lake probe = new Lake();
        probe.h.submit(P0, new Train(probe.dockB, BOAT));
        long spawned = -1;
        for (int t = 0; t < 600 && spawned < 0; t++) {
            for (var e : probe.h.step().events()) {
                if (e instanceof UnitCreated c && probe.s.mobility(Handle.index(c.handle())) == MobilityClass.NAVAL) {
                    spawned = probe.h.tick();
                }
            }
        }
        assertThat(spawned).isPositive();

        Lake twin = new Lake();
        twin.h.submit(P0, new Train(twin.dockB, BOAT));
        while (twin.h.tick() < spawned - 3) {
            twin.h.step();
        }
        // a house in the boat's way, at the edge of the lake, committed two ticks before the water grid is first asked
        twin.h.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/house"), new FactionSlot(0), 20, 26, 0));
        twin.h.step();
        assertThat(twin.s.hasLiveNavalUnits()).as("no ship yet").isFalse();
        SimHarness restored = restoreOf(twin);
        MatchState back = KernelAccess.state(restored.core());
        int boat = 0;
        while (boat == 0) {
            for (var e : twin.h.step().events()) {
                if (e instanceof UnitCreated c && twin.s.mobility(Handle.index(c.handle())) == MobilityClass.NAVAL) {
                    boat = c.handle();
                }
            }
            restored.step();
        }
        assertThat(back.navigationBytes()).isEqualTo(twin.s.navigationBytes());
        twin.fish(boat);
        restored.submit(P0, Gather.replace(UnitSet.of(boat), SHOAL_X, FLOOR, SHOAL_Z));
        restored.step();
        compare(twin, restored, boat, 300, true);
    }

    @Test
    void aBoatInAMaskedOpenWorldMatchRestoresThroughItsWaterHashesMidTripAsTheLiveOneRuns() {
        Lake l = new Lake(64);
        int boat = l.boat(l.dockB);
        l.fish(boat);
        l.h.runTicks(300);
        assertThat(l.s.hasNavalContent()).isTrue();
        long summaries = 0;
        long wet = 0;
        for (int p = 0; p < (l.sizeX / 16) * (SIZE / 16); p++) {
            if (l.h.queries().pageState(p) == MatchQueries.PageState.SUMMARY) {
                summaries++;
                if (l.h.queries().pageSummary(p, MobilityClass.NAVAL) != null) {
                    wet++;
                }
            }
        }
        assertThat(summaries).as("pages were evicted").isPositive();
        assertThat(wet).as("water pages among them kept a water summary").isPositive();
        SimHarness restored = restoreOf(l);
        assertThat(restored.stateHash()).isEqualTo(l.h.stateHash());
        compare(l, restored, boat, 400, true);
        MatchState back = KernelAccess.state(restored.core());
        assertThat(back.paths().unitPath(Handle.index(boat)))
                .isEqualTo(l.s.paths().unitPath(Handle.index(boat)));
    }

    @Test
    void aMatchWithoutShipsNeverBuildsTheWaterGridAndAShoalHasNoBlockAndFourFreeSlots() {
        Lake l = new Lake();
        long bytes = l.s.navigationBytes();
        int[] worker = new int[1];
        l.h.submit(
                PlayerSlot.ADMIN,
                new dev.strategos.core.protocol.SpawnUnits(
                        TemplateSet.WORKER, new FactionSlot(0), new Vec2d(30.5, 10.5), 1, 0));
        for (var e : l.h.step().events()) {
            if (e instanceof UnitCreated c) {
                worker[0] = c.handle();
            }
        }
        l.h.runTicks(200);
        assertThat(l.s.navigationBytes()).as("no ship, no water grid").isEqualTo(bytes);
        assertThat(l.s.hasLiveNavalUnits()).isFalse();
        assertThat(l.h.queries().nodes())
                .extracting(n -> n.kind())
                .containsExactly(MaterialKind.FORAGE, MaterialKind.FISH);
        assertThat(l.h.queries().nodes().get(1).blocks()).isZero();
        assertThat(l.h.queries().nodes().get(1).freeSlots()).isEqualTo(4);
        assertThat(worker[0]).isNotZero();
    }

    /** Steps both matches {@code ticks} and checks the boat is where the live one's is, and the hashes too when {@code hashes}. */
    private static void compare(Lake live, SimHarness restored, int boat, int ticks, boolean hashes) {
        MatchState back = KernelAccess.state(restored.core());
        int i = Handle.index(boat);
        for (int t = 0; t < ticks; t++) {
            live.h.step();
            restored.step();
            assertThat(back.motion().x(i))
                    .as("x at +%d", t)
                    .isEqualTo(live.s.motion().x(i));
            assertThat(back.motion().z(i))
                    .as("z at +%d", t)
                    .isEqualTo(live.s.motion().z(i));
            if (hashes) {
                assertThat(restored.stateHash()).as("hash at +%d", t).isEqualTo(live.h.stateHash());
            }
        }
    }

    private static SimHarness restoreOf(Lake live) {
        MatchSnapshot raw = live.h.core().snapshot();
        JsonElement json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, raw);
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        Map<Long, byte[]> slices = new TreeMap<>();
        Map<MobilityClass, Map<Integer, PageSummary>> summaries = new TreeMap<>();
        for (MobilityClass m : MobilityClass.values()) {
            summaries.put(m, new TreeMap<>());
        }
        MatchQueries q = live.h.queries();
        for (int p = 0; p < (live.sizeX / 16) * (SIZE / 16); p++) {
            if (q.pageState(p) == MatchQueries.PageState.RESIDENT) {
                slices.put(q.pageSliceHash(p), q.pageSlice(p));
            } else if (q.pageState(p) == MatchQueries.PageState.SUMMARY) {
                for (MobilityClass m : MobilityClass.values()) {
                    PageSummary summary = q.pageSummary(p, m);
                    if (summary != null) {
                        summaries.get(m).put(p, summary);
                    }
                }
            }
        }
        return SimHarness.restore(
                decoded,
                live.s.templates(),
                slices::get,
                (page, mobility) -> summaries.get(mobility).get(page));
    }
}
