package dev.strategos.core.sim.naval;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.DeleteUnits;
import dev.strategos.core.protocol.Load;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.protocol.Stop;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.Unload;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.Notice;
import dev.strategos.core.sim.Stuck;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.testkit.SimHarness;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The M14 part-checkpoint fixes of UNIT-08: a unit waiting for its hull is told no "order failed" and counts no given-up
 * order (1); a voyage's note dies with its last cargo (2) and survives a restore (2b); released cargo resumes the orders
 * queued behind its boarding order (3).
 */
class CarrierPartFixTest {
    private static final int ISLAND_X = 65;
    private static final int ISLAND_Z = 40;

    private static long stuckNotices(SimHarness h) {
        return h.events(Notice.class).stream()
                .filter(e -> e.kind() == NoticeKind.STUCK)
                .count();
    }

    @Test
    void aUnitWaitingForItsHullKeepsItsOrderAndIsToldNoOrderFailedWhenTheLadderGivesUp() {
        NavalScene n = new NavalScene();
        MatchState s = n.s;
        int transport = n.train(NavalScene.TRANSPORT);
        int[] soldiers = n.units(TemplateSet.INFANTRY, 0, 28, 12, 6);
        int hull = Handle.index(transport);
        s.motion().set(hull, 75.5, s.motion().y(hull), 50.5, 0f); // the hull lies far round the wall
        n.h.submit(NavalScene.P0, new Load(UnitSet.of(soldiers), transport));
        n.h.runTicks(40); // the squad is at the landing cell, the hull still sailing in
        assertThat(s.orders().size(hull)).as("the hull is under way").isPositive();
        for (int unit : soldiers) {
            int i = Handle.index(unit);
            assertThat(s.orders().size(i)).as("boarding").isEqualTo(1);
            Stuck.giveUp(s, i, unit, "no way nearer its place; the order failed");
            assertThat(s.orders().size(i))
                    .as("the waiting unit keeps its order")
                    .isEqualTo(1);
        }
        assertThat(stuckNotices(n.h))
                .as("no STUCK notice while the orders live")
                .isZero();
        assertThat(s.scratch().rungs()[Stuck.GIVE_UP])
                .as("no given-up order counted")
                .isZero();

        n.h.submit(NavalScene.P0, new Stop(UnitSet.of(transport)));
        n.h.step(); // the hull sails nowhere: it is not coming to this shore
        int i = Handle.index(soldiers[0]);
        Stuck.giveUp(s, i, soldiers[0], "no way nearer its place; the order failed");
        assertThat(s.orders().size(i)).as("now the order fails").isZero();
        assertThat(s.outputs().stream()
                        .filter(e -> e instanceof Notice notice && notice.kind() == NoticeKind.STUCK)
                        .count())
                .as("told once")
                .isEqualTo(1);
        assertThat(s.scratch().rungs()[Stuck.GIVE_UP]).isEqualTo(1);
    }

    @Test
    void aLoadWhoseHullSailsInBoardsWithNoStuckNoticeAndNoGivenUpCount() {
        NavalScene n = new NavalScene();
        MatchState s = n.s;
        int transport = n.train(NavalScene.TRANSPORT);
        int[] soldiers = n.units(TemplateSet.INFANTRY, 0, 28, 12, 6);
        int hull = Handle.index(transport);
        s.motion().set(hull, 75.5, s.motion().y(hull), 50.5, 0f);
        n.h.submit(NavalScene.P0, new Load(UnitSet.of(soldiers), transport));
        n.h.step();
        assertThat(n.h.runUntil(() -> s.garrison().count(transport) == 6, 3_000))
                .as("all six boarded")
                .isTrue();
        assertThat(stuckNotices(n.h)).isZero();
        assertThat(s.scratch().rungs()[Stuck.GIVE_UP]).isZero();
    }

    private static final class Voyage {
        final NavalScene n = new NavalScene();
        final int transport = n.train(NavalScene.TRANSPORT);
        final int[] soldiers = n.units(TemplateSet.INFANTRY, 0, 28, 12, 10);

        Voyage() {
            n.h.submit(NavalScene.P0, new Load(UnitSet.of(soldiers), transport));
            n.h.step();
            assertThat(n.h.runUntil(() -> n.s.garrison().count(transport) == 10, 3_000))
                    .isTrue();
        }

        long unloadFailures(SimHarness h) {
            return h.events(Notice.class).stream()
                    .filter(e -> e.kind() == NoticeKind.ORDER_FAILED && e.handle() == transport)
                    .count();
        }
    }

