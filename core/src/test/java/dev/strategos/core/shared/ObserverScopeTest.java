package dev.strategos.core.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class ObserverScopeTest {
    @Test
    void distinguishesAllFromAFactionPerspective() {
        assertThat(ObserverScope.ALL.isAll()).isTrue();
        assertThat(ObserverScope.ALL.viewingFaction()).isEmpty();
        FactionSlot last = new FactionSlot(FactionSlot.MAX);
        ObserverScope team = ObserverScope.ofFaction(last);
        assertThat(team.isAll()).isFalse();
        assertThat(team.viewingFaction()).contains(last);
        assertThat(team).isEqualTo(new ObserverScope(FactionSlot.MAX)).isNotEqualTo(ObserverScope.ALL);
        assertThat(PlayerSlot.ADMIN.value()).isEqualTo(-1);
    }

    @Test
    void rejectsOutOfRangePerspectives() {
        assertThatIllegalArgumentException().isThrownBy(() -> new ObserverScope(-2));
        assertThatIllegalArgumentException().isThrownBy(() -> new ObserverScope(FactionSlot.MAX + 1));
    }
}
