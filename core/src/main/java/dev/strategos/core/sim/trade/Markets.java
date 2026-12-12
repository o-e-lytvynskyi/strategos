package dev.strategos.core.sim.trade;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.MarketRules;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.OrderFinished;
import dev.strategos.core.sim.OrderReceived;
import dev.strategos.core.sim.StopOrdered;
import dev.strategos.core.sim.build.BuildingStore;

/** Which markets a faction has (ECO-13). */
public final class Markets {
    /** The resource a trader's trips pay in, as the sacred sites do. */
    public static final String PAYS = "iron";

    private Markets() {}

    /** The class token of a unit that runs trade routes. */
    public static final String TRADER = "Trader";

    /** {@link #home} found the faction no finished market at all. */
    public static final int NO_MARKET = 0;

    /** {@link #home} found only markets under {@link Gains#MIN_DISTANCE} blocks from the far one. */
    public static final int TOO_NEAR = -1;

    /** The index of the resource trips pay in, or -1 when the match's economy has none (the trips then pay nothing). */
    public static int paysIn(MatchState state) {
        return state.config().rules().economy().indexOf(PAYS);
    }

    /**
     * Whether building {@code handle} is a finished market a trader of {@code faction} may run a route to: its own or
     * an ally's.
     */
    public static boolean usable(MatchState state, int faction, int handle) {
        BuildingStore buildings = state.buildings();
        if (!BuildingStore.isBuilding(handle)
                || !buildings.alive(handle)
                || buildings.state(handle) != BuildingStore.COMPLETE
                || !MarketRules.isMarket(state.templates(), buildings.template(handle))) {
            return false;
        }
        int owner = buildings.faction(handle);
        return owner == faction || state.allies().allied(owner, faction);
    }

    /** Whether {@code faction} owns a finished building of a template with market data. */
    public static boolean hasComplete(MatchState state, int faction) {
        BuildingStore buildings = state.buildings();
        for (int handle : buildings.handles()) {
            if (buildings.faction(handle) == faction
                    && buildings.state(handle) == BuildingStore.COMPLETE
                    && MarketRules.isMarket(state.templates(), buildings.template(handle))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The home market of a trader of {@code faction} standing at (x, z) sent to {@code far}: the faction's finished
     * market nearest the trader (the lower handle on a tie) among those at least {@link Gains#MIN_DISTANCE} blocks from
     * {@code far}, so a trader beside the far market itself still has a home. {@link #NO_MARKET} when the faction has no
     * finished market, {@link #TOO_NEAR} when each is too near {@code far}.
     */
    public static int home(MatchState state, int faction, double x, double z, Footprint far) {
        BuildingStore buildings = state.buildings();
        int best = NO_MARKET;
        double bestD = Double.POSITIVE_INFINITY;
        boolean any = false;
        for (int handle : buildings.handles()) {
            if (buildings.faction(handle) != faction
                    || buildings.state(handle) != BuildingStore.COMPLETE
                    || !MarketRules.isMarket(state.templates(), buildings.template(handle))) {
                continue;
            }
            any = true;
            Footprint at = state.footprintOf(handle);
            if (!Gains.farEnough(at, far)) {
                continue;
            }
            double dx = at.anchorX() + at.spanX() / 2.0 - x;
            double dz = at.anchorZ() + at.spanZ() / 2.0 - z;
            double d = dx * dx + dz * dz;
            if (d < bestD) { // handles ascend, so the lower wins a tie
                best = handle;
                bestD = d;
            }
        }
        return best != NO_MARKET ? best : any ? TOO_NEAR : NO_MARKET;
    }

    /**
     * Building {@code market} is destroyed: every route that names it ends on the spot, as {@code Trading} ends one
     * that finds a market gone: the row (and the cargo) is dropped, the trade order is finished, and the trader takes
     * up the order behind it or stops where it stands. Done at the source so that no snapshot sees a row naming a dead
     * building.
     */
    public static void lost(MatchState state, int market) {
        TradeRoutes routes = state.play().trade();
        if (routes.empty()) {
            return;
        }
        for (int handle : routes.tradersOf(market)) {
            routes.remove(handle);
            int i = Handle.index(handle);
            state.orders().pop(i);
            state.bus().publish(new OrderFinished(handle, false));
            state.bus().publish(state.orders().size(i) == 0 ? new StopOrdered(handle) : new OrderReceived(handle));
        }
    }
}
