package dev.strategos.core.sim.ai;

import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.JobCursor;
import java.util.List;

/**
 * A heavy search the planner runs in steps (M11 AI-10, ADR-0033): a pure function of the view and a saved cursor. Each
 * think it advances at most {@link #STEP_ALLOWANCE} work units, saves its cursor in {@link AiState} when it did not
 * finish, and delivers its result on the think it does, so its timing is a count of thinks, never of time. A search
 * that fits the allowance finishes in the think that asks and leaves nothing saved.
 */
public interface AiJob {
    /** The most work units a job spends in one think (about 0.5 ms at list-read prices, {@link AiBudget}: the listing of a search's candidates and two walks fit). The first look of a step may overrun it by the walks of that look, two of {@link AiBudget#WALK} at most, so a step spends at most 7,800 units, under half of the cap. */
    int STEP_ALLOWANCE = 5_000;

    /** The longest a job may hold its cursor, in ticks: past it the search gives up and delivers no result. */
    long MAX_AGE_TICKS = 600;

    /** The job's slot in {@link AiState#jobs()}: one cursor per kind, kinds ascending. */
    int kind();

    /**
     * A digest of what the search was asked for. A saved cursor of another key is another search's: it is dropped and
     * the search starts again.
     */
    long key();

    /** Advances from {@code cursor}, spending at most {@code allowance} units of {@code budget}. */
    Step advance(AiView view, AiBudget budget, long cursor, int allowance);

    /** Where an advance stopped: {@code done}, with the corner ({@code x}, {@code z}) it found or none; else the cursor. */
    record Step(boolean done, long cursor, boolean found, int x, int z) {
        public static Step pending(long cursor) {
            return new Step(false, cursor, false, 0, 0);
        }

        public static Step found(int x, int z) {
            return new Step(true, 0, true, x, z);
        }

        public static Step none() {
            return new Step(true, 0, false, 0, 0);
        }
    }

    /**
     * Drops the cursors held past {@link #MAX_AGE_TICKS} at {@code tick}: a search nobody asks for any more (its need
     * is gone) leaves no cursor behind, saved and hashed for ever.
     */
    static void expire(AiState state, long tick) {
        for (JobCursor c : List.copyOf(state.jobs())) {
            if (tick - c.since() > MAX_AGE_TICKS) {
                state.removeJob(c.kind());
            }
        }
    }

    /**
     * Resumes {@code job} from the cursor {@code state} holds for its kind (a cursor of another search or older than
     * {@link #MAX_AGE_TICKS} is dropped), advances it by the allowance, and saves or clears the cursor.
     */
    static Step drive(AiState state, AiJob job, AiView view, AiBudget budget) {
        long tick = view.tick();
        long cursor = 0;
        long since = tick;
        for (JobCursor c : state.jobs()) {
            if (c.kind() == job.kind() && c.result() == job.key()) {
                cursor = c.cursor();
                since = c.since();
            }
        }
        if (tick - since > MAX_AGE_TICKS) {
            state.removeJob(job.kind());
            return Step.none();
        }
        Step step = job.advance(view, budget, cursor, STEP_ALLOWANCE);
        if (step.done()) {
            state.removeJob(job.kind());
        } else {
            state.putJob(new JobCursor(job.kind(), step.cursor(), since, job.key()));
        }
        return step;
    }
}
