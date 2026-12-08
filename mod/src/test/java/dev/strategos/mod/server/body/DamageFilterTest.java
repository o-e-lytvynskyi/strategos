package dev.strategos.mod.server.body;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.mod.server.body.DamageFilter.Cause;
import org.junit.jupiter.api.Test;

/** MATCH-09 (M13 §2.8): the decision of which damage a unit's body takes. */
class DamageFilterTest {
    @Test
    void theWorldAndTheMatchsOwnUnitsHurt() {
        assertThat(DamageFilter.accepts(Cause.NONE, false)).isTrue();
        assertThat(DamageFilter.accepts(Cause.UNIT, false)).isTrue();
    }

    @Test
    void aPlayerHurtsOnlyAsAMember() {
        assertThat(DamageFilter.accepts(Cause.PLAYER, true)).isTrue();
        assertThat(DamageFilter.accepts(Cause.PLAYER, false)).isFalse();
    }

    @Test
    void aMobNeverHurts() {
        assertThat(DamageFilter.accepts(Cause.OTHER, true)).isFalse();
        assertThat(DamageFilter.accepts(Cause.OTHER, false)).isFalse();
    }

    @Test
    void noCausingEntityIsTheWorld() {
        assertThat(DamageFilter.causeOf(null, false)).isEqualTo(Cause.NONE);
    }
}
