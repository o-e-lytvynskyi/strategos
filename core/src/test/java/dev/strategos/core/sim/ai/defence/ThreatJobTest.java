package dev.strategos.core.sim.ai.defence;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.HeadlessMatch;
import dev.strategos.core.sim.ai.board.Threat;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * M11 T12: the threats are the clusters of the enemy units seen (single linkage within 16 blocks, across the grid's
 * bins) that stand in our land, at our buildings or in an ally's land; a pure function of the view, in a fixed order,
 * charged to the budget.
 */
class ThreatJobTest {
    private static List<Threat> threats(DefenceScene s) {
        AiBudget budget = new AiBudget(AiBudget.CAP);
        return ThreatJob.run(new AiView(s.h.core().queries(), 0, budget), budget);
    }

    @Test
    void aChainOfUnitsWithin16BlocksOfEachOtherIsOneClusterWhateverTheBins() {
        DefenceScene s = new DefenceScene();
        for (int x = 25; x <= 85; x += 15) { // five units, 15 apart: bins of 16 are crossed again and again
            s.infantry(2, x, 20, 1);
        }
        List<Threat> found = threats(s);
        assertThat(found).hasSize(1);
        assertThat(found.get(0).members()).hasSize(5);
        assertThat(found.get(0).soldiers()).isEqualTo(5);
        assertThat(found.get(0).ally()).isFalse();
        assertThat(found.get(0).x()).as("the centroid").isEqualTo(55);
        assertThat(found.get(0).z()).isEqualTo(20);
    }

    @Test
    void aGapOfMoreThan16BlocksSplitsTwoClustersAndTheStrongerComesFirst() {
        DefenceScene s = new DefenceScene();
        s.infantry(2, 30, 20, 1);
        for (int x = 55; x <= 85; x += 10) { // 25 from the first, four units
            s.infantry(2, x, 20, 1);
        }
        List<Threat> found = threats(s);
        assertThat(found).hasSize(2);
        assertThat(found.get(0).members()).as("the four first").hasSize(4);
        assertThat(found.get(1).members()).hasSize(1);
        assertThat(found.get(0).strength()).isGreaterThan(found.get(1).strength());
    }

    @Test
    void theOrderDoesNotDependOnTheOrderTheUnitsAppeared() {
        DefenceScene a = new DefenceScene();
        a.infantry(2, 30, 20, 1);
        for (int x = 58; x <= 62; x += 2) {
            a.infantry(2, x, 40, 1);
        }
        DefenceScene b = new DefenceScene();
        for (int x = 62; x >= 58; x -= 2) {
            b.infantry(2, x, 40, 1);
        }
        b.infantry(2, 30, 20, 1);
        List<int[]> first = new ArrayList<>();
        List<int[]> second = new ArrayList<>();
        for (Threat t : threats(a)) {
            first.add(new int[] {t.x(), t.z(), (int) t.strength(), t.soldiers()});
        }
        for (Threat t : threats(b)) {
            second.add(new int[] {t.x(), t.z(), (int) t.strength(), t.soldiers()});
        }
        assertThat(first).hasSize(2);
        assertThat(first).usingRecursiveComparison().isEqualTo(second);
        assertThat(threats(a)).as("a second run of the same view").isEqualTo(threats(a));
    }

    @Test
    void aClusterInAnAllysLandIsAnAllyThreatAndOneInOursIsNot() {
        DefenceScene s = new DefenceScene();
        s.infantry(2, 128, 40, 2); // by the ally's centre at (120, 20)
        s.infantry(2, 40, 40, 2); // ours
        List<Threat> found = threats(s);
        assertThat(found).hasSize(2);
        assertThat(found).filteredOn(Threat::ally).hasSize(1);
        assertThat(found).filteredOn(t -> !t.ally()).hasSize(1);
        assertThat(found).filteredOn(Threat::ally).allMatch(t -> t.x() > 100);
    }

    @Test
    void aUnitInNeutralGroundFarFromEveryBuildingIsNoThreat() {
        DefenceScene s = new DefenceScene();
        s.infantry(2, 80, 80, 3); // beyond every territory, 60 and more from the nearest building
        assertThat(threats(s)).isEmpty();
    }

    @Test
    void anUnseenEnemyIsInNoThreat() {
        DefenceScene s = new DefenceScene("", 0, HeadlessMatch.FOGGED);
        s.infantry(2, 28, 28, 1); // in our sight
        s.infantry(2, 140, 140, 3); // by its own centre, out of it
        s.wait(2);
        List<Threat> found = threats(s);
        assertThat(found).as("only the one in sight").hasSize(1);
        assertThat(found.get(0).members()).hasSize(1);
    }

    @Test
    void itIsChargedToTheBudgetByTheUnitsListed() {
        DefenceScene s = new DefenceScene();
        s.infantry(2, 40, 40, 20);
        AiBudget budget = new AiBudget(AiBudget.CAP);
        AiView view = new AiView(s.h.core().queries(), 0, budget);
        assertThat(view.enemyUnits()).hasSize(20);
        view.buildings(); // read once: the view caches what it lists
        int before = budget.spent();
        List<Threat> found = ThreatJob.run(view, budget);
        assertThat(found).hasSize(1);
        assertThat(budget.spent() - before).isEqualTo(AiBudget.listing(20));

        AiBudget none = new AiBudget(AiBudget.CAP);
        none.exhaust();
        assertThat(ThreatJob.run(new AiView(s.h.core().queries(), 0, none), none))
                .as("no budget, no threats")
                .isEmpty();
    }
}
