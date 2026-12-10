package dev.strategos.core.sim.territory;

import static dev.strategos.core.sim.territory.DecayTest.BARRACKS_POINTS;
import static dev.strategos.core.sim.territory.DecayTest.BARRACKS_RATE;
import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/** MATCH-11 and TERR-04 (M14 T18): a cut-off building's points go to Gaia on a neutral's land, to the tile's owner at war. */
class OpenDecayTest {
    private static SimHarness open(int stanceOfOne) {
        SimHarness h = SimHarness.builder()
                .size(DecayTest.SIZE, DecayTest.SIZE)
                .yBand(0, 31, 1)
                .factions(2)
                .templates(TemplateSet.builtin())
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, true, false)))
                .build();
        h.publishAll(VoxelFixtures.flat(DecayTest.SIZE, DecayTest.SIZE, 32, 1));
        h.schedule(
                1,
                new DiplomacySetup(DiplomacyState.identity(2)
                        .openRelations()
                        .withStance(0, 1, stanceOfOne)
                        .withStance(1, 0, stanceOfOne)
                        .snapshot()));
        h.step();
        return h;
    }

    private static long[] decaySecond(SimHarness h, int barracks, long[][] before) {
        MatchState s = DecayTest.state(h);
        DecayTest.toASecond(h);
        before[0] = Objects.requireNonNull(DecayTest.row(DecayTest.state(h), barracks))
                .clone();
        h.step();
        assertThat(s.play().capture().gaia()).isPositive();
        return Objects.requireNonNull(DecayTest.row(DecayTest.state(h), barracks));
    }

    @Test
    void onANeutralsLandACutOffBuildingsPointsGoToGaiaNotToTheNeutral() {
        SimHarness h = open(DiplomacyState.NEUTRAL);
        int barracks = DecayTest.cutOffBarracksOnEnemyLand(h, 160, 40); // player 1's land, but neutral to player 0
        MatchState s = DecayTest.state(h);
        assertThat(s.diplomacy().neutral(0, 1)).isTrue();
        int gaia = s.play().capture().gaia();
        long[][] before = new long[1][];
        long[] after = decaySecond(h, barracks, before);
        assertThat(after[1]).as("the neutral takes nothing").isEqualTo(before[0].length > 1 ? before[0][1] : 0);
        assertThat(after[gaia])
                .as("Gaia takes the second")
                .isEqualTo((before[0].length > gaia ? before[0][gaia] : 0) + BARRACKS_RATE);
        assertThat(after[0]).isEqualTo(before[0][0] - BARRACKS_RATE);
        assertThat(DecayTest.state(h).buildings().faction(barracks)).isZero();
        assertThat(BARRACKS_POINTS).isPositive();
    }

    @Test
    void atWarTheTilesOwnerStillTakesTheRate() {
        SimHarness h = open(DiplomacyState.ENEMY);
        int barracks = DecayTest.cutOffBarracksOnEnemyLand(h, 160, 40);
        long[][] before = new long[1][];
        long[] after = decaySecond(h, barracks, before);
        assertThat(after[1]).isEqualTo(before[0][1] + BARRACKS_RATE);
        assertThat(after[0]).isEqualTo(before[0][0] - BARRACKS_RATE);
    }
}
