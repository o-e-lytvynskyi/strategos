package dev.strategos.core.sim;

import dev.strategos.core.sim.econ.Amount;
import dev.strategos.core.sim.econ.CarryStore;
import dev.strategos.core.sim.econ.Costs;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.econ.GatherRates;
import dev.strategos.core.sim.econ.Ledger;
import dev.strategos.core.sim.econ.Treasury;
import dev.strategos.core.sim.prod.Population;
import dev.strategos.core.sim.stats.StatService;

/** Economy stores owned by a {@link MatchState}. */
final class MatchEconomy {
    private final Treasury treasury;
    private final Costs costs;
    private final GatherRates gatherRates;
    private final CarryStore carry = new CarryStore();
    private final Ledger ledger;
    private final Population population;

    MatchEconomy(int factions, EconomyRules economy, StatService stats) {
        this.treasury = new Treasury(factions, economy.size());
        for (int f = 0; f < factions; f++) {
            for (int r = 0; r < economy.size(); r++) {
                long start = economy.resources().get(r).start();
                if (start > 0) {
                    treasury.grant(f, r, start * Amount.UNIT); // the starting resources (MATCH-01)
                }
            }
        }
        this.costs = new Costs(economy);
        this.costs.swap(stats);
        this.gatherRates = new GatherRates(economy);
        this.gatherRates.swap(stats);
        this.ledger = new Ledger(economy.size());
        this.population = new Population(factions, economy.populationMax());
    }

    Treasury treasury() {
        return treasury;
    }

    Costs costs() {
        return costs;
    }

    GatherRates gatherRates() {
        return gatherRates;
    }

    CarryStore carry() {
        return carry;
    }

    Ledger ledger() {
        return ledger;
    }

    Population population() {
        return population;
    }
}
