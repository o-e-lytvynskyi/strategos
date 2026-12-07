package dev.strategos.core.sim.ai.manager;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.ai.HeadlessMatch;
import dev.strategos.core.sim.ai.StrategyScript;
import org.junit.jupiter.api.Test;

/** QA-12: the build order's reserve for Town does not hold a skirmish player's first soldiers back. */
class SoldierGuardTest {
    @Test
    void fewerSoldiersThanTheGuardAreTrainedPastTheReserve() {
        for (int soldiers = 0; soldiers < 6; soldiers++) {
            assertThat(ProductionManager.early(6, soldiers))
                    .as("%d soldiers", soldiers)
                    .isTrue();
        }
        assertThat(ProductionManager.early(6, 6)).isFalse();
        assertThat(ProductionManager.early(6, 20)).isFalse();
    }

    @Test
    void aGuardOfZeroLeavesTheReserveAlone() {
        assertThat(ProductionManager.early(0, 0)).isFalse();
    }

    @Test
    void theGuardIsAPerOpeningKnobDefaultingToTheScripts() {
        StrategyScript base = StrategyScript.parse(HeadlessMatch.read("ai/skirmish.json"));
        assertThat(base.early()).as("the base script's surplus-only rule").isZero();
        int rush = -1;
        for (int k = 0; k < base.openings().size(); k++) {
            if (base.openings().get(k).name().equals("rush")) {
                rush = k;
            }
        }
        assertThat(rush).isNotNegative();
        assertThat(base.opened(rush).early())
                .as("rush trains past Town's reserve")
                .isPositive();
        for (int k = 0; k < base.openings().size(); k++) {
            if (k != rush) {
                assertThat(base.opened(k).early())
                        .as(base.openings().get(k).name() + " keeps the script's")
                        .isEqualTo(base.early());
            }
        }
    }
}
