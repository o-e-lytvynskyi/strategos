package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.ai.board.JobCursor;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * M11 T7 (AI-10, PERF-11): the work cap holds over whole matches. In 20 seeded 20-minute mirrors each of Normal and
 * Hard on the first skirmish map (fog, conquest) no think needs more than {@link AiBudget#CAP} units (none has a spend refused: {@link AiBudget#refused}), and no job holds
 * its cursor longer than {@link #MAX_THINKS} thinks (its {@link AiJob#MAX_AGE_TICKS}, over the level's think period).
 */
@Tag("slow") // twenty-odd game minutes a match, forty matches: verifySlow, not verify (core-test-budget)
final class AiWorkCapTest {
    static final int SEEDS = 20;
    static final long TICKS = 20 * 1_200;

    /** N: the thinks a cursor may be held: the age limit over the shortest think period (20 ticks), and one for the think that notices it. */
    static final int MAX_THINKS = (int) (AiJob.MAX_AGE_TICKS / 20) + 1;

    @Test
    void noThinkSpendsPastTheCapAndNoJobHoldsItsCursorPastTheLimit() {
        List<String> problems = new ArrayList<>();
        int[] most = {0};
        long[] held = {0};
        for (String level : List.of("normal", "hard")) {
            String script = Levels.resolve(HeadlessMatch.read("ai/skirmish.json"), level);
            for (long seed = 1; seed <= SEEDS; seed++) {
                long s = seed;
                HeadlessMatch.Result r = HeadlessMatch.run(
                        HeadlessMatch.Ground.firstSkirmish(),
                        DifficultyTest.firstSkirmish(),
                        seed,
                        TICKS,
                        List.of(script, script),
                        (h, out) -> {
                            for (int f = 0; f < 2; f++) {
                                ComputerPlayer p =
                                        KernelAccess.state(h.core()).aiSlots().get(f);
                                if (p == null) {
                                    continue;
                                }
                                most[0] = Math.max(most[0], p.lastSpent());
                                if (p.lastRefused() > 0) { // a spend that did not fit: the think needed more than CAP
                                    problems.add(level + " seed " + s + " tick " + out.tick() + ": " + p.lastRefused()
                                            + " spends refused at " + p.lastSpent() + " units");
                                }
                                for (JobCursor c : p.state().jobs()) {
                                    long age = out.tick() - c.since();
                                    held[0] = Math.max(held[0], age);
                                    if (age > MAX_THINKS * (long) p.period()) {
                                        problems.add(level + " seed " + s + " tick " + out.tick() + ": job " + c.kind()
                                                + " held " + age + " ticks");
                                    }
                                }
                            }
                        },
                        false,
                        HeadlessMatch.FOGGED);
                assertThat(r.summary().failure()).as(level + " seed " + seed).isEmpty();
            }
        }
        System.out.println("AiWorkCapTest: most a think spent " + most[0] + " units, longest a job was held " + held[0]
                + " ticks");
        assertThat(problems).isEmpty();
    }
}
