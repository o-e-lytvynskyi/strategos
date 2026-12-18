package dev.strategos.core.client.tutorial;

import dev.strategos.core.client.tutorial.TutorialProgress.Step;
import dev.strategos.core.content.ScenarioScript.State;
import dev.strategos.core.protocol.ScenarioObjectivesView;
import org.jspecify.annotations.Nullable;

/** The server may supplement gameplay objectives. Camera and selection remain local observations. */
public final class TutorialObjectiveAdapter {
    private TutorialObjectiveAdapter() {}

    public static boolean completed(@Nullable ScenarioObjectivesView view, int matchId, Step step) {
        if (view == null || view.matchId() != matchId) return false;
        String id = switch (step) {
            case GATHER -> "tutorial.gather";
            case BUILD -> "tutorial.build";
            case TRAIN -> "tutorial.train";
            case FIGHT -> "tutorial.fight";
            case CAMERA, SELECT, COMPLETE -> "";
        };
        return !id.isEmpty()
                && view.objectives().stream()
                        .anyMatch(objective -> objective.id().equals(id) && objective.state() == State.COMPLETED);
    }
}
