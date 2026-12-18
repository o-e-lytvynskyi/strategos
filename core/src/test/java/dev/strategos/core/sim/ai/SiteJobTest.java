package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.JobCursor;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/**
 * M11 T7 (AI-10): a site search is a resumable pure job. Stepped in small allowances it reaches the site one run
 * reaches, no step spends past its allowance, its cursor is saved between thinks and cleared on delivery, and a cursor
 * of another search or an old one is not resumed.
 */
final class SiteJobTest {
    /** The listing of the candidates and two walks (the first of a search) just fit. */
    private static final int ALLOWANCE = 3_700;

    private static SiteJob house(DepthScene s, AiView view) {
        return house(view, SiteJob.KIND_HOUSE, 0);
    }

    /** A house search of slot {@code kind}, wanted {@code dx} blocks east of the centre. */
    private static SiteJob house(AiView view, int kind, double dx) {
        Base base = Base.of(view);
        return SiteJob.site(kind, base, DepthScene.HOUSE, base.x() + dx, base.z(), -1, false);
    }

    private static AiView view(DepthScene s, AiBudget budget) {
        return new AiView(s.h.core().queries(), DepthScene.OWN.value(), budget);
    }

    @Test
    void aSteppedSearchFindsTheSiteOfOneRun() {
        DepthScene s = new DepthScene();
        AiBudget whole = new AiBudget(Integer.MAX_VALUE / 2);
        int[] site = house(s, view(s, whole)).complete(view(s, whole), whole);
        assertThat(site).isNotNull();
        // a first step that only lists the candidates and looks at the nearest few, then steps that finish the search
        AiBudget first = new AiBudget(AiBudget.CAP);
        AiView fv = view(s, first);
        AiJob.Step begun = house(s, fv).advance(fv, first, 0, 700);
        assertThat(begun.done()).isFalse();
        assertThat(begun.cursor()).as("the first step got past some candidates").isGreaterThan(0);
        long cursor = begun.cursor();
        int steps = 1;
        AiJob.Step step;
        do {
            AiBudget budget = new AiBudget(AiBudget.CAP);
            AiView v = view(s, budget);
            step = house(s, v).advance(v, budget, cursor, ALLOWANCE);
            assertThat(budget.spent()).as("step " + steps).isLessThanOrEqualTo(ALLOWANCE);
            cursor = step.cursor();
            steps++;
        } while (!step.done() && steps < 200);
        assertThat(step.found()).isTrue();
        assertThat(new int[] {step.x(), step.z()}).isEqualTo(site);
        assertThat(steps).as("the allowance cannot hold this whole search").isGreaterThan(1);
    }

    @Test
    void aSearchThatFitsTheAllowanceDeliversInTheThinkThatAsksAndLeavesNoCursor() {
        DepthScene s = new DepthScene();
        AiState state = new AiState();
        AiBudget budget = new AiBudget(AiBudget.CAP);
        AiView v = view(s, budget);
        AiJob.Step step = AiJob.drive(state, house(s, v), v, budget);
        assertThat(step.done()).isTrue();
        assertThat(step.found()).isTrue();
        assertThat(state.isEmpty()).isTrue();
        assertThat(budget.spent()).isLessThanOrEqualTo(AiJob.STEP_ALLOWANCE);
    }

