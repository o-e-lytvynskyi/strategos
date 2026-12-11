package dev.strategos.core.sim.naval;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.DeleteUnits;
import dev.strategos.core.protocol.Load;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.Unload;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.ExternalDamage;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.Notice;
import dev.strategos.core.sim.UnitDied;
import dev.strategos.core.testkit.SimHarness;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * UNIT-08 in L1: ten land units board a transport, an eleventh is refused, the hull sails round the island's lake to the
 * island and puts all ten ashore at its landing (1); a sunk transport takes its cargo with it, each death recorded
 * (2); a match saved mid voyage resumes with the same hash each tick and the same landing (3); a transport takes no
 * unit of another faction, a ship or a unit already inside a holder (4).
 */
class TransportTest {
    private static final TemplateId INFANTRY = TemplateSet.INFANTRY;
    private static final TemplateId HERO = new TemplateId("strategos:unit/hero_strategos");
    private static final int ISLAND_X = 65;
    private static final int ISLAND_Z = 40;

    /** Ten foot soldiers on the north shore, a transport at the dock. */
    private static final class Crossing {
        final NavalScene n = new NavalScene();
        final int transport = n.train(NavalScene.TRANSPORT);
        final int[] soldiers = n.units(INFANTRY, 0, 28, 12, 11);

        UnitSet all() {
            return UnitSet.of(soldiers);
        }

        UnitSet ten() {
            return UnitSet.of(java.util.Arrays.copyOf(soldiers, 10));
        }

        boolean aboard(int unit) {
            return n.s.garrison().buildingOf(Handle.index(unit)) == transport;
        }

        void load() {
            n.h.submit(NavalScene.P0, new Load(ten(), transport));
            n.h.step();
            assertThat(n.h.runUntil(() -> n.s.garrison().count(transport) == 10, 3_000))
                    .as("ten boarded")
                    .isTrue();
        }
    }

    @Test
    void tenBoardTheElevenththIsRefusedTheHullSailsRoundTheWallAndPutsTenAshoreOnTheIsland() {
        Crossing c = new Crossing();
        MatchState s = c.n.s;
        assertThat(Carriers.capacity(s, c.transport)).isEqualTo(10);

        c.n.h.submit(NavalScene.P0, new Load(c.all(), c.transport));
        c.n.h.step();
        CommandResult load = last(c.n.h);
        assertThat(load.accepted()).as("ten boarded, the eleventh was refused").isEqualTo(10);
        assertThat(load.rejected()).isEqualTo(1);
        assertThat(load.firstReason()).isEqualTo(RejectReason.BLOCKED);
        assertThat(c.n.h.runUntil(() -> s.garrison().count(c.transport) == 10, 3_000))
                .as("ten boarded")
                .isTrue();
        for (int k = 0; k < 10; k++) {
            assertThat(c.aboard(c.soldiers[k])).as("soldier %d aboard", k).isTrue();
        }
        assertThat(c.aboard(c.soldiers[10])).isFalse();
        assertThat(s.garrison().carried(Handle.index(c.soldiers[0]))).isTrue();
        assertThat(s.garrison().holders()).as("no building holds anyone").isEmpty();
        assertThat(s.garrison().carriers()).containsExactly(c.transport);
        c.n.h.assertInvariants();

        c.n.h.submit(NavalScene.P0, new Unload(c.transport, ISLAND_X, ISLAND_Z));
        c.n.h.step();
        assertThat(last(c.n.h).accepted()).isEqualTo(1);
        double farthest = 0;
        for (int t = 0; t < 6_000 && s.garrison().count(c.transport) > 0; t++) {
            c.n.h.step();
            farthest = Math.max(farthest, c.n.z(c.transport));
        }
        assertThat(s.garrison().count(c.transport)).as("everyone stepped out").isZero();
        assertThat(farthest).as("it sailed round the wall by the channel").isGreaterThanOrEqualTo(57);
        for (int k = 0; k < 10; k++) {
            int unit = c.soldiers[k];
            assertThat(s.entities().isAlive(unit)).as("soldier %d alive", k).isTrue();
            assertThat(c.n.x(unit)).as("soldier %d x on the island's reach", k).isBetween(55.0, 75.0);
            assertThat(c.n.z(unit)).as("soldier %d z", k).isBetween(30.0, 50.0);
            assertThat(c.n.world.get((int) c.n.x(unit), FLOOR_BLOCK, (int) c.n.z(unit)))
                    .as("soldier %d is on land", k)
                    .isNotEqualTo(dev.strategos.core.testkit.VoxelFixtures.WATER);
        }
        assertThat(s.garrison().empty()).isTrue();
        assertThat(c.n.h.queries().unit(c.soldiers[0]).state().name()).isNotEqualTo("GARRISONED");
        c.n.h.runTicks(200);
        c.n.h.assertInvariants();
        assertThat(c.n.h.invariantViolations()).isEmpty();
    }

