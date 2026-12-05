package dev.strategos.core.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.diag.AiTimers;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

/** PERF-11's logic: the AI phase's spread, the slice maximum and the work per think, and the two bounds. */
class AiGateTest {
    private static final long MS = 1_000_000;
    /** 1..100 microseconds: p50 50, p95 95, p99 99, max 100. */
    private static final long[] PHASE =
            LongStream.rangeClosed(1, 100).map(i -> i * 1_000).toArray();

    private static AiTimers.Think think(long tick, long nanos, int units) {
        return new AiTimers.Think(tick, 1, nanos, units, List.of());
    }

    @Test
    void theReportHoldsThePhaseSpreadTheSliceMaximumAndTheUnitsPerThink() {
        var thinks = List.of(think(100, 2 * MS, 40), think(110, 3 * MS, 60), think(120, MS, 20));
        var r = AiGate.measure(PHASE, thinks);
        assertThat(r.phaseP50()).isEqualTo(50_000);
        assertThat(r.phaseP95()).isEqualTo(95_000);
        assertThat(r.phaseP99()).isEqualTo(99_000);
        assertThat(r.phaseMax()).isEqualTo(100_000);
        assertThat(r.thinks()).isEqualTo(3);
        assertThat(r.sliceMax()).isEqualTo(3 * MS);
        assertThat(r.unitsP50()).isEqualTo(40);
        assertThat(r.unitsMax()).isEqualTo(60);
    }

    @Test
    void anAiPhaseWithinOneMillisecondAndASliceWithinFiveMillisecondsPass() {
        var r = AiGate.measure(new long[] {MS, MS, MS}, List.of(think(1, 5 * MS, 10)));
        assertThat(AiGate.violations(r, 1)).isEmpty();
    }

    @Test
    void theP95OverOneMillisecondFailsNamingBothNumbers() {
        var r = AiGate.measure(new long[] {MS + 1, MS + 1, MS + 1}, List.of(think(1, MS, 10)));
        assertThat(AiGate.violations(r, 1)).containsExactly("AI phase: p95 1000001 ns above the limit 1000000");
    }

    @Test
    void aSliceOverFiveMillisecondsFails() {
        var r = AiGate.measure(new long[] {1}, List.of(think(1, 5 * MS + 1, 10)));
        assertThat(AiGate.violations(r, 1)).containsExactly("AI slice: max 5000001 ns above the limit 5000000");
    }

    @Test
    void theCiFactorScalesBothLimits() {
        var r = AiGate.measure(new long[] {2 * MS}, List.of(think(1, 9 * MS, 10)));
        assertThat(AiGate.violations(r, 1)).hasSize(2);
        assertThat(AiGate.violations(r, 3)).isEmpty();
    }

    @Test
    void noThinksIsAViolationBecauseTheComputersDidNotPlay() {
        var r = AiGate.measure(PHASE, List.of());
        assertThat(AiGate.violations(r, 1)).containsExactly("AI slice: no think was measured in the window");
    }

    @Test
    void onlyThinksFromTheWindowCount() {
        var thinks = List.of(think(10, 9 * MS, 90), think(500, MS, 10));
        assertThat(AiGate.window(thinks, 100)).extracting(AiTimers.Think::tick).containsExactly(500L);
    }
}
