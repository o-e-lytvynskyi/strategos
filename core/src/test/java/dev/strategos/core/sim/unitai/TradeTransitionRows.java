package dev.strategos.core.sim.unitai;

import static dev.strategos.core.sim.unitai.UnitTreeTransitionsTest.row;
import static dev.strategos.core.sim.unitai.UnitTreeTransitionsTest.workerRow;
import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.MarketRules;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.Arrived;
import dev.strategos.core.sim.BusMessage;
import dev.strategos.core.sim.OrderReceived;
import dev.strategos.core.sim.Stagger;
import dev.strategos.core.sim.Stuck;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.trade.TradeRoutes;
import dev.strategos.core.sim.unitai.UnitTreeTransitionsTest.Unit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.params.provider.Arguments;

/**
 * UNIT-02.1 for trading (ECO-13, M14 T17): the TRADING state's rows of the unit tree, run by {@link
 * UnitTreeTransitionsTest}. Two finished markets of the unit's faction stand at (0, 14) and (8, 14), 6 blocks from it,
 * the first its home and the second the far one; the unit stands at (4, 8). The rows test the machine, not the trade
 * rules (the unit is a spearman or a worker): {@code TradeGainTest} has those.
 */
final class TradeTransitionRows {
    private static final TemplateId MARKET = new TemplateId("strategos:building/market");
    /** The trading state's think period. */
    private static final int THINK = 5;

    private TradeTransitionRows() {}

    /** The home market and the far market, placed once: their handles. */
    static int[] markets(Unit u) {
        int[] found = new int[2];
        int n = 0;
        for (int handle : u.state.buildings().handles()) {
            if (MarketRules.isMarket(u.state.templates(), u.state.buildings().template(handle)) && n < 2) {
                found[n++] = handle;
            }
        }
        if (n == 2) {
            return found;
        }
        int template = Objects.requireNonNull(u.state.templates().byId(MARKET)).netIndex();
        Blueprint b = Objects.requireNonNull(u.state.templates().blueprint(template));
        return new int[] {
            u.state.placeComplete(template, 0, Footprint.of(b, 0, 14, 0), 1),
            u.state.placeComplete(template, 0, Footprint.of(b, 8, 14, 0), 1)
        };
    }

    /** The unit in TRADING, as a save restores it: its trade order and route, outbound, the far market's door its place. */
    static void start(Unit u) {
        int[] m = markets(u);
        double[] door = {11.5, 13.5};
        u.state.orders().replace(u.index(), OrderKind.TRADE, door[0], door[1], 0, m[0], m[1]);
        u.state.ai().set(u.index(), UnitAi.TRADING);
        u.state.play().trade().start(u.handle, m[0], m[1]);
    }

    /** A trade order between the two markets, set as its rule sets it, then announced. */
    static BusMessage newTrade(Unit u) {
        int[] m = markets(u);
        u.state.orders().replace(u.index(), OrderKind.TRADE, 11.5, 13.5, 0, m[0], m[1]);
        return new OrderReceived(u.handle);
    }

    /** The trade order waiting inside the house, announced as the release does: the unit is out of the store. */
    private static BusMessage releasedToTrade(Unit u) {
        BusMessage message = newTrade(u);
        u.state.garrison().remove(u.index());
        return message;
    }

    private static void tradeKept(Unit u) {
        assertThat(u.state.orders().kind(u.index())).isEqualTo(OrderKind.TRADE);
        assertThat(u.state.play().trade().has(u.handle)).as("a route").isTrue();
        assertThat(u.finished).isEmpty();
    }

    /** A tick on which the unit thinks, after {@code change}: the ticks before it leave the row's start as it is. */
    private static BusMessage thinkAfter(Unit u, Runnable change) {
        while (!Stagger.selects(u.h.tick() + 1, u.index(), THINK)) {
            u.h.step();
        }
        change.run();
        return null;
    }

    /** The unit stands at the door of the market it walks to. */
    private static void atTheDoor(Unit u) {
        u.place(u.handle, u.state.orders().targetX(u.index()), u.state.orders().targetZ(u.index()));
    }

    private static void turnedRound(Unit u) {
        assertThat(u.state.orders().kind(u.index())).isEqualTo(OrderKind.TRADE);
        assertThat(u.state.play().trade().leg(u.handle)).as("the other leg").isEqualTo(TradeRoutes.BACK);
        assertThat(u.state.play().trade().cargo(u.handle))
                .as("the trip's gain loaded: markets 8 blocks apart earn round(5 · 64 / 1000), nothing")
                .isZero();
        assertThat(u.state.orders().targetX(u.index()))
                .as("walking to the home market's door")
                .isLessThan(8);
        assertThat(u.finished).isEmpty();
    }

