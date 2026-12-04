package dev.strategos.mod.server.fog;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.shared.Handle;
import org.junit.jupiter.api.Test;

class TrackingPairsTest {
    @Test
    void normalRefreshSchedulesOnlyVisibilityFlipsIncludingHandleReuse() {
        int lost = Handle.of(0, 1);
        int kept = Handle.of(1, 1);
        int old = Handle.of(2, 1);
        int reused = Handle.of(2, 2048);
        int gained = Handle.of(3, 1);

        assertThat(TrackingPairs.changed(new int[] {lost, kept, old}, new int[] {kept, gained, reused}, false))
                .containsExactly(lost, old, gained, reused);
    }

    @Test
    void changedRecipientGenerationRechecksPreviousAndCurrentVisibleBodies() {
        assertThat(TrackingPairs.changed(new int[] {1, 2}, new int[] {2, 3}, true))
                .containsExactly(1, 2, 3);
        assertThat(TrackingPairs.changed(new int[] {1, 2}, new int[] {2, 1}, false))
                .isEmpty();
    }
}
