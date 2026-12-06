package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * M11 T8: with no enemy building or unit known while the enemy still stands, the mop-up sweeps toward land its faction
 * has not explored (an enemy centre founded out of sight), nearest the enemy's start first, ties by (x, z); never
 * through the fog.
 */
final class MopUpSweepTest {
    private static SimHarness fogged() {
        SimHarness h = SimHarness.builder()
                .size(160, 160)
                .yBand(0, 8, 1)
                .factions(2)
                .rules(MatchRules.DEFAULTS.withPlay(HeadlessMatch.FOGGED))
                .build();
        h.publishAll(VoxelFixtures.flat(160, 160, 8, 1));
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(DepthScene.CENTRE, DepthScene.OWN, 20, 20, 0));
        h.step();
        h.step();
        return h;
    }

    @Test
    void theSweepGoesToUnexploredCellsNearestTheEnemyStartFirstAndSkipsWhatIsSeen() {
        SimHarness h = fogged();
        AiBudget budget = new AiBudget(AiBudget.CAP);
        AiView v = new AiView(h.core().queries(), DepthScene.OWN.value(), budget);
        Base base = Base.of(v);
        List<Vec2d> cells = MopUp.unexplored(v, budget, base);
        assertThat(cells).isNotEmpty().hasSizeLessThanOrEqualTo(MopUp.SWEEP_PLACES);
        for (Vec2d c : cells) {
            assertThat(v.explored(c.x(), c.z()))
                    .as("(%s, %s) is in the fog", c.x(), c.z())
                    .isFalse();
        }
        for (int k = 1; k < cells.size(); k++) {
            double a = DetMath.length(
                    cells.get(k - 1).x() - base.enemyX(), cells.get(k - 1).z() - base.enemyZ());
            double b = DetMath.length(
                    cells.get(k).x() - base.enemyX(), cells.get(k).z() - base.enemyZ());
            assertThat(b).as("nearest the enemy's start first").isGreaterThanOrEqualTo(a);
        }
        assertThat(MopUp.unexplored(v, new AiBudget(AiBudget.CAP), base))
                .as("deterministic")
                .isEqualTo(cells);
    }

    @Test
    void withNothingKnownTheSweepPlacesAreTheUnexploredCellsAlone() {
        SimHarness h = fogged();
        AiBudget budget = new AiBudget(AiBudget.CAP);
        AiView v = new AiView(h.core().queries(), DepthScene.OWN.value(), budget);
        Base base = Base.of(v);
        assertThat(MopUp.sweepPlaces(v, budget, base)).isEqualTo(MopUp.unexplored(v, new AiBudget(AiBudget.CAP), base));
    }
}
