package dev.strategos.core.sim.econ;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonObject;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.MarketRules;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.Stop;
import dev.strategos.core.protocol.Trade;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.Attacked;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.ExternalDamage;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.build.BuildingLife;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.trade.Gains;
import dev.strategos.core.sim.trade.TradeRoutes;
import dev.strategos.core.sim.unitai.UnitAi;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * ECO-13 in L1 (M14 T17): a trip earns {@code round(g · d² / 1000)} whole units, a quarter more between allied markets,
 * over eight distances, rounding half up (1); a trader's round trips bank exactly that at every arrival after the first
 * leg, in the treasury's traded flow, own and allied (2); the order is refused for a non-trader, a market of a stranger,
 * an unfinished one, no market of one's own and a pair under 32 blocks, the home being the nearest own market that is far
 * enough (3); a trader's death loses its cargo with every counter holding (4); a far market destroyed or turned to a
 * stranger's, or any other order, ends the route (5); and the routes save, restore strictly and hash only while there are
 * some (6).
 */
class TradeGainTest {
    private static final TemplateId MARKET = new TemplateId("strategos:building/market");
    private static final TemplateId TRADER = new TemplateId("strategos:unit/trader");
    private static final PlayerSlot P1 = new PlayerSlot(1);
    private static final int IRON = 3;
    private static final int[] DISTANCES = {32, 40, 48, 64, 80, 100, 128, 160};
    private static final int ROW_Z = 20;
    private static final int HOME_X = 10;

    /**
     * The built-in set with the market's territory decay off: the markets of these scenes stand far from any centre,
     * where decay would hand them to Gaia after about a hundred seconds, ending the routes the tests run for longer.
     */
    private static final TemplateSet NO_DECAY = EconScene.edited((id, json) -> {
        if (id.equals(MARKET)) {
            json.getAsJsonObject("Capturable").addProperty("decayRate", 0);
        }
    });

