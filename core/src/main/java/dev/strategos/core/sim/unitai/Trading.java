package dev.strategos.core.sim.unitai;

import dev.strategos.core.content.MarketRules;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.sim.Arrived;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlaceMoved;
import dev.strategos.core.sim.econ.Amount;
import dev.strategos.core.sim.econ.Dropsites;
import dev.strategos.core.sim.trade.Gains;
import dev.strategos.core.sim.trade.MarketBook;
import dev.strategos.core.sim.trade.Markets;
import dev.strategos.core.sim.trade.TradeRoutes;
import dev.strategos.core.sim.unitai.Hfsm.Context;

/**
 * What the TRADING state does (ECO-13, M14 T17): a trader walks between its home market and its far market for ever.
 * At each arrival it banks its cargo into its faction's treasury as iron ({@code Treasury.trade}, zero on the first
 * leg), loads the gain of the trip it now starts ({@link Gains#gain}) and walks on. The route (markets, leg, cargo) is
 * a row of {@link TradeRoutes}, made on entry from the order (home in its slot, far market its target) and dropped on
 * leaving, the cargo with it. Another order or a stop ends the route; a flight from a blow only interrupts it: the
 * trade order waits behind the flight, and when it resumes the route starts again outbound and empty-handed. A market
 * that is gone, unfinished or of a faction no longer a friend ends the order, the trader standing where it is.
 */
final class Trading {
    private Trading() {}

    /** Entering: the route starts outbound and empty-handed, or the order fails at once for a market that cannot be traded with. */
    static void enter(Context<MatchState> ctx) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        int home = s.orders().slot(i);
        int far = s.orders().target(i);
        int faction = s.identity().faction(i);
        if (home == far || !Markets.usable(s, faction, home) || !Markets.usable(s, faction, far)) {
            UnitAi.finishOrder(ctx, true);
            return;
        }
        s.play().trade().start(ctx.handle(), home, far);
        walkTo(ctx, far);
    }

    /** Leaving: the route is dropped, its cargo lost with it (never in any treasury, so no counter changes). */
    static void leave(Context<MatchState> ctx) {
        ctx.host().play().trade().remove(ctx.handle());
    }

    /** Every few ticks: a market lost ends the order; within reach of the one it walks to, it has arrived. */
    static void think(Context<MatchState> ctx) {
        if (halted(ctx)) {
            return;
        }
        if (near(ctx.host(), ctx.unit())) {
            arrive(ctx);
        }
    }

    /** The walk ended: arrived if within reach of the market's door, else walk on (a crowd may have stopped the unit short). */
    static void arrived(Context<MatchState> ctx, Arrived m) {
        if (halted(ctx)) {
            return;
        }
        if (near(ctx.host(), ctx.unit())) {
            arrive(ctx);
        } else {
            ctx.host().bus().publish(new PlaceMoved(ctx.handle()));
        }
    }

    /** Whether the route has ended (and the order with it) because a market is gone or no longer a friend's. */
    private static boolean halted(Context<MatchState> ctx) {
        MatchState s = ctx.host();
        TradeRoutes routes = s.play().trade();
        int faction = s.identity().faction(ctx.unit());
        int home = routes.home(ctx.handle());
        int far = routes.far(ctx.handle());
        if (home == TradeRoutes.NONE || !Markets.usable(s, faction, home) || !Markets.usable(s, faction, far)) {
            UnitAi.finishOrder(ctx, false);
            return true;
        }
        return false;
    }

    /** Banks the cargo, loads the next trip's gain, turns round and walks to the other market. */
    private static void arrive(Context<MatchState> ctx) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        TradeRoutes routes = s.play().trade();
        int handle = ctx.handle();
        long timed = s.scratch().systemTimes().start();
        int faction = s.identity().faction(i);
        int iron = Markets.paysIn(s);
        long cargo = routes.cargo(handle);
        if (cargo > 0 && iron >= 0) {
            s.treasury().trade(faction, iron, cargo);
        }
        int home = routes.home(handle);
        int far = routes.far(handle);
        MarketBook book = s.play().market();
        MarketRules rules = book.rules(s.templates());
        long load = 0;
        if (rules != null && iron >= 0) {
            int homeOwner = s.buildings().faction(home);
            int farOwner = s.buildings().faction(far);
            boolean allied = homeOwner != farOwner && s.allies().allied(homeOwner, farOwner);
            load = Gains.gain(rules, s.footprintOf(home), s.footprintOf(far), allied) * Amount.UNIT;
        }
        routes.turn(handle, load);
        s.scratch().systemTimes().trade(timed); // PERF-18: the bank and the gain, not the walk's path request
        walkTo(ctx, routes.leg(handle) == TradeRoutes.OUT ? far : home);
    }

    /** Sets the order's place to the cell beside {@code market}'s footprint nearest the unit and asks for a path. */
    private static void walkTo(Context<MatchState> ctx, int market) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        double[] at = Dropsites.dropPoint(s, market, s.motion().x(i), s.motion().z(i));
        MatchBounds b = s.config().bounds();
        s.orders().setPlace(i, clamp(at[0], b.sizeX()), clamp(at[1], b.sizeZ()));
        s.bus().publish(new PlaceMoved(ctx.handle()));
    }

    /** Within reach of the place the unit walks to, the door of the market of its current leg. */
    private static boolean near(MatchState s, int i) {
        return DetMath.length(
                        s.motion().x(i) - s.orders().targetX(i),
                        s.motion().z(i) - s.orders().targetZ(i))
                <= Dropsites.REACH;
    }

    private static double clamp(double v, int size) {
        return Math.max(0.5, Math.min(size - 0.5, v));
    }
}
