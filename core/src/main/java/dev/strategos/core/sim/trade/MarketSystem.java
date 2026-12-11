package dev.strategos.core.sim.trade;

import dev.strategos.core.content.MarketRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.MatchSystem;
import dev.strategos.core.sim.Phase;

/**
 * Barter prices heal (ECO-13): every {@code Market/barterRecoverTicks} each price moves toward the base by {@code
 * Market/barterRecover}, only while some price is off it. A match with no deal costs one flag test a tick.
 */
public final class MarketSystem implements MatchSystem {
    @Override
    public Phase phase() {
        return Phase.ECONOMY;
    }

    @Override
    public void run(MatchState state) {
        MarketBook book = state.play().market();
        if (!book.active()) {
            return;
        }
        long start = state.scratch().systemTimes().start();
        MarketRules rules = book.rules(state.templates());
        if (rules != null && state.tick() % rules.recoverTicks() == 0) {
            book.recover(rules.recover());
        }
        state.scratch().systemTimes().trade(start); // PERF-18
    }
}
