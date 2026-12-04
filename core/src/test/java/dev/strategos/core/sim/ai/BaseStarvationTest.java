package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.Scenario;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.ai.base.BaseRoster;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.Alerts;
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
 *
 * <p>Starved by allocation, not by an army: a base's clock pauses (neither counted nor reset) while it is under attack
 * by the defence's own test ({@link Alerts#NEAR}: an enemy unit this computer sees within that many blocks of its
 * centre), and while every worker of the other bases is garrisoned, sheltering in an alarm so none could be moved. The
 * paused base-seconds are printed.
 */
final class BaseStarvationTest {
    private static final int SEEDS = 16;
    private static final long LIMIT = 48_000; // forty minutes
    private static final long SIXTY_SECONDS = 1_200;
    private static final long MIN_FLOORED = 300;
    private static final long IDLE_BOUND =
            1_200; // a minute of an idle worker while a slot is free in some base's reach

    /** What one computer's bases did: the seconds read with two or more finished bases, the longest starving run. */
    record Reading(
            String level,
            long seed,
            int slot,
            long seconds,
            long longest,
            long starvingSeconds,
            long episodes,
            long flooredBaseSeconds,
            long idleWorkerSeconds,
            long longestIdle,
            long pausedSeconds) {}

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
                + "  starving-seconds"
                + "  episodes  floored-base-seconds  idle-worker-seconds  longest-idle-run  paused-under-attack");
        long worst = 0;
        long read = 0;
        long episodes = 0;
        long floored = 0;
        long worstIdle = 0;
        long pausedTotal = 0;
        for (Reading r : all) {
            System.out.printf(
                    Locale.ROOT,
                    "%-6s %4d %4d  %8d  %6d  %6d  %4d  %6d  %6d  %6d  %6d%n",
                    r.level(),
                    r.seed(),
                    r.slot(),
                    r.seconds(),
                    r.longest(),
                    r.starvingSeconds(),
                    r.episodes(),
                    r.flooredBaseSeconds(),
                    r.idleWorkerSeconds(),
                    r.longestIdle(),
                    r.pausedSeconds());
            worst = Math.max(worst, r.longest());
            read += r.seconds();
            episodes += r.episodes();
            floored += r.flooredBaseSeconds();
            worstIdle = Math.max(worstIdle, r.longestIdle());
            pausedTotal += r.pausedSeconds();
        }
        System.out.println("BaseStarvationTest: " + read + " computer-seconds read with two or more finished bases;"
                + " the longest starving run is " + worst + " ticks (the bound is " + SIXTY_SECONDS + ")");
        System.out.println("BaseStarvationTest: " + floored
                + " base-seconds with a floor of at least 1 and a free slot; "
                + episodes + " starving episodes closed; the longest run with an idle worker while a slot was free"
                + " anywhere is " + worstIdle + " ticks (the bound is " + IDLE_BOUND + ")");
        System.out.println(
                "BaseStarvationTest: " + pausedTotal + " base-seconds paused as under attack (an enemy within "
                        + Alerts.NEAR + " blocks, or the donor sheltering)");
        assertThat(read).as("the matches have multi-base play to read").isPositive();
        assertThat(floored)
                .as("the floor was in play: bases with a floor and a free slot")
                .isGreaterThanOrEqualTo(MIN_FLOORED);
        assertThat(episodes)
                .as("the test can see starvation: an episode began and was closed")
                .isPositive();
        assertThat(worstIdle)
                .as("no idle worker waits long with a slot free anywhere")
                .isLessThanOrEqualTo(IDLE_BOUND);
        assertThat(worst).as("no base starves for over 60 s").isLessThanOrEqualTo(SIXTY_SECONDS);
    }

    /** The defence's own test of a base under attack: an enemy unit this computer sees within {@link Alerts#NEAR} of its centre. */
    private static boolean underAttack(AiView view, BaseRoster.Active base) {
        for (var e : view.enemyUnits()) {
            if (DetMath.length(e.x() - base.x(), e.z() - base.z()) <= Alerts.NEAR) {
                return true;
            }
        }
        return false;
    }

    /** Every worker of the other bases is garrisoned: the donor shelters in an alarm, so nothing could be moved. */
    private static boolean sheltering(AiView view, AiState state, BaseRoster.Active base) {
        Map<Integer, Integer> of = new TreeMap<>();
        for (WorkerRecord w : state.workers()) {
            of.put(w.unit(), w.base());
        }
        int garrisoned = 0;
        int movable = 0;
        for (var u : view.units()) {
            int b = of.getOrDefault(u.handle(), base.id());
            if (b == base.id()) {
                continue;
            }
            if (u.state() == dev.strategos.core.sim.UnitState.GARRISONED) {
                garrisoned++;
            } else {
                movable++;
            }
        }
        return garrisoned > 0 && movable == 0;
    }

    private static List<Reading> play(
            String level, long seed, String skirmish, HeadlessMatch.Ground ground, Scenario scenario) {
        String script = Levels.resolve(skirmish, level, "");
        long[] seconds = {0, 0};
        long[] starvingSeconds = {0, 0};
        long[] longest = {0, 0};
        long[] episodes = {0, 0};
        long[] floored = {0, 0};
        long[] idleSeconds = {0, 0};
        long[] idleSince = {-1, -1};
        long[] longestIdle = {0, 0};
        long[] paused = {0, 0};
        BaseRoster.Rules rules = BaseRoster.Rules.of(StrategyScript.parse(script));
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
                        boolean anyFree = false;
                        Base home = Base.of(view);
                        for (BaseRoster.Active a : bases) {
                            var reach = BaseRoster.reach(view, rules, home, a);
                            int floor = BaseRoster.floor(reach, state.workers().size(), bases.size());
                            anyFree |= reach.free() > 0;
                            floored[f] += floor >= 1 && reach.free() > 0 ? 1 : 0;
                            boolean starving = BaseRoster.starving(reach, owned.getOrDefault(a.id(), 0), floor);
                            if (starving && (underAttack(view, a) || sheltering(view, state, a))) {
                                paused[f]++; // neither counted nor reset: starved by an army, not by allocation
                                continue;
                            }
                            if (starving) {
                                any = true;
                                long begun = since.get(f).computeIfAbsent(a.id(), k -> h.tick());
                                longest[f] = Math.max(longest[f], h.tick() - begun);
                            } else if (since.get(f).remove(a.id()) != null) {
                                episodes[f]++;
                            }
                        }
                        int idle = 0;
                        for (var u : view.units()) {
                            idle += u.state() == dev.strategos.core.sim.UnitState.IDLE
                                            && BaseRoster.worker(view, u)
                                            && owned.size() > 0
                                            && state.workers().stream().anyMatch(w -> w.unit() == u.handle())
                                    ? 1
                                    : 0;
                        }
                        idleSeconds[f] += anyFree ? idle : 0;
                        if (idle > 0 && anyFree) {
                            if (idleSince[f] < 0) {
                                idleSince[f] = h.tick();
                            }
                            longestIdle[f] = Math.max(longestIdle[f], h.tick() - idleSince[f]);
                        } else {
                            idleSince[f] = -1;
                        }
                        starvingSeconds[f] += any ? 1 : 0;
                    }
                },
                false,
                HeadlessMatch.FOGGED);
        return List.of(
                new Reading(
                        level,
                        seed,
                        0,
                        seconds[0],
                        longest[0],
                        starvingSeconds[0],
                        episodes[0],
                        floored[0],
                        idleSeconds[0],
                        longestIdle[0],
                        paused[0]),
                new Reading(
                        level,
                        seed,
                        1,
                        seconds[1],
                        longest[1],
                        starvingSeconds[1],
                        episodes[1],
                        floored[1],
                        idleSeconds[1],
                        longestIdle[1],
                        paused[1]));
    }
}