    @Test
    void aVoyagesNoteDoesNotOutliveItsCargoSoLaterCargoIsNotToldAFalseUnload() {
        Voyage v = new Voyage();
        MatchState s = v.n.s;
        v.n.h.submit(NavalScene.P0, new Unload(v.transport, ISLAND_X, ISLAND_Z));
        v.n.h.runTicks(60); // under way: the voyage is noted
        v.n.h.submit(NavalScene.P0, new DeleteUnits(UnitSet.of(v.soldiers)));
        v.n.h.step();
        assertThat(s.garrison().count(v.transport)).as("the cargo is gone").isZero();
        assertThat(s.garrison().unloadingCarriers()).as("and with it the note").isEmpty();
        v.n.h.submit(NavalScene.P0, Move.replace(UnitSet.of(v.transport), new Vec2d(28.5, 21)));
        v.n.h.runTicks(300);
        int[] fresh = v.n.units(TemplateSet.INFANTRY, 0, 28, 12, 3);
        v.n.h.submit(NavalScene.P0, new Load(UnitSet.of(fresh), v.transport));
        v.n.h.step();
        assertThat(v.n.h.runUntil(() -> s.garrison().count(v.transport) == 3, 3_000))
                .isTrue();
        v.n.h.runTicks(20);
        assertThat(v.unloadFailures(v.n.h)).as("no false unload failure").isZero();
    }

    @Test
    void aMatchRestoredJustBeforeAnUnloadOrderIsReplacedTellsTheSameNoticesAsTheOneItWasSavedFrom() {
        Voyage v = new Voyage();
        v.n.h.submit(NavalScene.P0, new Unload(v.transport, ISLAND_X, ISLAND_Z));
        v.n.h.runTicks(60);
        SimHarness back = v.n.restored();
        UnitSet hull = UnitSet.of(v.transport);
        v.n.h.submit(NavalScene.P0, Move.replace(hull, new Vec2d(20, 24)));
        back.submit(NavalScene.P0, Move.replace(hull, new Vec2d(20, 24)));
        v.n.h.runTicks(5);
        back.runTicks(5);
        assertThat(v.unloadFailures(v.n.h)).as("the saved match tells it").isEqualTo(1);
        assertThat(v.unloadFailures(back)).as("so does the restored one").isEqualTo(1);
        assertThat(back.stateHash()).isEqualTo(v.n.h.stateHash());
    }

    @Test
    void aRestoreNotesAVoyageWhoseHullIsAtItsShoreWithSomeoneStillAboard() {
        Voyage v = new Voyage();
        MatchState s = v.n.s;
        int hull = Handle.index(v.transport);
        double x = s.motion().x(hull);
        double z = s.motion().z(hull);
        // the state step() leaves when someone had no cell ashore: the voyage's order at the hull's own place, cargo
        // aboard, noted; the note is not saved, so a restore must find it again
        s.orders()
                .replace(
                        hull,
                        OrderKind.MOVE,
                        x,
                        z,
                        0,
                        Carriers.UNLOAD_SLOT,
                        0,
                        List.of(new Vec2d(ISLAND_X + 0.5, ISLAND_Z + 0.5), new Vec2d(x, z)));
        s.garrison().forgetUnloading(v.transport);
        Carriers.reseed(s);
        assertThat(s.garrison().unloadingCarriers())
                .as("at its shore with cargo aboard, as step() noted it")
                .containsExactly(v.transport);
    }

    @Test
    void cargoReleasedAshoreWalksOnTowardTheGoalThenResumesTheOrdersQueuedBehindItsBoardingOrder() {
        Voyage v = new Voyage();
        MatchState s = v.n.s;
        double queuedX = 70;
        double queuedZ = 38;
        int unit = v.soldiers[0];
        int i = Handle.index(unit);
        assertThat(s.orders().queue(i, OrderKind.MOVE, queuedX, queuedZ, 0, 0)).isTrue();
        v.n.h.submit(NavalScene.P0, new Unload(v.transport, ISLAND_X, ISLAND_Z));
        v.n.h.step();
        assertThat(v.n.h.runUntil(() -> s.garrison().count(v.transport) == 0, 6_000))
                .isTrue();
        List<Integer> kinds = new java.util.ArrayList<>();
        for (int k = 0; k < s.orders().size(i); k++) {
            kinds.add(s.orders().order(i, k).kind());
        }
        assertThat(kinds)
                .as("the walk to the goal, then the queued order")
                .containsExactly(OrderKind.MOVE, OrderKind.MOVE);
        assertThat(s.orders().order(i, 0).x()).isEqualTo(ISLAND_X + 0.5);
        assertThat(s.orders().order(i, 1).x()).isEqualTo(queuedX);
        v.n.h.runTicks(600);
        assertThat(v.n.x(unit)).as("it went on to the queued place").isBetween(queuedX - 2, queuedX + 2);
        assertThat(v.n.z(unit)).isBetween(queuedZ - 2, queuedZ + 2);
    }
}
