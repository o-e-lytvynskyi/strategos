package dev.strategos.core.client.tutorial;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import dev.strategos.core.client.tutorial.TutorialProgress.Observation;
import dev.strategos.core.client.tutorial.TutorialProgress.Step;
import dev.strategos.core.content.ScenarioScript.State;
import dev.strategos.core.protocol.ScenarioObjectivesView;
import dev.strategos.core.protocol.ScenarioObjectivesView.ObjectiveView;
import java.util.List;
import org.junit.jupiter.api.Test;

/** UI-18 at L1: a match progresses through observed outcomes and can be paused, skipped or restarted. */
class TutorialProgressTest {
    private static final Observation EMPTY = new Observation(0, 0, 0, 0, 0, 0);

    @Test
    void scriptedOutcomesCompleteTheSixTopicsInOrder() {
        TutorialProgress progress = TutorialProgress.start(EMPTY);
        assertThat(progress.step()).isEqualTo(Step.CAMERA);

        progress = progress.observe(new Observation(1, 0, 0, 0, 0, 0), false);
        assertThat(progress.step()).isEqualTo(Step.SELECT);

        progress = progress.observe(new Observation(1, 1, 0, 0, 0, 0), false);
        assertThat(progress.step()).isEqualTo(Step.GATHER);

        progress = progress.observe(new Observation(1, 1, 25, 0, 0, 0), false);
        assertThat(progress.step()).isEqualTo(Step.BUILD);

        progress = progress.observe(new Observation(1, 1, 25, 1, 0, 0), false);
        assertThat(progress.step()).isEqualTo(Step.TRAIN);

        progress = progress.observe(new Observation(1, 1, 25, 1, 1, 0), false);
        assertThat(progress.step()).isEqualTo(Step.FIGHT);

        Observation victorious = new Observation(1, 1, 25, 1, 1, 1);
        progress = progress.observe(victorious, false);
        assertThat(progress.step()).isEqualTo(Step.COMPLETE);
        assertThat(progress.observe(victorious, true)).isSameAs(progress);
        assertThat(progress.skip(victorious)).isSameAs(progress);
    }

    @Test
    void wrongMetricAndEventsBeforeStepEntryCannotAdvance() {
        TutorialProgress progress = TutorialProgress.start(EMPTY);
        Observation early = new Observation(0, 2, 20, 2, 2, 2);
        progress = progress.observe(early, false);
        assertThat(progress.step()).isEqualTo(Step.CAMERA);

        Observation allIncreased = new Observation(1, 3, 30, 3, 3, 3);
        progress = progress.observe(allIncreased, false);
        assertThat(progress.step()).isEqualTo(Step.SELECT);
        assertThat(progress.observe(allIncreased, false)).isSameAs(progress);
        assertThat(progress.observe(early, false)).isSameAs(progress);

        Observation mixedRegression = new Observation(1, 4, 29, 3, 3, 3);
        assertThat(progress.observe(mixedRegression, false)).isSameAs(progress);
        assertThat(progress.observe(new Observation(1, 4, 30, 3, 3, 3), false).step())
                .isEqualTo(Step.GATHER);
    }

    @Test
    void preExistingProgressDoesNotCountAfterSkippingToItsStep() {
        Observation existing = new Observation(3, 4, 100, 2, 6, 7);
        TutorialProgress progress = TutorialProgress.start(existing);
        assertThat(progress.observe(existing, false)).isSameAs(progress);

        Observation beforeSkip = new Observation(3, 5, 110, 2, 6, 7);
        progress = progress.skip(beforeSkip);
        assertThat(progress.step()).isEqualTo(Step.SELECT);
        assertThat(progress.observe(beforeSkip, false)).isSameAs(progress);

        progress = progress.skip(existing).skip(beforeSkip);
        assertThat(progress.step()).isEqualTo(Step.BUILD);
        assertThat(progress.observe(beforeSkip, false)).isSameAs(progress);

        Observation built = new Observation(3, 5, 110, 3, 6, 7);
        progress = progress.observe(built, false);
        assertThat(progress.step()).isEqualTo(Step.TRAIN);
        assertThat(progress.observe(built, false)).isSameAs(progress);
    }

    @Test
    void pauseAndResumeDoNotCreditOutcomesDuringThePause() {
        TutorialProgress progress = TutorialProgress.start(EMPTY);
        progress = progress.observe(new Observation(1, 0, 0, 0, 0, 0), true);
        assertThat(progress.step()).isEqualTo(Step.CAMERA);

        Observation atResume = new Observation(2, 0, 0, 0, 0, 0);
        progress = progress.observe(atResume, false);
        assertThat(progress.step()).isEqualTo(Step.CAMERA);
        assertThat(progress.observe(atResume, false)).isSameAs(progress);
        assertThat(progress.observe(new Observation(3, 0, 0, 0, 0, 0), false).step())
                .isEqualTo(Step.SELECT);
    }

