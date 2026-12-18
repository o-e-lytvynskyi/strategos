package dev.strategos.mod.server.fog;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.ObserverScope;
import dev.strategos.core.sim.replicate.FogAudience;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * NET-01.7 / FOW-07: the fog gate over match ids and per-unit visibility: another match's member never sees a body;
 * a player outside the match cannot see its bodies; when the lookup of the viewer's match throws, the body stays
 * hidden. Under fog an enemy needs the viewer's VisibilityIndex.
 */
class FogGateTest {
    private static final UUID VIEWER = UUID.fromString("00000000-0000-0000-0000-000000000007");

    @Test
    void decidesByMatch() {
        assertThat(FogGate.decide(3, 0)).as("a player in no match").isFalse();
        assertThat(FogGate.decide(3, 3)).as("a member of the body's match").isTrue();
        assertThat(FogGate.decide(3, 4)).as("a member of another match").isFalse();
    }

    @Test
    void hidesWhenTheLookupThrows() {
        assertThat(FogGate.canSee(3, VIEWER, uuid -> 3)).isTrue();
        assertThat(FogGate.canSee(3, VIEWER, uuid -> 4)).isFalse();
        assertThat(FogGate.canSee(3, VIEWER, uuid -> {
                    throw new IllegalStateException("no registry");
                }))
                .isFalse();
    }

    @Test
    void perUnitVisibility() {
        assertThat(FogGate.canSee(3, 10, 1, 3, 0, 2, false, null))
                .as("an unavailable index cannot expose enemies")
                .isFalse();
        assertThat(FogGate.canSee(3, 10, 0, 3, 0, 2, false, null))
                .as("own faction")
                .isTrue();
        assertThat(FogGate.canSee(3, 10, 1, 3, -1, 2, false, null))
                .as("an invalid faction is not an observer")
                .isFalse();
        assertThat(FogGate.canSee(3, 10, 1, 4, 0, 2, false, null))
                .as("other match")
                .isFalse();
        assertThat(FogGate.canSee(3, 10, 1, 0, 0, 2, false, null))
                .as("no match")
                .isFalse();
    }

    @Test
    void onlyExplicitObserversBypassFactionSightWithinTheirMatch() {
        assertThat(FogGate.canSee(3, 10, 1, 3, -1, 2, true, null)).isTrue();
        assertThat(FogGate.canSee(3, 10, 1, 4, -1, 2, true, null)).isFalse();
        assertThat(FogGate.canSee(3, 10, 1, 0, -1, 2, true, null)).isFalse();
        assertThat(FogGate.canSee(3, 10, 1, 3, 2, 2, false, null)).isFalse();
        assertThat(FogGate.decide(0, 0)).as("missing match IDs deny").isFalse();
    }

    @Test
    void teamObserverUsesFactionSightWhileAllObserverSeesHiddenEnemies() {
        ObserverScope team = ObserverScope.ofFaction(new FactionSlot(0));
        assertThat(FogGate.canSee(3, 10, 0, 3, team.faction(), 2, team.isAll(), null))
                .isTrue();
        assertThat(FogGate.canSee(3, 10, 1, 3, team.faction(), 2, team.isAll(), null))
                .isFalse();
        assertThat(FogGate.canSee(3, 10, 1, 3, ObserverScope.ALL.faction(), 2, ObserverScope.ALL.isAll(), null))
                .isTrue();
    }

    @Test
    void bodyGateAgreesWithTheLegacyAudienceForRevealedAndFoggedSeats() {
        for (int faction : new int[] {-1, 0, 1, 2}) {
            for (int flags = 0; flags < 8; flags++) {
                boolean member = (flags & 1) != 0;
                boolean allObserver = (flags & 2) != 0;
                boolean revealMap = (flags & 4) != 0;
                boolean valid = faction >= 0 && faction < 2;
                var evidence = new FogAudience.Evidence(
                        member, allObserver, faction == 1, false, valid && revealMap, false, false);
                assertThat(FogGate.canSee(3, 10, 1, member ? 3 : 4, faction, 2, allObserver, revealMap, null))
                        .isEqualTo(FogAudience.allows(FogAudience.Channel.BODY.name(), evidence));
            }
        }
    }

    @Test
    void revealMapAppliesThroughFogAudienceOnlyToValidMatchParticipants() {
        assertThat(FogGate.canSee(3, 10, 1, 3, 0, 2, false, true, null))
                .as("seated participant under revealMap")
                .isTrue();
        assertThat(FogGate.canSee(3, 10, 1, 3, -1, 2, true, true, null))
                .as("explicit observer under revealMap")
                .isTrue();
        assertThat(FogGate.canSee(3, 10, 1, 3, -1, 2, false, true, null))
                .as("non-observer with invalid faction still fails closed")
                .isFalse();
        assertThat(FogGate.canSee(3, 10, 1, 4, 0, 2, false, true, null))
                .as("other match never sees body even under revealMap")
                .isFalse();
        assertThat(FogGate.canSee(3, 10, 1, 0, 0, 2, false, true, null))
                .as("outsider never sees body even under revealMap")
                .isFalse();
    }
}
