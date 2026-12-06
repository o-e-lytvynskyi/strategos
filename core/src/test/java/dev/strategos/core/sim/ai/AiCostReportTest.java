package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.diag.AiTimers;
import dev.strategos.core.port.Clock;
import dev.strategos.core.testkit.SimHarness;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** M11 T3: the AI's timers measure and change nothing; the report's runner works end to end. */
final class AiCostReportTest {
    private static final long TICKS = 1_500;

    /** A match's final state hash and its AI timings, on {@code clock}. */
    private static long hash(Clock clock, AiTimers.Stats[] timings) {
        String script = Levels.resolve(HeadlessMatch.read("ai/skirmish.json"), "normal", "");
        SimHarness[] seen = {null};
        HeadlessMatch.Result r = HeadlessMatch.run(
                HeadlessMatch.Ground.firstSkirmish(),
                OpeningBalance.firstSkirmish(),
                3,
                TICKS,
                List.of(script, script),
                (h, out) -> seen[0] = h,
                false,
                HeadlessMatch.FOGGED,
                dev.strategos.core.content.TemplateSet.builtin(),
                List.of(),
                clock);
        timings[0] = seen[0].core().queries().aiTimes();
        return r.summary().journalHash();
    }

    @Tag("slow") // a whole match: verifySlow (core-test-budget, the owner 2026-12-06)
    @Test
    void aTickingClockChangesNoStateHash() {
        long[] now = {0};
        AiTimers.Stats[] quiet = new AiTimers.Stats[1];
        AiTimers.Stats[] timed = new AiTimers.Stats[1];

        long without = hash(() -> 0L, quiet);
        long with = hash(() -> now[0] += 137, timed);

        assertThat(with).isEqualTo(without);
        assertThat(timed[0].thinks()).isPositive().isEqualTo(quiet[0].thinks());
        assertThat(timed[0].nanos().max()).isPositive();
        assertThat(quiet[0].nanos().max()).isZero();
        assertThat(timed[0].units()).isEqualTo(quiet[0].units());
    }

    @Test
    @Tag("slow")
    void theRunnerPlaysAndReports() {
        var ground = HeadlessMatch.Ground.firstSkirmish();
        var scenario = OpeningBalance.firstSkirmish();
        String skirmish = HeadlessMatch.read("ai/skirmish.json");

        String md = AiCostReport.report(
                AiCostReport.play("normal", 1, 4_800, ground, scenario, skirmish),
                AiCostReport.play("hard", 1, 4_800, ground, scenario, skirmish),
                1,
                4);

        assertThat(md).contains("## Normal", "## Hard", "## Both", "ns per unit", "most expensive thinks");
    }

    @Test
    void seedSpecsAreCountsOrRanges() {
        assertThat(AiCostReport.seedRange("10")).containsExactly(1, 10);
        assertThat(AiCostReport.seedRange("1..2")).containsExactly(1, 2);
    }
}
