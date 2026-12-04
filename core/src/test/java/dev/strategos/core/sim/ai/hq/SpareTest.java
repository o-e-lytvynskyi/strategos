package dev.strategos.core.sim.ai.hq;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** What a base may give away (M11 T11): only workers that {@code transfer} could actually move count. */
class SpareTest {
    @Test
    void aDonorWhoseWorkersAreAllGarrisonedHasNothingToSpare() {
        assertThat(Headquarters.spare(13, 9, 0)).isZero();
    }

    @Test
    void theSpareIsTheSurplusOverTheFloorCappedByTheMovable() {
        assertThat(Headquarters.spare(13, 9, 10)).isEqualTo(4);
        assertThat(Headquarters.spare(13, 9, 2)).isEqualTo(2);
        assertThat(Headquarters.spare(8, 9, 8)).isZero();
    }
}
