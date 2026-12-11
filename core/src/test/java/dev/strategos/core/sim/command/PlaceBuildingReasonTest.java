package dev.strategos.core.sim.command;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.PlacementRules;
import dev.strategos.core.protocol.RejectReason;
import org.junit.jupiter.api.Test;

/** CMB-15: a refused placement never carries the reason a catapult's minimum range does. */
class PlaceBuildingReasonTest {
    @Test
    void placementSpacingKeepsTooCloseAndNoRuleGivesTheMinRangeReason() {
        assertThat(PlaceBuildingRule.reason(PlacementRules.Rule.SPACING)).isEqualTo(RejectReason.TOO_CLOSE);
        for (PlacementRules.Rule rule : PlacementRules.Rule.values()) {
            assertThat(PlaceBuildingRule.reason(rule)).isNotEqualTo(RejectReason.BELOW_MIN_RANGE);
        }
    }
}