    @Test
    void everyTopicMayBeSkippedWhilePaused() {
        TutorialProgress progress = TutorialProgress.start(EMPTY).observe(EMPTY, true);
        Observation duringPause = new Observation(1, 1, 1, 1, 1, 1);

        for (Step step : Step.values()) {
            assertThat(progress.step()).isEqualTo(step);
            assertThat(progress.observe(duringPause, true).step()).isEqualTo(step);
            progress = progress.skip(duringPause);
        }

        assertThat(progress.step()).isEqualTo(Step.COMPLETE);
        assertThat(progress.skip(duringPause)).isSameAs(progress);
    }

    @Test
    void resetsOnlyWhenAControllerIsExplicitlyRestartedForAnotherMatch() {
        Observation oldMatch = new Observation(2, 2, 2, 2, 2, 2);
        TutorialProgress progress = TutorialProgress.start(EMPTY).observe(oldMatch, false);
        assertThat(progress.observe(EMPTY, false)).isSameAs(progress);

        Observation newMatch = new Observation(0, 0, 0, 1, 4, 0);
        TutorialProgress reset = progress.reset(newMatch);
        assertThat(progress.step()).isEqualTo(Step.SELECT);
        assertThat(reset.step()).isEqualTo(Step.CAMERA);
        assertThat(reset.observe(newMatch, false)).isSameAs(reset);
        assertThat(reset.observe(new Observation(1, 0, 0, 1, 4, 0), false).step())
                .isEqualTo(Step.SELECT);
    }

    @Test
    void countersAcceptTheLargestLongAndRejectNegativeValues() {
        Observation nearMaximum = new Observation(Long.MAX_VALUE - 1, 0, 0, 0, 0, 0);
        Observation maximum = new Observation(Long.MAX_VALUE, 0, 0, 0, 0, 0);
        TutorialProgress progress = TutorialProgress.start(nearMaximum);
        assertThat(progress.observe(maximum, false).step()).isEqualTo(Step.SELECT);

        assertThatIllegalArgumentException().isThrownBy(() -> new Observation(-1, 0, 0, 0, 0, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new Observation(0, -1, 0, 0, 0, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new Observation(0, 0, -1, 0, 0, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new Observation(0, 0, 0, -1, 0, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new Observation(0, 0, 0, 0, -1, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new Observation(0, 0, 0, 0, 0, Long.MIN_VALUE));
    }

    @Test
    void exposesDistinctTranslationKeysForHintsAndGoals() {
        assertThat(Step.CAMERA.hintKey()).isEqualTo("strategos.tutorial.camera.hint");
        assertThat(Step.CAMERA.goalKey()).isEqualTo("strategos.tutorial.camera.goal");
        assertThat(Step.values()).extracting(Step::hintKey).doesNotHaveDuplicates();
        assertThat(Step.values()).extracting(Step::goalKey).doesNotHaveDuplicates();
    }

    @Test
    void authoritativeObjectivesSupplementGameplayStepsAndRespectPause() {
        var complete = new ScenarioObjectivesView(
                7, 1, List.of(new ObjectiveView("tutorial.gather", "strategos.tutorial.gather.goal", State.COMPLETED)));
        var zero = new TutorialProgress.Observation(0, 0, 0, 0, 0, 0);
        var selected = new TutorialProgress.Observation(1, 1, 0, 0, 0, 0);
        var camera = TutorialProgress.start(zero);
        assertThat(TutorialObjectiveAdapter.completed(complete, 7, camera.step()))
                .isFalse();
        var gathering = camera.observe(new TutorialProgress.Observation(1, 0, 0, 0, 0, 0), false)
                .observe(selected, false);
        assertThat(gathering.step()).isEqualTo(TutorialProgress.Step.GATHER);
        assertThat(TutorialObjectiveAdapter.completed(complete, 8, gathering.step()))
                .isFalse();
        boolean completed = TutorialObjectiveAdapter.completed(complete, 7, gathering.step());
        assertThat(gathering.observe(selected, true, completed).step()).isEqualTo(TutorialProgress.Step.GATHER);
        assertThat(gathering.observe(selected, false, completed).step()).isEqualTo(TutorialProgress.Step.BUILD);
    }
}
