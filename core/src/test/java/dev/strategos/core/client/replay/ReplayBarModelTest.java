package dev.strategos.core.client.replay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ReplayBarModelTest {
    @Test
    void mapsClampedFractionsRelativeToTheFirstRetainedTick() {
        var bar = new ReplayBarModel(1200, 1500, 2400, 2, true, 2);
        assertThat(bar.fraction()).isEqualTo(0.25f);
        assertThat(bar.tickAt(0.25f)).isEqualTo(1500);
        assertThat(bar.tickAt(-0.1f)).isEqualTo(1200);
        assertThat(bar.tickAt(1.1f)).isEqualTo(2400);
        assertThatThrownBy(() -> bar.tickAt(Float.NaN)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anEmptySegmentHasOneScrubPosition() {
        var bar = new ReplayBarModel(2400, 2400, 2400, 1, true, 1);
        assertThat(bar.fraction()).isZero();
        assertThat(bar.tickAt(1)).isEqualTo(2400);
    }
}