    private static Stream<Arguments> startingFrom() {
        List<Arguments> out = new ArrayList<>();
        for (StateId from : List.of(
                UnitAi.IDLE,
                UnitAi.WALKING,
                UnitAi.WALKING_AND_FIGHTING,
                UnitAi.FLEEING,
                UnitAi.APPROACHING,
                UnitAi.ATTACKING,
                UnitAi.CHASING,
                UnitAi.FOLLOW_WALKING,
                UnitAi.FOLLOW_WAITING,
                UnitAi.GATHER_APPROACHING,
                UnitAi.GATHERING,
                UnitAi.GATHER_RETURNING,
                UnitAi.BUILD_APPROACHING,
                UnitAi.BUILDING,
                UnitAi.BURN_APPROACHING,
                UnitAi.BURNING,
                UnitAi.GARRISON_APPROACHING,
                UnitAi.CAPTURE_APPROACHING,
                UnitAi.CAPTURING,
                UnitAi.ABILITY,
                UnitAi.FORMATION_MARCHING,
                UnitAi.FORMATION_HOLDING,
                UnitAi.GUARDING,
                UnitAi.GUARD_STANDING)) {
            out.add(workerRow(
                    "a trade order from " + from + " walks to the far market",
                    from,
                    TradeTransitionRows::newTrade,
                    UnitAi.TRADING,
                    TradeTransitionRows::tradeKept));
        }
        out.add(workerRow(
                "let out with a trade order waiting walks to the far market",
                UnitAi.GARRISONED,
                TradeTransitionRows::releasedToTrade,
                UnitAi.TRADING,
                TradeTransitionRows::tradeKept));
        out.add(row(
                "unpacking aborted by trade walks to the far market",
                UnitAi.UNPACKING,
                TradeTransitionRows::newTrade,
                UnitAi.TRADING,
                TradeTransitionRows::tradeKept));
        out.add(row(
                "unpacked non-deploy trade walks to the far market",
                UnitAi.UNPACKED,
                u -> {
                    int spearman = Objects.requireNonNull(u.state.templates().byId(TemplateSet.INFANTRY))
                            .netIndex();
                    u.state.identity().set(u.index(), spearman, 0);
                    return newTrade(u);
                },
                UnitAi.TRADING,
                TradeTransitionRows::tradeKept));
        out.add(row(
                "packing finishes into trading for trade",
                UnitAi.PACKING,
                u -> {
                    newTrade(u);
                    u.state.ai().setData(u.index(), (int) u.h.tick() + 1, 0);
                    return null;
                },
                UnitAi.TRADING,
                TradeTransitionRows::tradeKept));
        return out.stream();
    }

    static Stream<Arguments> rows() {
        StateId trading = UnitAi.TRADING;
        List<Arguments> out = new ArrayList<>(startingFrom().toList());
        FormationTransitionRows.addOwnOrders(out, trading);
        out.add(workerRow(
                "a guard order while trading",
                trading,
                GuardTransitionRows::newGuard,
                UnitAi.GUARDING,
                UnitTreeTransitionsTest.kept(OrderKind.GUARD)));
        out.add(workerRow(
                "a formation order while trading",
                trading,
                FormationTransitionRows::newFormation,
                UnitAi.FORMATION_MARCHING,
                UnitTreeTransitionsTest.kept(OrderKind.FORMATION)));
        out.add(workerRow(
                "a blow is run from",
                trading,
                UnitTreeTransitionsTest::blow,
                UnitAi.FLEEING,
                UnitTreeTransitionsTest.kept(OrderKind.FLEE)));
        out.add(workerRow(
                "a trade order while trading starts the route afresh",
                trading,
                TradeTransitionRows::newTrade,
                trading,
                TradeTransitionRows::tradeKept));
        out.add(workerRow(
                "arriving short of the market walks on",
                trading,
                u -> new Arrived(u.handle),
                trading,
                TradeTransitionRows::tradeKept));
        out.add(workerRow(
                "arriving at the door banks nothing on the first leg, loads and turns round",
                trading,
                u -> {
                    atTheDoor(u);
                    return new Arrived(u.handle);
                },
                trading,
                u -> {
                    turnedRound(u);
                    assertThat(u.state.treasury().traded(0, 3))
                            .as("zero on the first leg")
                            .isZero();
                }));
        out.add(workerRow(
                "within reach of the door turns round (a tick)",
                trading,
                u -> thinkAfter(u, () -> atTheDoor(u)),
                trading,
                TradeTransitionRows::turnedRound));
        out.add(workerRow(
                "arriving back banks the cargo and turns round again",
                trading,
                u -> {
                    atTheDoor(u);
                    u.state.play().trade().turn(u.handle, 20_000);
                    u.state.orders().setPlace(u.index(), 3.5, 13.5);
                    u.place(u.handle, 3.5, 13.5);
                    return new Arrived(u.handle);
                },
                trading,
                u -> {
                    assertThat(u.state.treasury().traded(0, 3))
                            .as("the cargo banked")
                            .isEqualTo(20_000);
                    assertThat(u.state.play().trade().leg(u.handle)).isEqualTo(TradeRoutes.OUT);
                    assertThat(u.state.play().trade().cargo(u.handle))
                            .as("the next trip's gain")
                            .isZero();
                }));
        out.add(workerRow(
                "a market no longer finished ends the order (a tick)",
                trading,
                u -> thinkAfter(u, () -> u.state.buildings().setState(markets(u)[1], BuildingStore.CONSTRUCTING, 0)),
                UnitAi.IDLE,
                u -> {
                    assertThat(u.state.play().trade().has(u.handle))
                            .as("the route is gone")
                            .isFalse();
                    UnitTreeTransitionsTest.orderFinished(false).accept(u);
                }));
        out.add(workerRow(
                "a market the trader cannot reach fails the order",
                trading,
                u -> new Stuck(u.handle, Stuck.GIVE_UP),
                UnitAi.IDLE,
                UnitTreeTransitionsTest.orderFinished(true)));
        out.add(workerRow(
                "a rung short of the last is nothing",
                trading,
                u -> new Stuck(u.handle, Stuck.GIVE_UP - 1),
                trading,
                TradeTransitionRows::tradeKept));
        return out.stream();
    }
}