    /** Two factions with a civic centre each, far from the markets, and a market row of faction 0 along z = 20. */
    private static EconScene bare() {
        EconScene e = EconScene.flat(256, 64).build(NO_DECAY, SimHarness.DEFAULT_SEED);
        e.civicCentre(0, 230, 50);
        e.civicCentre(1, 230, 6);
        e.h.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), "iron", 1_000));
        e.h.step();
        return e;
    }

    private static int market(EconScene e, int faction, int x, int z) {
        return e.building(MARKET, faction, x, z);
    }

    private static int trader(EconScene e, int faction, double x, double z) {
        return e.units(TRADER, faction, new Vec2d(x, z), 1, 0)[0];
    }

    private static CommandResult trade(EconScene e, PlayerSlot who, int market, int... traders) {
        e.h.submit(who, Trade.replace(UnitSet.of(traders), market));
        e.h.step();
        return e.h.results().getLast();
    }

    private static void accepted(CommandResult r) {
        assertThat(r.outcome()).as("%s", r.firstReason()).isEqualTo(CommandOutcome.ACCEPTED);
    }

    /** The reference, written apart from the code under test: round half up of g · d² · (1 + bonus) / 1000. */
    private static long reference(int g, long dSquared, int bonusPerMille) {
        return BigDecimal.valueOf(g)
                .multiply(BigDecimal.valueOf(dSquared))
                .multiply(BigDecimal.valueOf(1_000 + bonusPerMille))
                .divide(BigDecimal.valueOf(1_000_000), 0, RoundingMode.HALF_UP)
                .longValueExact();
    }

    @Test
    void aTripEarnsGTimesTheSquaredDistanceOverAThousandRoundedHalfUpOwnAndAllied() {
        EconScene e = bare();
        MarketRules rules = e.s.play().market().rules(e.s.templates());
        assertThat(rules.tradeGain()).isEqualTo(5);
        assertThat(rules.alliedBonus()).isEqualTo(250);
        int home = market(e, 0, HOME_X, ROW_Z);
        long[] own = {5, 8, 12, 20, 32, 50, 82, 128};
        long[] allied = {6, 10, 14, 26, 40, 63, 102, 160};
        for (int k = 0; k < DISTANCES.length; k++) {
            int d = DISTANCES[k];
            int far = market(e, 0, HOME_X + d, ROW_Z);
            Footprint a = e.s.footprintOf(home);
            Footprint b = e.s.footprintOf(far);
            assertThat(Gains.gain(rules, a, b, false))
                    .as("%d blocks", d)
                    .isEqualTo(reference(5, (long) d * d, 0))
                    .isEqualTo(own[k]);
            assertThat(Gains.gain(rules, a, b, true))
                    .as("%d blocks, allied", d)
                    .isEqualTo(reference(5, (long) d * d, 250))
                    .isEqualTo(allied[k]);
            assertThat(Gains.gain(rules, b, a, false)).as("symmetric").isEqualTo(own[k]);
        }
        int diagonal = market(e, 0, HOME_X + 24, ROW_Z + 32);
        assertThat(Gains.gain(rules, e.s.footprintOf(home), e.s.footprintOf(diagonal), false))
                .as("24 east and 32 south is 40 blocks")
                .isEqualTo(8);
        assertThat(Gains.distanceSquared4(e.s.footprintOf(home), e.s.footprintOf(diagonal)))
                .isEqualTo(4L * 40 * 40);
        assertThat(Gains.gain(
                        new MarketRules(0, 0, 20, 10, 200, 250, 4_000, 0, 250),
                        e.s.footprintOf(home),
                        e.s.footprintOf(diagonal),
                        true))
                .as("data with no tradeGain earns nothing")
                .isZero();
        assertThat(Gains.gain(
                        new MarketRules(0, 0, 20, 10, 200, 250, 4_000, Integer.MAX_VALUE, 250),
                        new Footprint(0, 0, 0, 7, 7),
                        new Footprint(2_000_000, 0, 0, 7, 7),
                        true))
                .as("absurd data saturates instead of overflowing")
                .isEqualTo(Gains.MAX_GAIN);
    }

    /** Runs {@code ticks} ticks one at a time, collecting what faction {@code faction}'s traded flow grew by, and when. */
    private static List<long[]> banks(EconScene e, int faction, int ticks) {
        List<long[]> out = new ArrayList<>();
        long last = e.s.treasury().traded(faction, IRON);
        for (int t = 0; t < ticks; t++) {
            e.h.step();
            long now = e.s.treasury().traded(faction, IRON);
            if (now != last) {
                out.add(new long[] {e.s.tick(), now - last});
                last = now;
            }
            assertThat(e.s.treasury().broken()).isNull();
        }
        return out;
    }

    @Test
    void aTradersRoundTripsBankExactlyTheFormulaAtEveryArrivalAfterTheFirstLegAsTraded() {
        EconScene e = bare();
        int home = market(e, 0, HOME_X, ROW_Z);
        int far = market(e, 0, HOME_X + 64, ROW_Z);
        int trader = trader(e, 0, HOME_X + 3.5, ROW_Z + 9);
        long iron = e.s.treasury().stock(0, IRON);
        accepted(trade(e, EconScene.P0, far, trader));
        int i = Handle.index(trader);
        assertThat(e.s.orders().kind(i)).isEqualTo(OrderKind.TRADE);
        assertThat(e.s.orders().slot(i)).as("home").isEqualTo(home);
        assertThat(e.s.orders().target(i)).as("far").isEqualTo(far);
        assertThat(e.s.play().trade().home(trader)).isEqualTo(home);
        assertThat(e.s.play().trade().far(trader)).isEqualTo(far);
        assertThat(e.s.play().trade().leg(trader)).isEqualTo(TradeRoutes.OUT);
        assertThat(e.s.play().trade().cargo(trader))
                .as("empty-handed on the first leg")
                .isZero();

        List<long[]> banks = banks(e, 0, 2_600);
        long trip = reference(5, 64L * 64, 0) * Amount.UNIT;
        assertThat(banks.size())
                .as(
                        "arrivals that banked: %s",
                        banks.stream().map(b -> b[0] + ":" + b[1]).toList())
                .isGreaterThanOrEqualTo(3);
        for (long[] bank : banks) {
            assertThat(bank[1]).as("each arrival banks exactly one trip's gain").isEqualTo(trip);
        }
        assertThat(e.s.treasury().traded(0, IRON)).isEqualTo(banks.size() * trip);
        assertThat(e.s.treasury().stock(0, IRON)).isEqualTo(iron + banks.size() * trip);
        assertThat(e.s.treasury().gathered(0, IRON)).as("a source of its own").isZero();
        assertThat(banks.get(1)[0] - banks.get(0)[0])
                .as("a leg of 64 blocks takes the same time both ways")
                .isBetween(banks.get(2)[0] - banks.get(1)[0] - 40, banks.get(2)[0] - banks.get(1)[0] + 40);
        e.h.assertInvariants();
        assertThat(e.s.orders().kind(i)).as("it goes on until told otherwise").isEqualTo(OrderKind.TRADE);
    }

    @Test
    void betweenAlliedMarketsTheTripEarnsAQuarterMoreForTheTradersOwnerOnly() {
        EconScene e = bare();
        KernelAccess.teams(e.s, 0, 0);
        market(e, 0, HOME_X, ROW_Z);
        int far = market(e, 1, HOME_X + 100, ROW_Z);
        int trader = trader(e, 0, HOME_X + 3.5, ROW_Z + 9);
        accepted(trade(e, EconScene.P0, far, trader));
        List<long[]> banks = banks(e, 0, 3_400);
        assertThat(banks).hasSizeGreaterThanOrEqualTo(2);
        for (long[] bank : banks) {
            assertThat(bank[1]).as("100 blocks, allied: 62.5 rounds up to 63").isEqualTo(63 * Amount.UNIT);
        }
        assertThat(e.s.treasury().traded(1, IRON))
                .as("the ally's treasury is untouched")
                .isZero();
        e.h.assertInvariants();
    }

    @Test
    void theOrderIsRefusedForTheseReasonsAndChangesNothing() {
        EconScene e = bare();
        market(e, 0, HOME_X, ROW_Z);
        int far = market(e, 0, HOME_X + 32, ROW_Z + 20);
        int enemy = market(
                e, 1, HOME_X + 4, ROW_Z + 14); // in sight of the trader, or the click would find no such building
        int trader = trader(e, 0, HOME_X + 3.5, ROW_Z + 9);
        int worker = e.workers(0, new Vec2d(HOME_X + 6.5, ROW_Z + 9), 1, 0)[0];

        assertThat(trade(e, EconScene.P0, far, worker).firstReason())
                .as("not a trader")
                .isEqualTo(RejectReason.NOT_PERMITTED);
        assertThat(trade(e, P1, enemy, trader).firstReason())
                .as("a trader the issuer does not own, to the issuer's own market")
                .isEqualTo(RejectReason.NOT_OWNER);
        assertThat(trade(e, EconScene.P0, enemy, trader).firstReason())
                .as("a stranger's market")
                .isEqualTo(RejectReason.NOT_OWNER);
        assertThat(trade(e, EconScene.P0, 0x7fffff, trader).firstReason())
                .as("no such building")
                .isEqualTo(RejectReason.UNKNOWN_TARGET);
        assertThat(trade(e, EconScene.P0, e.s.buildings().handles()[0], trader).firstReason())
                .as("a building that is no market")
                .isEqualTo(RejectReason.UNSUPPORTED);
        e.s.buildings().setState(far, BuildingStore.CONSTRUCTING, 0);
        assertThat(trade(e, EconScene.P0, far, trader).firstReason())
                .as("an unfinished market")
                .isEqualTo(RejectReason.UNSUPPORTED);
        e.s.buildings().setState(far, BuildingStore.COMPLETE, 0);
        e.h.submit(EconScene.P0, Trade.replace(UnitSet.of(), far));
        e.h.step();
        assertThat(e.h.results().getLast().firstReason()).as("nobody").isEqualTo(RejectReason.INVALID_ARGUMENT);

        EconScene tight = bare();
        int a = market(tight, 0, HOME_X, ROW_Z);
        int b = market(tight, 0, HOME_X + 31, ROW_Z);
        int t = trader(tight, 0, HOME_X + 3.5, ROW_Z + 9);
        assertThat(trade(tight, EconScene.P0, b, t).firstReason())
                .as("31 blocks apart: each market is under 32 from the other")
                .isEqualTo(RejectReason.TOO_CLOSE);
        assertThat(trade(tight, EconScene.P0, a, t).firstReason())
                .as("and the other way")
                .isEqualTo(RejectReason.TOO_CLOSE);
        int c = market(tight, 0, HOME_X + 32, ROW_Z + 30);
        assertThat(tight.s.orders().kind(Handle.index(t)))
                .as("a refusal gives no order")
                .isEqualTo(OrderKind.NONE);
        accepted(trade(tight, EconScene.P0, c, t));
        assertThat(tight.s.orders().slot(Handle.index(t)))
                .as("the one far enough")
                .isEqualTo(a);

        EconScene stranger = bare();
        KernelAccess.teams(stranger.s, 0, 0);
        int allied = market(stranger, 0, HOME_X, ROW_Z);
        int lone = trader(stranger, 1, 100, 40);
        assertThat(trade(stranger, P1, allied, lone).firstReason())
                .as("an ally's market but none of its own to start from")
                .isEqualTo(RejectReason.REQUIREMENTS);
        assertThat(stranger.s.play().trade().empty()).isTrue();
        assertThat(e.s.play().trade().empty())
                .as("none of the refusals started a route")
                .isTrue();
    }

    @Test
    void aQueuedTradeWaitsBehindTheOrderBeforeItAndAReplacingOneTakesOver() {
        EconScene e = bare();
        market(e, 0, HOME_X, ROW_Z);
        int far = market(e, 0, HOME_X + 64, ROW_Z);
        int trader = trader(e, 0, HOME_X + 3.5, ROW_Z + 9);
        e.h.submit(EconScene.P0, dev.strategos.core.protocol.Move.replace(UnitSet.of(trader), new Vec2d(30, 40)));
        e.h.step();
        e.h.submit(EconScene.P0, new Trade(UnitSet.of(trader), far, dev.strategos.core.protocol.QueueMode.QUEUE));
        e.h.step();
        assertThat(e.h.results().getLast().outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        int i = Handle.index(trader);
        assertThat(e.s.orders().size(i)).as("the move, then the trade").isEqualTo(2);
        assertThat(e.s.play().trade().has(trader)).as("not under way yet").isFalse();
        e.h.runTicks(900);
        assertThat(e.s.play().trade().has(trader))
                .as("under way once the move is done")
                .isTrue();
        accepted(trade(e, EconScene.P0, far, trader));
        assertThat(e.s.orders().size(i)).as("a plain trade replaces").isEqualTo(1);
    }

    @Test
    void theHomeIsTheNearestOwnMarketAtLeast32BlocksFromTheFarOne() {
        EconScene e = bare();
        market(e, 0, HOME_X, ROW_Z);
        int b = market(e, 0, HOME_X + 30, ROW_Z);
        int c = market(e, 0, HOME_X + 130, ROW_Z);
        int nearB = trader(e, 0, HOME_X + 33.5, ROW_Z + 9);
        int nearC = trader(e, 0, HOME_X + 133.5, ROW_Z + 9);
        accepted(trade(e, EconScene.P0, c, nearB));
        assertThat(e.s.orders().slot(Handle.index(nearB)))
                .as("the nearest to it")
                .isEqualTo(b);
        accepted(trade(e, EconScene.P0, c, nearC));
        assertThat(e.s.orders().slot(Handle.index(nearC)))
                .as("beside the far market itself, the nearest other one")
                .isEqualTo(b);
        accepted(trade(e, EconScene.P0, b, nearC));
        assertThat(e.s.orders().slot(Handle.index(nearC)))
                .as("b's own distance to a is 30, so a cannot be its home; c can")
                .isEqualTo(c);
    }

    @Test
    void aTradersDeathLosesItsCargoWithEveryCounterHolding() {
        EconScene e = bare();
        market(e, 0, HOME_X, ROW_Z);
        int far = market(e, 0, HOME_X + 64, ROW_Z);
        int trader = trader(e, 0, HOME_X + 3.5, ROW_Z + 9);
        int other = trader(e, 0, HOME_X + 5.5, ROW_Z + 9);
        accepted(trade(e, EconScene.P0, far, trader, other));
        for (int t = 0; t < 1_500 && e.s.play().trade().cargo(trader) == 0; t++) {
            e.h.step();
        }
        assertThat(e.s.play().trade().cargo(trader))
                .as("loaded at the far market")
                .isPositive();
        long traded = e.s.treasury().traded(0, IRON);
        e.h.damage(new ExternalDamage(trader, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        e.h.step();
        e.h.step();
        assertThat(e.s.entities().isAlive(trader)).isFalse();
        assertThat(e.s.play().trade().has(trader)).as("its row goes with it").isFalse();
        assertThat(e.s.play().trade().has(other)).as("the other goes on").isTrue();
        assertThat(e.s.treasury().traded(0, IRON))
                .as("its cargo was never banked")
                .isEqualTo(traded);
        assertThat(e.s.treasury().broken()).isNull();
        e.h.assertInvariants();
        List<long[]> banks = banks(e, 0, 2_000);
        assertThat(banks).as("the survivor keeps earning").isNotEmpty();
        for (long[] bank : banks) {
            assertThat(bank[1])
                    .as("one trip's gain each: the dead trader's cargo is not added")
                    .isEqualTo(20 * Amount.UNIT);
        }
        assertThat(e.s.treasury().traded(0, IRON)).isEqualTo(traded + banks.size() * 20 * Amount.UNIT);
        e.h.assertInvariants();
    }

    @Test
    void aMarketLostOrNoLongerAFriendsEndsTheRouteAndAnyOtherOrderDoes() {
        EconScene e = bare();
        KernelAccess.teams(e.s, 0, 0);
        market(e, 0, HOME_X, ROW_Z);
        int far = market(e, 1, HOME_X + 64, ROW_Z);
        int t1 = trader(e, 0, HOME_X + 3.5, ROW_Z + 9);
        int t2 = trader(e, 0, HOME_X + 4.5, ROW_Z + 9);
        accepted(trade(e, EconScene.P0, far, t1, t2));
        e.h.runTicks(60);
        assertThat(e.s.play().trade().count()).isEqualTo(2);
        KernelAccess.teams(e.s, 0, 1); // the far market's owner is a stranger now
        e.h.runTicks(10);
        for (int t : new int[] {t1, t2}) {
            assertThat(e.s.play().trade().has(t)).as("the route is gone").isFalse();
            assertThat(e.s.orders().kind(Handle.index(t))).isEqualTo(OrderKind.NONE);
            assertThat(e.s.ai().code(Handle.index(t)))
                    .as("standing where it is")
                    .isEqualTo(UnitAi.IDLE.code());
        }
        assertThat(e.s.treasury().traded(0, IRON)).isZero();

        EconScene d = bare();
        market(d, 0, HOME_X, ROW_Z);
        int far2 = market(d, 0, HOME_X + 64, ROW_Z);
        int t3 = trader(d, 0, HOME_X + 3.5, ROW_Z + 9);
        int t4 = trader(d, 0, HOME_X + 4.5, ROW_Z + 9);
        accepted(trade(d, EconScene.P0, far2, t3, t4));
        d.h.runTicks(60);
        BuildingLife.destroy(d.s, far2);
        d.h.runTicks(10);
        assertThat(d.s.play().trade().empty())
                .as("a destroyed far market ends both routes")
                .isTrue();
        assertThat(d.s.orders().kind(Handle.index(t3))).isEqualTo(OrderKind.NONE);

        EconScene f = bare();
        market(f, 0, HOME_X, ROW_Z);
        int far3 = market(f, 0, HOME_X + 64, ROW_Z);
        int t5 = trader(f, 0, HOME_X + 3.5, ROW_Z + 9);
        int t6 = trader(f, 0, HOME_X + 4.5, ROW_Z + 9);
        accepted(trade(f, EconScene.P0, far3, t5, t6));
        f.h.runTicks(20);
        f.h.submit(EconScene.P0, new Stop(UnitSet.of(t5)));
        f.h.step();
        assertThat(f.s.play().trade().has(t5)).as("a stop drops the route").isFalse();
        assertThat(f.s.play().trade().has(t6)).isTrue();
        f.h.submit(EconScene.P0, dev.strategos.core.protocol.Move.replace(UnitSet.of(t6), new Vec2d(30, 40)));
        f.h.step();
        assertThat(f.s.play().trade().empty()).as("and a move does").isTrue();
        assertThat(f.s.treasury().broken()).isNull();
    }

    /** A snapshot taken on the very tick a market falls restores: no row names the dead building. */
    @Test
    void aSnapshotOnTheTickAMarketIsDestroyedOrCapturedRestores() {
        EconScene e = bare();
        market(e, 0, HOME_X, ROW_Z);
        int far = market(e, 0, HOME_X + 64, ROW_Z);
        int t1 = trader(e, 0, HOME_X + 3.5, ROW_Z + 9);
        int t2 = trader(e, 0, HOME_X + 4.5, ROW_Z + 9);
        accepted(trade(e, EconScene.P0, far, t1, t2));
        e.h.runTicks(61);
        BuildingLife.destroy(e.s, far);
        assertThat(e.s.play().trade().empty()).as("dropped at once").isTrue();
        for (int t : new int[] {t1, t2}) {
            assertThat(e.s.orders().kind(Handle.index(t))).isEqualTo(OrderKind.NONE);
        }
        SimHarness back = restoredOf(e);
        assertThat(back.stateHash()).isEqualTo(e.h.stateHash());
        back.step();
        for (int t : new int[] {t1, t2}) {
            assertThat(KernelAccess.state(back.core()).ai().code(Handle.index(t)))
                    .isEqualTo(UnitAi.IDLE.code());
        }

        EconScene c = bare();
        market(c, 0, HOME_X, ROW_Z);
        int far2 = market(c, 0, HOME_X + 64, ROW_Z);
        int t3 = trader(c, 0, HOME_X + 3.5, ROW_Z + 9);
        accepted(trade(c, EconScene.P0, far2, t3));
        c.h.runTicks(61);
        BuildingLife.transfer(c.s, far2, 1);
        SimHarness captured = restoredOf(c);
        assertThat(captured.stateHash()).as("a capture the same tick restores").isEqualTo(c.h.stateHash());
        c.h.runTicks(10);
        assertThat(c.s.play().trade().has(t3))
                .as("and the next think ends the route")
                .isFalse();
    }

    /** A hit trader flees (the route dropped with its cargo), then starts the route again from the first leg, empty. */
    @Test
    void aTraderHitOnItsWayBackFleesThenStartsItsRouteAgainEmptyHanded() {
        EconScene e = bare();
        market(e, 0, HOME_X, ROW_Z);
        int far = market(e, 0, HOME_X + 64, ROW_Z);
        int trader = trader(e, 0, HOME_X + 3.5, ROW_Z + 9);
        int enemy = e.workers(1, new Vec2d(HOME_X + 60, ROW_Z + 12), 1, 0)[0];
        accepted(trade(e, EconScene.P0, far, trader));
        for (int t = 0; t < 1_500 && e.s.play().trade().cargo(trader) == 0; t++) {
            e.h.step();
        }
        assertThat(e.s.play().trade().leg(trader)).isEqualTo(TradeRoutes.BACK);
        long traded = e.s.treasury().traded(0, IRON);
        e.s.bus().publish(new Attacked(trader, enemy));
        e.h.step();
        assertThat(e.s.ai().code(Handle.index(trader))).isEqualTo(UnitAi.FLEEING.code());
        assertThat(e.s.play().trade().has(trader))
                .as("the flight drops the row")
                .isFalse();
        boolean back = false;
        for (int t = 0; t < 600 && !back; t++) {
            e.h.step();
            back = e.s.ai().code(Handle.index(trader)) == UnitAi.TRADING.code();
        }
        assertThat(back).as("the flight ended and the order resumed").isTrue();
        assertThat(e.s.play().trade().leg(trader)).isEqualTo(TradeRoutes.OUT);
        assertThat(e.s.play().trade().cargo(trader)).isZero();
        assertThat(e.s.treasury().traded(0, IRON))
                .as("the cargo is lost, never banked")
                .isEqualTo(traded);
    }

    @Test
    void footprintsOfUnequalWidthsAreMeasuredFromTheirHalfBlockCentres() {
        MarketRules rules = new MarketRules(0, 0, 20, 10, 200, 250, 4_000, 1_000, 0);
        Footprint wide = new Footprint(0, 0, 0, 7, 7);
        Footprint narrow = new Footprint(40, 0, 0, 6, 6);
        // centres at x 3.5 and 43 (z 3.5 and 3): 39.5 east, 0.5 north, 39.5^2 + 0.5^2 = 1560.5
        assertThat(Gains.distanceSquared4(wide, narrow)).isEqualTo(6_242L);
        assertThat(Gains.gain(rules, wide, narrow, false))
                .as("1000 · 1560.5 / 1000 is a half, rounded up")
                .isEqualTo(1_561L);
        assertThat(Gains.gain(rules, narrow, wide, false)).as("symmetric").isEqualTo(1_561L);
    }

    private static JsonObject snapshot(EconScene e) {
        return MatchSnapshotCodec.encode(JsonOps.INSTANCE, e.h.core().snapshot())
                .getAsJsonObject();
    }

    private static SimHarness restoredOf(EconScene e) {
        var decoded = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, snapshot(e)), Migrations.production())
                .getOrThrow();
        SimHarness back = SimHarness.restore(decoded, e.s.templates());
        back.publishAll(VoxelFixtures.flat(256, 64, 32, 1));
        return back;
    }

    @Test
    void aMatchWithNoRouteSavesAndHashesAsBeforeAndOneMidRouteRestoresToTheSameFuture() {
        EconScene e = bare();
        int home = market(e, 0, HOME_X, ROW_Z);
        int far = market(e, 0, HOME_X + 64, ROW_Z);
        int trader = trader(e, 0, HOME_X + 3.5, ROW_Z + 9);
        e.h.runTicks(5);
        assertThat(snapshot(e).getAsJsonObject("play").has("trade"))
                .as("no route, no block")
                .isFalse();
        assertThat(e.s.play().trade().mix(1234L))
                .as("an empty store leaves a hash alone")
                .isEqualTo(1234L);
        assertThat(e.s.play().trade().save()).isEqualTo(TradeRoutes.Saved.EMPTY);
        long before = e.h.stateHash();
        accepted(trade(e, EconScene.P0, far, trader));
        assertThat(e.h.stateHash()).isNotEqualTo(before);
        for (int t = 0; t < 1_500 && e.s.play().trade().cargo(trader) == 0; t++) {
            e.h.step();
        }
        e.h.runTicks(30);
        assertThat(snapshot(e).getAsJsonObject("play").has("trade")).isTrue();
        assertThat(e.s.play().trade().leg(trader)).as("on its way back").isEqualTo(TradeRoutes.BACK);
        SimHarness back = restoredOf(e);
        assertThat(back.stateHash()).as("restored, the same state").isEqualTo(e.h.stateHash());
        var routes = KernelAccess.state(back.core()).play().trade();
        assertThat(routes.save()).isEqualTo(e.s.play().trade().save());
        assertThat(routes.home(trader)).isEqualTo(home);
        e.h.runTicks(900);
        back.runTicks(900);
        assertThat(back.stateHash()).as("and the same state 900 ticks on").isEqualTo(e.h.stateHash());
        assertThat(KernelAccess.state(back.core()).treasury().traded(0, IRON))
                .isEqualTo(e.s.treasury().traded(0, IRON))
                .isPositive();
    }

    @Test
    void restoreRefusesAnUnsortedRowADeadUnitAStrangeOrderADeadMarketABadLegACargoBelowZeroAndATraderWithNoRow() {
        EconScene e = bare();
        int home = market(e, 0, HOME_X, ROW_Z);
        int far = market(e, 0, HOME_X + 64, ROW_Z);
        int a = trader(e, 0, HOME_X + 3.5, ROW_Z + 9);
        int b = trader(e, 0, HOME_X + 5.5, ROW_Z + 9);
        int idle = trader(e, 0, HOME_X + 7.5, ROW_Z + 9);
        accepted(trade(e, EconScene.P0, far, a, b));
        int first = Math.min(a, b);
        int second = Math.max(a, b);
        TradeRoutes ok = new TradeRoutes();
        ok.restore(
                new TradeRoutes.Saved(List.of(
                        new TradeRoutes.Row(first, home, far, TradeRoutes.BACK, 5_000),
                        new TradeRoutes.Row(second, home, far, TradeRoutes.OUT, 0))),
                e.s);
        assertThat(ok.count()).isEqualTo(2);
        assertThat(ok.leg(first)).isEqualTo(TradeRoutes.BACK);
        assertThat(ok.cargo(first)).isEqualTo(5_000);
        assertRefused(
                e,
                List.of(new TradeRoutes.Row(second, home, far, 0, 0), new TradeRoutes.Row(first, home, far, 0, 0)),
                "order");
        assertRefused(e, List.of(new TradeRoutes.Row(12345, home, far, 0, 0)), "no live unit");
        assertRefused(e, List.of(new TradeRoutes.Row(idle, home, far, 0, 0)), "no trade between");
        assertRefused(e, List.of(new TradeRoutes.Row(first, far, home, 0, 0)), "no trade between");
        assertRefused(e, List.of(new TradeRoutes.Row(first, home, far, 2, 0)), "leg");
        assertRefused(e, List.of(new TradeRoutes.Row(first, home, far, 0, -1)), "carries");
        assertRefused(
                e,
                List.of(new TradeRoutes.Row(first, home, far, 0, 0)),
                "no trade row"); // second is TRADING with no row
        e.s.buildings().setState(far, BuildingStore.CONSTRUCTING, 0);
        assertRefused(
                e,
                List.of(new TradeRoutes.Row(first, home, far, 0, 0), new TradeRoutes.Row(second, home, far, 0, 0)),
                "finished building");
    }

    private static void assertRefused(EconScene e, List<TradeRoutes.Row> rows, String why) {
        assertThatThrownBy(() -> new TradeRoutes().restore(new TradeRoutes.Saved(rows), e.s))
                .as(why)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(why);
    }

    @Test
    void theStoreKeepsHandleOrderAndDropsRowsWithoutTrace() {
        TradeRoutes routes = new TradeRoutes();
        assertThat(routes.empty()).isTrue();
        routes.start(30, 1, 2);
        routes.start(10, 1, 3);
        routes.start(20, 4, 2);
        assertThat(routes.save().rows().stream().map(TradeRoutes.Row::handle)).containsExactly(10, 20, 30);
        routes.turn(20, 7_000);
        assertThat(routes.leg(20)).isEqualTo(TradeRoutes.BACK);
        assertThat(routes.cargo(20)).isEqualTo(7_000);
        routes.turn(20, 0);
        assertThat(routes.leg(20)).isEqualTo(TradeRoutes.OUT);
        long mixed = routes.mix(99L);
        routes.remove(20);
        routes.remove(99);
        assertThat(routes.has(20)).isFalse();
        assertThat(routes.count()).isEqualTo(2);
        assertThat(routes.mix(99L)).isNotEqualTo(mixed);
        routes.remove(10);
        routes.remove(30);
        assertThat(routes.mix(99L)).isEqualTo(99L);
        assertThat(routes.cargo(10)).isZero();
        assertThat(routes.home(10)).isEqualTo(TradeRoutes.NONE);
        for (int h = 0; h < 40; h++) {
            routes.start(100 - h, h, h + 1);
        }
        assertThat(routes.count()).as("the arrays grow").isEqualTo(40);
    }
}
