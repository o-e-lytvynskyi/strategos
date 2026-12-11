package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.body;
import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;
import static dev.strategos.gametest.suites.Units.handles;
import static dev.strategos.gametest.suites.Units.unit;

import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Trade;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.mod.server.match.MatchRuntime;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * ECO-13 in L3 (M14 spec §2.10): two traders of a real server match run between two markets 39 blocks apart with no one
 * giving them another order. Every arrival after the first leg banks one trip's gain into the treasury's traded flow,
 * each trader at least twice; when one of them is killed carrying its cargo the other banks again, and the traded flow
 * never grows by anything but the arrivals seen: the dead one's cargo never reaches the treasury.
 */
public final class TradeTests {
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final TemplateId MARKET = new TemplateId("strategos:building/market");
    private static final TemplateId TRADER = new TemplateId("strategos:unit/trader");
    private static final FactionSlot F0 = new FactionSlot(0);

    /** The markets' corners (7 by 7 each) along the arena's north edge: their centres are 39 blocks apart. */
    private static final int WEST_X = 1;

    private static final int EAST_X = 40;
    private static final int MARKET_Z = 4;

    /** One trip's gain: round(5 · 39² / 1000) = round(7.605) = 8 iron, in the treasury's thousandths. */
    private static final long GAIN = 8_000;

    private TradeTests() {}

    /** The traded counter of faction 0's iron. */
    private static long traded(MatchRuntime rt) {
        int iron = core(rt).queries().config().rules().economy().indexOf("iron");
        check(iron >= 0, "the economy has no iron");
        return core(rt).queries().treasury(F0).traded().get(iron);
    }

    private static int market(MatchRuntime rt, int anchorX) {
        for (BuildingView b : core(rt).queries().buildings()) {
            if (b.template().equals(MARKET)
                    && b.state() == BuildingStore.COMPLETE
                    && b.footprint().anchorX() == anchorX) {
                return b.handle();
            }
        }
        return 0;
    }

    /** The unit of faction 0 that is a trader and stands nearest to match-local x {@code x}. */
    private static int traderNear(MatchRuntime rt, double x) {
        int best = 0;
        double bestD = Double.MAX_VALUE;
        for (int handle : handles(rt)) {
            var v = unit(rt, handle);
            if (v.template().equals(TRADER) && Math.abs(v.x() - x) < bestD) {
                best = handle;
                bestD = Math.abs(v.x() - x);
            }
        }
        return best;
    }

    /**
     * ECO-13.3: trader A starts at the west market and trader B at the east one, each sent to the other's. Each
     * trader's turn at a market banks one trip's gain (8 iron) and the traded flow grows by exactly the arrivals seen;
     * once each has banked twice A is killed with a cargo aboard, and B must bank again.
     */
    @StrategosTest(arena = "arena_flat_48", timeoutTicks = 1_400)
    public static void tradersRunUnattended(GameTestHelper h) {
        MatchRuntime rt = MatchFixture.create(h, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, F0, 20, 28, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(MARKET, F0, WEST_X, MARKET_Z, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(MARKET, F0, EAST_X, MARKET_Z, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TRADER, F0, new Vec2d(WEST_X + 3.5, 13.5), 1, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TRADER, F0, new Vec2d(EAST_X + 3.5, 13.5), 1, 0));
        var state = new Object() {
            int west;
            int east;
            int a;
            int b;
            long seen;
            final int[] banks = new int[2]; // per trader: A, B
            final int[] leg = {-1, -1};
            final long[] cargo = new long[2];
            long banksOfBAtKill;
        };
        h.onEachTick(() -> {
            if (state.a == 0) {
                return; // not sent yet
            }
            long now = traded(rt);
            long delta = now - state.seen;
            state.seen = now;
            long expected = 0;
            var rows = core(rt).snapshot().play().trade().rows();
            int[] who = {state.a, state.b};
            for (int k = 0; k < 2; k++) {
                int leg = -1;
                long cargo = 0;
                for (var row : rows) {
                    if (row.handle() == who[k]) {
                        leg = row.leg();
                        cargo = row.cargo();
                    }
                }
                boolean alive = core(rt).queries().unit(who[k]) != null;
                if (alive && state.cargo[k] > 0 && leg != state.leg[k]) { // it turned round: it banked what it carried
                    if (state.cargo[k] != GAIN) {
                        h.fail("a trader carried " + state.cargo[k] + ", not one trip's " + GAIN);
                    }
                    state.banks[k]++;
                    expected += state.cargo[k];
                }
                state.leg[k] = leg;
                state.cargo[k] = cargo;
            }
            if (delta != expected) {
                h.fail("the traded flow grew by " + delta + " where the arrivals seen banked " + expected);
            }
        });
        h.startSequence()
                .thenWaitUntil(() -> {
                    state.west = market(rt, WEST_X);
                    state.east = market(rt, EAST_X);
                    check(state.west != 0 && state.east != 0, "the markets are not up yet");
                    state.a = traderNear(rt, WEST_X + 3.5);
                    state.b = traderNear(rt, EAST_X + 3.5);
                    check(state.a != 0 && state.b != 0 && state.a != state.b, "the traders are not up yet");
                })
                .thenExecute(() -> {
                    rt.submit(PlayerSlot.ADMIN, Trade.replace(UnitSet.of(state.a), state.east));
                    rt.submit(PlayerSlot.ADMIN, Trade.replace(UnitSet.of(state.b), state.west));
                })
                .thenWaitUntil(() -> check(
                        state.banks[0] >= 2 && state.banks[1] >= 2,
                        "banked " + state.banks[0] + " and " + state.banks[1] + " trips so far, two each wanted"))
                .thenExecute(() -> {
                    check(state.cargo[0] > 0, "trader A carries nothing, so its death loses nothing");
                    state.banksOfBAtKill = state.banks[1];
                    body(rt, state.a).kill(); // carrying the cargo it loaded at its last arrival
                })
                .thenWaitUntil(() -> check(core(rt).queries().unit(state.a) == null, "trader A lives"))
                .thenWaitUntil(() -> check(
                        state.banks[1] > state.banksOfBAtKill, "the survivor has not banked again since the kill"))
                .thenExecute(() ->
                        check(core(rt).queries().unit(state.b) != null, "the survivor is gone after banking again"))
                .thenSucceed();
    }
}