    @Test
    void aWantedPointInExploredFogFindsASiteInOneThink() {
        SimHarness h = SimHarness.builder()
                .size(160, 160)
                .yBand(0, 8, 1)
                .rules(MatchRules.DEFAULTS.withPlay(HeadlessMatch.FOGGED))
                .build();
        h.publishAll(VoxelFixtures.flat(160, 160, 8, 1));
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(DepthScene.CENTRE, DepthScene.OWN, 20, 20, 0));
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(DepthScene.CENTRE, DepthScene.ENEMY, 120, 120, 0));
        h.step();
        Objects.requireNonNull(KernelAccess.state(h.core()).visionSystem())
                .grid(DepthScene.OWN.value())
                .exploreAll();

        AiState state = new AiState();
        AiBudget budget = new AiBudget(AiBudget.CAP);
        AiView v = new AiView(h.core().queries(), DepthScene.OWN.value(), budget);
        Base base = Base.of(v);
        double wantX = base.x() + SiteFinder.REACH;
        assertThat(v.positivelySees(wantX, base.z())).isFalse();
        assertThat(v.explored(wantX, base.z())).isTrue();

        SiteJob job = SiteJob.site(SiteJob.KIND_STEP, base, DepthScene.HOUSE, wantX, base.z(), -1, false);
        AiJob.Step step = AiJob.drive(state, job, v, budget);

        assertThat(step.found()).isTrue();
        assertThat(state.isEmpty()).isTrue();
        assertThat(v.placementRefusal(DepthScene.HOUSE, step.x(), step.z())).isNull();
    }

    @Test
    void aSearchThatDoesNotFitIsSavedAndTakenUpTheNextThink() {
        DepthScene s = new DepthScene();
        AiState state = new AiState();
        AiBudget small = new AiBudget(1_000); // lists the candidates and cannot afford a walk
        AiView v = view(s, small);
        AiJob.Step first = AiJob.drive(state, house(s, v), v, small);
        assertThat(first.done()).isFalse();
        assertThat(state.jobs()).hasSize(1);
        JobCursor saved = state.jobs().get(0);
        assertThat(saved.kind()).isEqualTo(SiteJob.KIND_HOUSE);
        assertThat(saved.result()).isEqualTo(house(s, v).key());
        AiBudget budget = new AiBudget(AiBudget.CAP);
        AiView again = view(s, budget);
        AiJob.Step last = AiJob.drive(state, house(s, again), again, budget);
        assertThat(last.done()).isTrue();
        assertThat(last.found()).isTrue();
        assertThat(state.isEmpty()).as("delivered: nothing kept").isTrue();
    }

    @Test
    void aCursorOfAnotherSearchIsNotResumed() {
        DepthScene s = new DepthScene();
        AiBudget budget = new AiBudget(AiBudget.CAP);
        AiView v = view(s, budget);
        AiState state = new AiState();
        // a cursor far down the order, of other inputs: resuming it would skip the near candidates
        state.putJob(new JobCursor(
                SiteJob.KIND_HOUSE, 4_000L << 16, v.tick(), house(s, v).key() + 1));
        AiJob.Step step = AiJob.drive(state, house(s, v), v, budget);
        AiBudget whole = new AiBudget(Integer.MAX_VALUE / 2);
        int[] site = house(s, v).complete(view(s, whole), whole);
        assertThat(step.found()).isTrue();
        assertThat(new int[] {step.x(), step.z()}).isEqualTo(site);
        assertThat(state.isEmpty()).isTrue();
    }

    @Test
    void aCursorHeldPastTheLimitGivesUpAndIsCleared() {
        DepthScene s = new DepthScene();
        s.ticks(5);
        AiBudget budget = new AiBudget(AiBudget.CAP);
        AiView v = view(s, budget);
        AiState state = new AiState();
        state.putJob(new JobCursor(
                SiteJob.KIND_HOUSE,
                0,
                v.tick() - AiJob.MAX_AGE_TICKS - 1,
                house(s, v).key()));
        AiJob.Step step = AiJob.drive(state, house(s, v), v, budget);
        assertThat(step.done()).isTrue();
        assertThat(step.found()).isFalse();
        assertThat(state.isEmpty()).isTrue();
    }

    @Test
    void aSecondCentreSearchSteppedFindsWhatOneRunFinds() {
        DepthScene s = new DepthScene();
        AiBudget whole = new AiBudget(Integer.MAX_VALUE / 2);
        AiView wv = view(s, whole);
        Base base = Base.of(wv);
        int[] site = SiteJob.neutral(base, DepthScene.CENTRE).complete(wv, whole);
        assertThat(site).isNotNull();
        long cursor = 0;
        AiJob.Step step;
        int steps = 0;
        do {
            AiBudget budget = new AiBudget(AiBudget.CAP);
            AiView v = view(s, budget);
            step = SiteJob.neutral(base, DepthScene.CENTRE).advance(v, budget, cursor, 400);
            cursor = step.cursor();
            steps++;
        } while (!step.done() && steps < 500);
        assertThat(new int[] {step.x(), step.z()}).isEqualTo(site);
    }

    @Test
    void aCursorNobodyAsksForAnyMoreExpires() {
        AiState state = new AiState();
        state.putJob(new JobCursor(SiteJob.KIND_HOUSE, 5, 1_000, 7));
        state.putJob(new JobCursor(SiteJob.KIND_CENTRE, 5, 1_400, 7));
        AiJob.expire(state, 1_000 + AiJob.MAX_AGE_TICKS);
        assertThat(state.jobs()).hasSize(2);
        AiJob.expire(state, 1_000 + AiJob.MAX_AGE_TICKS + 1);
        assertThat(state.jobs()).extracting(JobCursor::kind).containsExactly(SiteJob.KIND_CENTRE);
    }

    @Test
    void twoCallersPendingInTurnEachFinishWhatTheirOwnRunFinds() {
        DepthScene s = new DepthScene();
        AiBudget whole = new AiBudget(Integer.MAX_VALUE / 2);
        AiView wv = view(s, whole);
        int[] houseSite = house(wv, SiteJob.KIND_HOUSE, 0).complete(wv, whole);
        int[] stepSite = house(wv, SiteJob.KIND_STEP, 12).complete(wv, whole);
        assertThat(houseSite).isNotNull();
        assertThat(stepSite).isNotNull();
        AiState state = new AiState();
        AiJob.Step[] last = new AiJob.Step[2];
        int[] kinds = {SiteJob.KIND_HOUSE, SiteJob.KIND_STEP};
        double[] wants = {0, 12};
        int thinks = 0;
        // thinks too small to finish, then big enough: each caller's cursor must survive the other's turns
        for (int round = 0;
                round < 40 && (last[0] == null || !last[0].done() || last[1] == null || !last[1].done());
                round++) {
            for (int who = 0; who < 2; who++) {
                if (last[who] != null && last[who].done()) {
                    continue;
                }
                AiBudget budget = new AiBudget(round < 2 ? 800 : 3_700);
                AiView v = view(s, budget);
                last[who] = AiJob.drive(state, house(v, kinds[who], wants[who]), v, budget);
                thinks++;
            }
        }
        assertThat(thinks).as("each caller took more than one think").isGreaterThan(4);
        assertThat(new int[] {last[0].x(), last[0].z()}).isEqualTo(houseSite);
        assertThat(new int[] {last[1].x(), last[1].z()}).isEqualTo(stepSite);
        assertThat(state.isEmpty()).isTrue();
    }

    @Test
    void aSearchOutOfWorkInsideTheReachWalkLooksAtThatSiteAgainNextThink() {
        DepthScene s = new DepthScene();
        AiBudget whole = new AiBudget(Integer.MAX_VALUE / 2);
        AiView wv = view(s, whole);
        int[] site = house(wv, SiteJob.KIND_HOUSE, 0).complete(wv, whole);
        // listing and the first site's probe fit the think's cap, its two walks (2,800 units) do not
        AiBudget tight = new AiBudget(3_300);
        AiView tv = view(s, tight);
        int before = tight.spent();
        AiJob.Step first = house(tv, SiteJob.KIND_HOUSE, 0).advance(tv, tight, 0, AiJob.STEP_ALLOWANCE);
        assertThat(first.done()).isFalse();
        assertThat(tight.spent() - before).as("no walk was charged").isLessThan(2 * AiBudget.WALK);
        long looksAtCursor = first.cursor() & 0xFFFF;
        assertThat(looksAtCursor).as("the site not yet counted as a look").isZero();
        // a saved cursor, restored into another state, resumes at that very candidate
        AiState state = new AiState();
        state.putJob(new JobCursor(
                SiteJob.KIND_HOUSE,
                first.cursor(),
                tv.tick(),
                house(tv, SiteJob.KIND_HOUSE, 0).key()));
        AiState restored = new AiState();
        restored.restore(state.save());
        assertThat(restored.mix(1)).isEqualTo(state.mix(1));
        AiBudget budget = new AiBudget(AiBudget.CAP);
        AiView v = view(s, budget);
        AiJob.Step done = AiJob.drive(restored, house(v, SiteJob.KIND_HOUSE, 0), v, budget);
        assertThat(done.found()).isTrue();
        assertThat(new int[] {done.x(), done.z()}).isEqualTo(site);
        assertThat(List.copyOf(restored.jobs())).isEmpty();
    }

    /**
     * M13 T15: where the listing and the nodes' work slots leave a step's allowance less than the two walks of a first
     * look (savanna: 2,780 left, 2,800 asked), the first look of the step walks anyway, within the think's cap. A step
     * that waited for the allowance would hold its cursor at that site for ever.
     */
    @Test
    void theFirstLookOfAStepWalksOverTheAllowanceWithinTheThinksCap() {
        DepthScene s = new DepthScene();
        AiBudget budget = new AiBudget(AiBudget.CAP);
        AiView v = view(s, budget);
        AiJob.Step step = house(v, SiteJob.KIND_HOUSE, 0).advance(v, budget, 0, 3_300);
        assertThat(budget.spent()).as("two walks charged past the allowance").isGreaterThan(3_300);
        assertThat(budget.spent()).isLessThanOrEqualTo(AiBudget.CAP);
        assertThat(step.done() || (step.cursor() & 0xFFFF) > 0)
                .as("the step took a look: it found the site or counted one")
                .isTrue();
    }

    /** The overrun is bounded: whatever the allowance, a step spends at most it and the walks of one look. */
    @Test
    void aStepNeverSpendsMoreThanItsAllowanceAndTheWalksOfItsFirstLook() {
        DepthScene s = new DepthScene();
        for (int allowance = 0; allowance <= AiJob.STEP_ALLOWANCE; allowance += 250) {
            AiBudget budget = new AiBudget(AiBudget.CAP);
            AiView v = view(s, budget);
            house(v, SiteJob.KIND_HOUSE, 0).advance(v, budget, 0, allowance);
            assertThat(budget.spent())
                    .as("allowance %d", allowance)
                    .isLessThanOrEqualTo(AiJob.STEP_ALLOWANCE + 2 * AiBudget.WALK);
        }
    }

    /** An allowance already spent by the listing walks nothing, first look or not. */
    @Test
    void anAllowanceSpentByTheListingLeavesNoWalk() {
        DepthScene s = new DepthScene();
        AiBudget budget = new AiBudget(AiBudget.CAP);
        AiView v = view(s, budget);
        AiJob.Step step = house(v, SiteJob.KIND_HOUSE, 0).advance(v, budget, 0, 100);
        assertThat(step.done()).isFalse();
        assertThat(budget.spent()).as("no walk was charged").isLessThan(AiBudget.WALK);
    }

    @Test
    void theNeutralListIsGeometryAloneSoACursorMeansTheSameCandidateEveryThink() {
        DepthScene s = new DepthScene();
        AiBudget a = new AiBudget(Integer.MAX_VALUE / 2);
        AiView av = view(s, a);
        Base base = Base.of(av);
        SiteJob job = SiteJob.neutral(base, DepthScene.CENTRE);
        int listed = a.spent();
        job.advance(av, a, 0, 0);
        int first = a.spent() - listed;
        s.building(DepthScene.HOUSE, DepthScene.OWN, 70, 20); // a change of the match's territory and buildings
        AiBudget b = new AiBudget(Integer.MAX_VALUE / 2);
        AiView bv = view(s, b);
        job.advance(bv, b, 0, 0);
        assertThat(b.spent())
                .as("the same candidates are listed after the match changed")
                .isEqualTo(first);
    }
}
