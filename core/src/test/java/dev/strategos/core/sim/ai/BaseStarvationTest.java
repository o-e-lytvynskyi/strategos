package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.Scenario;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.ai.base.BaseRoster;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.WorkerRecord;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * M11 T9 (AI-11.2): no finished base that has explored nodes in reach stays below its worker floor for more than 60
 * seconds. Seeded Normal and Hard mirrors on first_skirmish, fogged, 40 minutes; each second of the match every
 * computer with two or more finished bases is read through its own view, and the time each base spends starving
 * ({@link BaseRoster#starving}: below its floor with a free slot in reach) is kept. The longest run per base must be
 * 60 s or less, and the matches must have bases to read.
 */
final class BaseStarvationTest {
    private static final int SEEDS = 16;
    private static final long LIMIT = 48_000; // forty minutes
    private static final long SIXTY_SECONDS = 1_200;

    /** What one computer's bases did: the seconds read with two or more finished bases, the longest starving run. */
    record Reading(String level, long seed, int slot, long seconds, long longest, long starvingSeconds) {}

    @Test
    @Tag("slow")
    void noFinishedBaseStarvesForMoreThanSixtySeconds() throws Exception {
        String skirmish = HeadlessMatch.read("ai/skirmish.json");
        HeadlessMatch.Ground ground = HeadlessMatch.Ground.firstSkirmish();
        Scenario scenario = OpeningBalance.firstSkirmish();
        List<Callable<List<Reading>>> jobs = new ArrayList<>();
        for (String level : List.of("normal", "hard")) {
            for (long seed = 1; seed <= SEEDS; seed++) {
                long s = seed;
                jobs.add(() -> play(level, s, skirmish, ground, scenario));
            }
        }
        List<Reading> all = new ArrayList<>();
        for (List<Reading> rows : OpeningBalance.inParallel(jobs, 4, "baseStarvation")) {
            all.addAll(rows);
        }
        System.out.println("BaseStarvationTest: level seed slot  seconds-with-2+-bases  longest-starving-run(ticks)"
                + "  starving-seconds");
        long worst = 0;
        long read = 0;
        for (Reading r : all) {
            System.out.printf(
                    Locale.ROOT,
                    "%-6s %4d %4d  %8d  %6d  %6d%n",
                    r.level(),
                    r.seed(),
                    r.slot(),
                    r.seconds(),
                    r.longest(),
                    r.starvingSeconds());
            worst = Math.max(worst, r.longest());
            read += r.seconds();
        }
        System.out.println("BaseStarvationTest: " + read + " computer-seconds read with two or more finished bases;"
                + " the longest starving run is " + worst + " ticks (the bound is " + SIXTY_SECONDS + ")");
        assertThat(read).as("the matches have multi-base play to read").isPositive();
        assertThat(worst).as("no base starves for over 60 s").isLessThanOrEqualTo(SIXTY_SECONDS);
    }

    private static List<Reading> play(
            String level, long seed, String skirmish, HeadlessMatch.Ground ground, Scenario scenario) {
        String script = Levels.resolve(skirmish, level, "");
        long[] seconds = {0, 0};
        long[] starvingSeconds = {0, 0};
        long[] longest = {0, 0};
        Map<String, Integer> ratio = StrategyScript.parse(script).ratio();
        List<Map<Integer, Long>> since = List.of(new TreeMap<>(), new TreeMap<>());
        HeadlessMatch.run(
                ground,
                scenario,
                seed,
                LIMIT,
                List.of(script, script),
                (h, out) -> {
                    if (h.tick() % 20 != 0) {
                        return;
                    }
                    for (int f = 0; f < 2; f++) {
                        AiState state =
                                KernelAccess.state(h.core()).aiSlots().get(f).state();
                        AiBudget budget = new AiBudget(Integer.MAX_VALUE / 2);
                        AiView view = new AiView(h.core().queries(), f, budget);
                        List<BaseRoster.Active> bases = BaseRoster.finished(view, state);
                        if (bases.isEmpty()) {
                            since.get(f).clear();
                            continue;
                        }
                        seconds[f]++;
                        Map<Integer, Integer> owned = new TreeMap<>();
                        for (WorkerRecord w : state.workers()) {
                            owned.merge(w.base(), 1, Integer::sum);
                        }
                        boolean any = false;
                        for (BaseRoster.Active a : bases) {
                            var reach = BaseRoster.reach(view, ratio, a);
                            int floor = BaseRoster.floor(reach, state.workers().size(), bases.size());
                            if (BaseRoster.starving(reach, owned.getOrDefault(a.id(), 0), floor)) {
                                any = true;
                                long begun = since.get(f).computeIfAbsent(a.id(), k -> h.tick());
                                longest[f] = Math.max(longest[f], h.tick() - begun);
                            } else {
                                since.get(f).remove(a.id());
                            }
                        }
                        starvingSeconds[f] += any ? 1 : 0;
                    }
                },
                false,
                HeadlessMatch.FOGGED);
        return List.of(
                new Reading(level, seed, 0, seconds[0], longest[0], starvingSeconds[0]),
                new Reading(level, seed, 1, seconds[1], longest[1], starvingSeconds[1]));
    }
}
