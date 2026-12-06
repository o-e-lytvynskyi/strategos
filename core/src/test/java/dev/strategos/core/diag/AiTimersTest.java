package dev.strategos.core.diag;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.diag.AiTimers.ModuleRun;
import dev.strategos.core.diag.AiTimers.Think;
import java.util.List;
import org.junit.jupiter.api.Test;

/** M11 T3's AI timers: exact per-module numbers from a clock that advances a fixed step per read. */
final class AiTimersTest {
    private static AiTimers ticking(int window, long step) {
        AiTimers t = new AiTimers(window);
        long[] now = {0};
        t.clock(() -> now[0] += step);
        return t;
    }

    /** One think with modules "A" and "B"; each begin and end reads the clock once, so spans are fixed multiples. */
    private static void think(AiTimers t, long tick, int faction, int unitsA, int unitsB) {
        t.beginThink(tick, faction); // read 1
        t.beginModule("A"); // 2
        t.endModule(unitsA); // 3: A = 1 step
        t.beginModule("B"); // 4
        t.endModule(unitsB); // 5: B = 1 step
        t.endThink(unitsA + unitsB); // 6: think = 5 steps
    }

    @Test
    void eachThinkAndModuleCostsExactlyTheClocksSteps() {
        AiTimers t = ticking(100, 10);
        think(t, 40, 1, 3, 4);

        AiTimers.Stats s = t.stats();

        assertThat(s.thinks()).isEqualTo(1);
        assertThat(s.nanos()).isEqualTo(new AiTimers.Dist(50, 50, 50));
        assertThat(s.units()).isEqualTo(new AiTimers.Dist(7, 7, 7));
        assertThat(s.modules()).extracting(AiTimers.Module::name).containsExactly("A", "B");
        assertThat(s.modules().get(0)).isEqualTo(new AiTimers.Module("A", 1, 10, new AiTimers.Dist(10, 10, 10), 3, 3));
        assertThat(s.modules().get(1)).isEqualTo(new AiTimers.Module("B", 1, 10, new AiTimers.Dist(10, 10, 10), 4, 4));
        assertThat(s.worst())
                .containsExactly(
                        new Think(40, 1, 50, 7, List.of(new ModuleRun("A", 10, 3), new ModuleRun("B", 10, 4))));
    }

    @Test
    void modulesSumAndKeepTheirLargestUnits() {
        AiTimers t = ticking(100, 1);
        think(t, 0, 0, 2, 9);
        think(t, 20, 0, 5, 1);

        AiTimers.Module a = t.stats().modules().get(0);
        AiTimers.Module b = t.stats().modules().get(1);

        assertThat(a.thinks()).isEqualTo(2);
        assertThat(a.sumUnits()).isEqualTo(7);
        assertThat(a.maxUnits()).isEqualTo(5);
        assertThat(b.sumUnits()).isEqualTo(10);
        assertThat(b.maxUnits()).isEqualTo(9);
        assertThat(a.sumNanos()).isEqualTo(2);
    }

    @Test
    void theRingKeepsTheLastThinksOnly() {
        AiTimers t = ticking(3, 1);
        for (int i = 0; i < 5; i++) {
            think(t, i * 20L, 0, i, 0);
        }

        AiTimers.Stats s = t.stats();

        assertThat(s.thinks()).isEqualTo(3);
        assertThat(s.recent()).extracting(Think::tick).containsExactly(40L, 60L, 80L);
        assertThat(s.units().max()).isEqualTo(4);
    }

    @Test
    void theFiveWorstThinksComeLargestFirstEarliestOnATie() {
        AiTimers t = new AiTimers(100);
        long[] now = {0};
        t.clock(() -> now[0]);
        long[] cost = {5, 50, 20, 50, 1, 30, 40}; // by tick 0, 20, ..., 120
        for (int i = 0; i < cost.length; i++) {
            t.beginThink(i * 20L, 0);
            now[0] += cost[i];
            t.endThink(0);
        }

        assertThat(t.stats().worst()).extracting(Think::tick).containsExactly(20L, 60L, 120L, 100L, 40L);
    }

    @Test
    void withoutAClockTheTimesReadZeroAndTheUnitsStillCount() {
        AiTimers t = new AiTimers(10);
        think(t, 0, 0, 3, 4);

        assertThat(t.stats().nanos().max()).isZero();
        assertThat(t.stats().units().max()).isEqualTo(7);
    }

    @Test
    void nothingMeasuredIsAnEmptySummary() {
        assertThat(new AiTimers().stats()).isEqualTo(AiTimers.Stats.EMPTY);
    }
}
