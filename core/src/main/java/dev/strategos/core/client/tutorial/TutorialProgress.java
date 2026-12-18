package dev.strategos.core.client.tutorial;

import dev.strategos.core.shared.CoreApi;

/** Match-scoped progress through the six tutorial objectives (UI-18). */
@CoreApi
public final class TutorialProgress {
    /** The objectives in display order, with independent tutorial hint and goal text. */
    @CoreApi
    public enum Step {
        CAMERA(1, "camera"),
        SELECT(2, "select"),
        GATHER(3, "gather"),
        BUILD(4, "build"),
        TRAIN(5, "train"),
        FIGHT(6, "fight"),
        COMPLETE(0, "complete");

        public static final int OBJECTIVE_COUNT = 6;

        private final int objectiveNumber;
        private final String keyPrefix;

        Step(int objectiveNumber, String id) {
            this.objectiveNumber = objectiveNumber;
            keyPrefix = "strategos.tutorial." + id;
        }

        /** One-based display number, or zero after completing the tutorial. */
        public int objectiveNumber() {
            return objectiveNumber;
        }

        public String hintKey() {
            return keyPrefix + ".hint";
        }

        public String goalKey() {
            return keyPrefix + ".goal";
        }

        private Step next() {
            return switch (this) {
                case CAMERA -> SELECT;
                case SELECT -> GATHER;
                case GATHER -> BUILD;
                case BUILD -> TRAIN;
                case TRAIN -> FIGHT;
                case FIGHT, COMPLETE -> COMPLETE;
            };
        }
    }

    /**
     * Cumulative, nonnegative counters for a single match and player. The adapter samples effective camera
     * actions, own-unit selections, amounts actually gathered, completed buildings and trainees, and won combat.
     * Match setup may seed counters when the initial sample is taken. Counts must never decrease within a match.
     */
    @CoreApi
    public record Observation(
            long cameraActions,
            long ownSelections,
            long gatheredResourceAmount,
            long completedBuildings,
            long trainedUnits,
            long combatVictories) {
        public Observation {
            if (cameraActions < 0
                    || ownSelections < 0
                    || gatheredResourceAmount < 0
                    || completedBuildings < 0
                    || trainedUnits < 0
                    || combatVictories < 0) {
                throw new IllegalArgumentException("Tutorial observation counters must be nonnegative");
            }
        }

        private boolean follows(Observation older) {
            return cameraActions >= older.cameraActions
                    && ownSelections >= older.ownSelections
                    && gatheredResourceAmount >= older.gatheredResourceAmount
                    && completedBuildings >= older.completedBuildings
                    && trainedUnits >= older.trainedUnits
                    && combatVictories >= older.combatVictories;
        }

        private long count(Step step) {
            return switch (step) {
                case CAMERA -> cameraActions;
                case SELECT -> ownSelections;
                case GATHER -> gatheredResourceAmount;
                case BUILD -> completedBuildings;
                case TRAIN -> trainedUnits;
                case FIGHT -> combatVictories;
                case COMPLETE -> throw new IllegalArgumentException("The tutorial is already complete");
            };
        }
    }

    private final Step step;
    private final Observation last;
    private final boolean paused;

    private TutorialProgress(Step step, Observation last, boolean paused) {
        this.step = step;
        this.last = last;
        this.paused = paused;
    }

    /** Starts a match with a baseline that includes counters for any pre-existing progress. */
    public static TutorialProgress start(Observation initial) {
        return new TutorialProgress(Step.CAMERA, initial, false);
    }

    public Step step() {
        return step;
    }

    /**
     * Advances at most one step when its counter grows. The transition sample is the next step's baseline.
     * Sample on pause and resume boundaries. Paused samples and the first valid resume sample only update
     * the baseline, so actions during the pause cannot complete an objective.
     * A sample with any counter regression is ignored. A pause still takes effect with a stale sample.
     */
    public TutorialProgress observe(Observation current, boolean paused) {
        return observe(current, paused, false);
    }

    public TutorialProgress observe(Observation current, boolean paused, boolean authoritativeCompletion) {
        if (step == Step.COMPLETE) {
            return this;
        }
        if (!current.follows(last)) {
            return paused && !this.paused ? new TutorialProgress(step, last, true) : this;
        }
        Step next = !paused && !this.paused && (authoritativeCompletion || current.count(step) > last.count(step))
                ? step.next()
                : step;
        if (next == step && paused == this.paused && current.equals(last)) {
            return this;
        }
        return new TutorialProgress(next, current, paused);
    }

    /** Skips one objective, even when paused, using the latest valid sample as the next step's baseline. */
    public TutorialProgress skip(Observation current) {
        if (step == Step.COMPLETE) {
            return this;
        }
        return new TutorialProgress(step.next(), current.follows(last) ? current : last, paused);
    }

    /** Resets the tutorial and baselines to those of a new match. */
    public TutorialProgress reset(Observation initial) {
        return start(initial);
    }
}
