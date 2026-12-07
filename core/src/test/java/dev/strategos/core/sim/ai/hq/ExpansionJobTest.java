package dev.strategos.core.sim.ai.hq;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.SpawnDeposit;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiJob;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.DepthScene;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.JobCursor;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * M11 T8 (AI-11): the expansion search scores the places a second centre may go and keeps the best, as a pure job:
 * stepped it reaches what one run reaches, its cursor survives a save, and its score is the resources in reach,
 * less the way home, less the threat.
 */
final class ExpansionJobTest {
    private static final TemplateId QUARRY = new TemplateId("strategos:building/quarry_large");
    private static final Map<String, Integer> STONE = Map.of("stone", 1);

    private static AiView view(DepthScene s, AiBudget budget) {
        return new AiView(s.h.core().queries(), DepthScene.OWN.value(), budget);
    }

    private static ExpansionJob job(AiView v, Map<String, Integer> ratio) {
        return ExpansionJob.of(v, DepthScene.CENTRE, ratio);
    }

    private static void deposit(DepthScene s, int x, int z) {
        s.h.submit(PlayerSlot.ADMIN, new SpawnDeposit(QUARRY, x, z));
        s.h.step();
    }

    private static int[] whole(DepthScene s, Map<String, Integer> ratio) {
        AiBudget whole = new AiBudget(Integer.MAX_VALUE / 2);
        AiView v = view(s, whole);
        AiJob.Step step = job(v, ratio).complete(v, whole);
        assertThat(step.found()).as("a place was found").isTrue();
        return new int[] {step.x(), step.z()};
    }

    @Test
    void theSiteIsFarEnoughFromTheCentreAndThePlaceWithTheMostIsChosen() {
        DepthScene s = new DepthScene();
        int[] bare = whole(s, STONE);
        // nothing to gather anywhere: the nearest place, 64 blocks from the centre's middle (25, 25); the middle is the
        // corner + 5
        assertThat(Math.hypot(bare[0] + 5 - 25, bare[1] + 5 - 25)).isBetween(64.0, 66.0);
        deposit(s, 150, 20); // a quarry 130 blocks east: only the places in the east reach it
        int[] with = whole(s, STONE);
        double before = Math.hypot(bare[0] + 5 - 150, bare[1] + 5 - 20);
        double after = Math.hypot(with[0] + 5 - 150, with[1] + 5 - 20);
        assertThat(after).as("the site moved toward the quarry").isLessThan(before);
        assertThat(after).as("and within the economy's reach of it").isLessThanOrEqualTo(128);
    }

    @Test
    void theBestPlaceBeatsEveryOtherPlaceItCouldHaveTaken() {
        DepthScene s = new DepthScene();
        deposit(s, 150, 20);
        AiBudget whole = new AiBudget(Integer.MAX_VALUE / 2);
        AiView v = view(s, whole);
        ExpansionJob job = job(v, STONE);
        AiJob.Step best = job.complete(v, whole);
        long top = job.scoreAt(v, best.x() + 5, best.z() + 5);
        for (int x = 20; x < 150; x += 12) {
            for (int z = 20; z < 150; z += 12) {
                double home = Math.hypot(x - 25, z - 25);
                if (home >= 64 && home <= 120) {
                    assertThat(job.scoreAt(v, x, z)).as("(%d, %d)", x, z).isLessThanOrEqualTo(top);
                }
            }
        }
    }

    @Test
    void aKnownEnemyBuildingLowersAPlaceAndTheWayHomeCostsPerBlock() {
        DepthScene s = new DepthScene(); // the enemy's centre stands at (120, 120)
        AiBudget budget = new AiBudget(Integer.MAX_VALUE / 2);
        AiView v = view(s, budget);
        ExpansionJob job = job(v, Map.of());
        var own = v.buildings().get(0).footprint();
        double middle = own.anchorX() + own.spanX() / 2.0; // the own centre's middle, on both axes
        double home = dev.strategos.core.shared.DetMath.length(110 - middle, 110 - middle);
        long score = job.scoreAt(v, 110, 110);
        assertThat(score).isEqualTo(-Math.round(ExpansionJob.PER_BLOCK * home) - ExpansionJob.PER_BUILDING);
        assertThat(job.scoreAt(v, middle + 80, middle))
                .as("the same ground away from the enemy: no threat")
                .isGreaterThan(score);
    }