    private static final int FLOOR_BLOCK = 3;

    @Test
    void aSunkTransportKillsEveryoneAboardAndEachDeathIsRecorded() {
        Crossing c = new Crossing();
        MatchState s = c.n.s;
        c.load();
        int before = s.population().used(0);
        int[] cargo = s.garrison().occupants(c.transport);
        c.n.h.damage(new ExternalDamage(c.transport, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        c.n.h.step();
        assertThat(s.entities().isAlive(c.transport)).isFalse();
        List<UnitDied> deaths = c.n.h.events(UnitDied.class);
        assertThat(deaths).extracting(UnitDied::handle).contains(c.transport).contains(boxed(cargo));
        assertThat(deaths).hasSize(11);
        for (int unit : cargo) {
            assertThat(s.entities().isAlive(unit)).isFalse();
        }
        assertThat(s.garrison().empty()).isTrue();
        assertThat(s.population().used(0)).as("their population is given back").isEqualTo(before - 11);
        assertThat(s.matchStats().unitsLost(0)).isEqualTo(11);
        assertThat(c.n.h.events(Notice.class).stream().filter(e -> e.kind() == NoticeKind.UNIT_LOST))
                .as("a sinking in battle tells of every loss")
                .hasSize(11);
        assertThat(c.n.s.entities().isAlive(c.soldiers[10]))
                .as("the eleventh was ashore")
                .isTrue();
        c.n.h.runTicks(40);
        c.n.h.assertInvariants();
    }

    private static Integer[] boxed(int[] values) {
        return java.util.Arrays.stream(values).boxed().toArray(Integer[]::new);
    }

    @Test
    void aMatchSavedMidVoyageResumesWithTheSameHashEachTickAndTheSameLanding() {
        Crossing c = new Crossing();
        MatchState s = c.n.s;
        c.load();
        c.n.h.submit(NavalScene.P0, new Unload(c.transport, ISLAND_X, ISLAND_Z));
        c.n.h.runTicks(150); // under way
        assertThat(s.garrison().count(c.transport)).isEqualTo(10);
        SimHarness restored = c.n.restored();
        MatchState back = KernelAccess.state(restored.core());
        assertThat(restored.stateHash()).as("restored, the same state").isEqualTo(c.n.h.stateHash());
        assertThat(back.garrison().count(c.transport)).isEqualTo(10);
        int hull = Handle.index(c.transport);
        int steps = 0;
        while (s.garrison().count(c.transport) > 0 && steps++ < 6_000) {
            c.n.h.step();
            restored.step();
            assertThat(restored.stateHash()).as("hash at +%d", steps).isEqualTo(c.n.h.stateHash());
        }
        assertThat(back.garrison().count(c.transport)).isZero();
        assertThat(back.motion().x(hull)).isEqualTo(s.motion().x(hull));
        for (int k = 0; k < 10; k++) {
            int i = Handle.index(c.soldiers[k]);
            assertThat(back.motion().x(i)).as("x of %d", k).isEqualTo(s.motion().x(i));
            assertThat(back.motion().z(i)).as("z of %d", k).isEqualTo(s.motion().z(i));
        }
        for (int t = 0; t < 100; t++) {
            c.n.h.step();
            restored.step();
        }
        assertThat(restored.stateHash()).isEqualTo(c.n.h.stateHash());
    }

    @Test
    void aTransportTakesNeitherAnotherFactionsUnitNorAShipNorOneAlreadyAboard() {
        Crossing c = new Crossing();
        int other = c.n.train(NavalScene.TRANSPORT);
        c.load();
        int[] foes = c.n.units(INFANTRY, 1, 60, 12, 1); // far from the ten, and ashore
        c.n.h.submit(PlayerSlot.ADMIN, new Load(UnitSet.of(foes[0]), c.transport));
        c.n.h.step();
        assertThat(last(c.n.h).firstReason()).as("an enemy cannot board").isEqualTo(RejectReason.NOT_OWNER);
        c.n.h.submit(NavalScene.P0, new Load(UnitSet.of(other), c.transport));
        c.n.h.step();
        assertThat(last(c.n.h).firstReason()).as("a ship cannot board").isEqualTo(RejectReason.NOT_PERMITTED);
        c.n.h.submit(NavalScene.P0, new Load(c.ten(), c.n.s.buildings().handles()[0]));
        c.n.h.step();
        assertThat(last(c.n.h).firstReason()).as("a building is no transport").isEqualTo(RejectReason.UNKNOWN_TARGET);
        c.n.h.submit(NavalScene.P0, new Load(UnitSet.of(c.soldiers[0]), c.transport));
        c.n.h.step();
        assertThat(last(c.n.h).firstReason()).as("it is aboard already").isEqualTo(RejectReason.INVALID_ARGUMENT);
        c.n.h.submit(NavalScene.P0, new Unload(other, ISLAND_X, ISLAND_Z));
        c.n.h.step();
        assertThat(last(c.n.h).firstReason()).as("nobody aboard to unload").isEqualTo(RejectReason.INVALID_ARGUMENT);
        c.n.h.submit(NavalScene.P0, new Unload(c.transport, -4, 3));
        c.n.h.step();
        assertThat(last(c.n.h).firstReason()).isEqualTo(RejectReason.OUT_OF_BOUNDS);
    }

    @Test
    void unitsWaitingAtTheLandingFreeThemselvesWhenTheirHullIsSentElsewhere() {
        Crossing c = new Crossing();
        MatchState s = c.n.s;
        c.n.h.submit(NavalScene.P0, new Load(c.ten(), c.transport));
        c.n.h.runTicks(10); // the hull is still sailing to the landing
        c.n.h.submit(NavalScene.P0, Move.replace(UnitSet.of(c.transport), new Vec2d(70, 55)));
        boolean freed = c.n.h.runUntil(
                () -> {
                    for (int k = 0; k < 10; k++) {
                        if (s.orders().size(Handle.index(c.soldiers[k])) > 0) {
                            return false;
                        }
                    }
                    return true;
                },
                1_500);
        assertThat(freed).as("every boarding order ended, in a bounded time").isTrue();
        assertThat(s.garrison().count(c.transport)).isZero();
        c.n.h.assertInvariants();
    }

    @Test
    void aSecondLoadWhileTheFirstGroupApproachesSharesTheHullsRoomAndTheOverflowIsRefused() {
        NavalScene n = new NavalScene();
        int transport = n.train(NavalScene.TRANSPORT);
        int[] first = n.units(INFANTRY, 0, 28, 12, 6);
        int[] second = n.units(INFANTRY, 0, 28, 12, 8);
        n.h.submit(NavalScene.P0, new Load(UnitSet.of(first), transport));
        n.h.step();
        assertThat(last(n.h).accepted()).isEqualTo(6);
        n.h.runTicks(10);
        n.h.submit(NavalScene.P0, new Load(UnitSet.of(second), transport));
        n.h.step();
        CommandResult again = last(n.h);
        assertThat(again.accepted()).as("room for four more").isEqualTo(4);
        assertThat(again.rejected()).isEqualTo(4);
        assertThat(again.firstReason()).isEqualTo(RejectReason.BLOCKED);
        assertThat(n.h.runUntil(() -> n.s.garrison().count(transport) == 10, 3_000))
                .as("six and four boarded")
                .isTrue();
        n.h.runTicks(200);
        assertThat(n.s.garrison().count(transport)).as("never more than ten").isEqualTo(10);
        n.h.assertInvariants();
    }

    @Test
    void deletingALoadedTransportCountsNoLossAndTellsNothingButARegicideHeroAboardRefusesIt() {
        Crossing c = new Crossing();
        MatchState s = c.n.s;
        c.load();
        int[] cargo = s.garrison().occupants(c.transport);
        int lost = s.matchStats().unitsLost(0);
        c.n.h.submit(NavalScene.P0, new DeleteUnits(UnitSet.of(c.transport)));
        c.n.h.step();
        assertThat(last(c.n.h).accepted()).isEqualTo(1);
        assertThat(s.entities().isAlive(c.transport)).isFalse();
        for (int unit : cargo) {
            assertThat(s.entities().isAlive(unit)).isFalse();
        }
        assertThat(c.n.h.events(UnitDied.class)).extracting(UnitDied::handle).contains(boxed(cargo));
        assertThat(c.n.h.events(UnitDied.class)).allMatch(e -> e.attacker() == Handle.NONE);
        assertThat(s.matchStats().unitsLost(0)).as("a deletion is no loss").isEqualTo(lost);
        assertThat(c.n.h.events(Notice.class)).noneMatch(e -> e.kind() == NoticeKind.UNIT_LOST);

        NavalScene r = new NavalScene(Victory.REGICIDE);
        int boat = r.train(NavalScene.TRANSPORT);
        int hero = r.units(HERO, 0, 28, 12, 1)[0];
        r.units(HERO, 1, 80, 80, 1);
        r.h.submit(NavalScene.P0, new Load(UnitSet.of(hero), boat));
        r.h.step();
        assertThat(r.h.runUntil(() -> r.s.garrison().count(boat) == 1, 3_000)).isTrue();
        r.h.submit(NavalScene.P0, new DeleteUnits(UnitSet.of(boat)));
        r.h.step();
        CommandResult refused = last(r.h);
        assertThat(refused.outcome()).isEqualTo(CommandOutcome.REJECTED);
        assertThat(refused.firstReason()).as("as the hero's own deletion").isEqualTo(RejectReason.UNSUPPORTED);
        assertThat(r.s.entities().isAlive(boat)).isTrue();
        assertThat(r.s.entities().isAlive(hero)).isTrue();
    }

    @Test
    void anUnloadVoyageReplacedOnTheWayLeavesTheCargoAboardAndTellsTheFaction() {
        Crossing c = new Crossing();
        MatchState s = c.n.s;
        c.load();
        c.n.h.submit(NavalScene.P0, new Unload(c.transport, ISLAND_X, ISLAND_Z));
        c.n.h.runTicks(60);
        assertThat(c.n.h.events(Notice.class)).noneMatch(e -> e.kind() == NoticeKind.ORDER_FAILED);
        c.n.h.submit(NavalScene.P0, Move.replace(UnitSet.of(c.transport), new Vec2d(20, 24)));
        c.n.h.runTicks(10);
        assertThat(c.n.h.events(Notice.class))
                .filteredOn(e -> e.kind() == NoticeKind.ORDER_FAILED && e.handle() == c.transport)
                .hasSize(1)
                .allMatch(e -> e.faction().value() == 0 && e.detail().equals("unload"));
        c.n.h.runTicks(600);
        assertThat(s.garrison().count(c.transport)).as("still aboard").isEqualTo(10);
        assertThat(c.n.h.events(Notice.class).stream()
                        .filter(e -> e.kind() == NoticeKind.ORDER_FAILED && e.handle() == c.transport))
                .as("told once")
                .hasSize(1);
    }

    @Test
    void cargoRidesWithItsHullSoItSeesFromTheHullAsAGarrisonSeesFromItsBuilding() {
        Crossing c = new Crossing();
        MatchState s = c.n.s;
        c.load();
        c.n.h.submit(NavalScene.P0, new Unload(c.transport, ISLAND_X, ISLAND_Z));
        c.n.h.runTicks(60);
        assertThat(s.garrison().count(c.transport)).isEqualTo(10);
        for (int unit : s.garrison().occupants(c.transport)) {
            assertThat(c.n.x(unit)).isEqualTo(c.n.x(c.transport));
            assertThat(c.n.z(unit)).isEqualTo(c.n.z(c.transport));
        }
        assertThat(c.n.x(c.transport)).as("the hull is under way").isGreaterThan(30);
    }

    @Test
    void aUnitBehindTheWaterFromTheLandingDoesNotBoardWithoutWalkingThere() {
        Crossing c = new Crossing();
        MatchState s = c.n.s;
        int ti = Handle.index(c.transport);
        int unit = c.soldiers[0];
        int i = Handle.index(unit);
        s.motion().set(ti, 28.5, s.motion().y(ti), 20.5, 0f);
        s.motion()
                .set(i, 33.5, s.motion().y(i), 20.5, 0f); // five blocks along the water's edge: not at the landing cell
        assertThat(Carriers.near(s, i, c.transport, 28.5, 19.5)).isFalse();
        s.motion().set(i, 29.5, s.motion().y(i), 18.5, 0f);
        assertThat(Carriers.near(s, i, c.transport, 28.5, 19.5)).isTrue();
        s.motion().set(ti, 40.5, s.motion().y(ti), 40.5, 0f);
        assertThat(Carriers.near(s, i, c.transport, 28.5, 19.5))
                .as("the hull is elsewhere")
                .isFalse();
    }

    private static CommandResult last(SimHarness h) {
        List<CommandResult> all = h.results();
        return all.get(all.size() - 1);
    }
}
