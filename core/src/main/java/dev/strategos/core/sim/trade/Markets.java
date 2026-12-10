package dev.strategos.core.sim.trade;

import dev.strategos.core.content.MarketRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.build.BuildingStore;

/** Which markets a faction has (ECO-13). */
public final class Markets {
    private Markets() {}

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
}