    @Test
    void aSteppedSearchFindsWhatOneRunFinds() {
        DepthScene s = new DepthScene();
        deposit(s, 150, 20);
        int[] site = whole(s, STONE);
        long cursor = 0;
        AiJob.Step step;
        int steps = 0;
        do {
            AiBudget budget = new AiBudget(AiBudget.CAP);
            AiView v = view(s, budget);
            step = job(v, STONE).advance(v, budget, cursor, 900);
            assertThat(budget.spent()).as("step " + steps).isLessThanOrEqualTo(900 + 1_000);
            cursor = step.cursor();
            steps++;
        } while (!step.done() && steps < 500);
        assertThat(steps).as("the allowance cannot hold this whole search").isGreaterThan(2);
        assertThat(new int[] {step.x(), step.z()}).isEqualTo(site);
    }

    @Test
    void aSavedCursorResumesAfterARestore() {
        DepthScene s = new DepthScene();
        deposit(s, 150, 20);
        int[] site = whole(s, STONE);
        AiState state = new AiState();
        AiBudget small = new AiBudget(AiBudget.CAP);
        AiView v = view(s, small);
        // the first think gets a few places in, then is saved
        AiJob.Step first = job(v, STONE).advance(v, small, 0, 700);
        assertThat(first.done()).isFalse();
        state.putJob(new JobCursor(
                ExpansionJob.KIND, first.cursor(), v.tick(), job(v, STONE).key()));
        AiState restored = new AiState();
        restored.restore(state.save());
        assertThat(restored.mix(1)).isEqualTo(state.mix(1));
        AiJob.Step last;
        int thinks = 0;
        do {
            AiBudget budget = new AiBudget(AiBudget.CAP);
            AiView again = view(s, budget);
            last = AiJob.drive(restored, job(again, STONE), again, budget);
            thinks++;
        } while (!last.done() && thinks < 100);
        assertThat(last.found()).isTrue();
        assertThat(new int[] {last.x(), last.z()}).isEqualTo(site);
        assertThat(restored.isEmpty()).as("delivered: nothing kept").isTrue();
    }

    @Test
    void aSearchFromOtherCentresIsAnotherSearch() {
        DepthScene s = new DepthScene();
        AiBudget budget = new AiBudget(AiBudget.CAP);
        AiView v = view(s, budget);
        long one = job(v, STONE).key();
        s.building(DepthScene.CENTRE, DepthScene.OWN, 140, 20);
        AiView w = view(s, new AiBudget(AiBudget.CAP));
        assertThat(job(w, STONE).key()).isNotEqualTo(one);
        assertThat(ExpansionJob.KIND).isNotIn(1, 2, 3, 4, 5); // SiteJob's kinds
    }

    @Test
    void aDepositInTheFogDoesNotMoveTheChosenSite() {
        DepthScene s = new DepthScene();
        int[] bare = whole(s, STONE);
        deposit(s, 150, 20); // rich, east: seen, it draws the site toward it (the first test)
        AiBudget whole = new AiBudget(Integer.MAX_VALUE / 2);
        AiView fogged = Fog.view(s, whole, x -> x < 100, false); // the quarry's ground is unexplored
        AiJob.Step step = job(fogged, STONE).complete(fogged, whole);
        assertThat(new int[] {step.x(), step.z()})
                .as("what is not known is not scored")
                .isEqualTo(bare);
        AiBudget open = new AiBudget(Integer.MAX_VALUE / 2);
        AiView seen = Fog.view(s, open, x -> true, false);
        AiJob.Step moved = job(seen, STONE).complete(seen, open);
        assertThat(new int[] {moved.x(), moved.z()}).as("explored, it does").isNotEqualTo(bare);
    }

    @Test
    void aSearchAtRealDensityFinishesWithinTheJobsMaxAge() {
        DepthScene s = new DepthScene();
        for (int x = 8; x < 150; x += 6) { // about 600 deposits: far denser than a map's resources
            for (int z = 8; z < 150; z += 6) {
                s.h.submit(PlayerSlot.ADMIN, new SpawnDeposit(QUARRY, x, z));
            }
        }
        s.h.step();
        AiState state = new AiState();
        AiJob.Step last;
        int thinks = 0;
        do {
            AiBudget budget = new AiBudget(AiBudget.CAP);
            AiView v = view(s, budget);
            last = AiJob.drive(state, job(v, STONE), v, budget);
            assertThat(budget.spent()).as("think %d", thinks).isLessThanOrEqualTo(AiJob.STEP_ALLOWANCE + 100);
            thinks++;
        } while (!last.done() && thinks < 100);
        assertThat(last.found()).isTrue();
        assertThat(thinks)
                .as("thinks; at 40 ticks each it must stay within the job's age")
                .isLessThanOrEqualTo(15);
    }
}
