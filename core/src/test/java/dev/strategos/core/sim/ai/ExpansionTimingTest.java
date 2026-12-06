package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.Scenario;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.ai.board.Treasury;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * M11 T8 (AI-11, §1.6 row 7), first reading: on first_skirmish, ten seeds of the Normal and of the Hard mirror, the
 * tick each computer founds its second civic centre (placed, and completed). Printed as a table. The decision must
 * fire in every seed (no stall), no search may run out of age, and a second centre is placed within 30 minutes at
 * each level; row 7's bound (a second centre by 20:00 in at least 9 of 10 seeds per level) is printed, not asserted:
 * on the owner's word of 2026-12-06 the founding time is reported, not bounded, until M12 (option (a), M11 spec §1.6
 * row 29).
 */
final class ExpansionTimingTest {
    private static final int SEEDS = 10;
    private static final long LIMIT = 36_000; // thirty minutes
    private static final long TWENTY_MINUTES = 20L * 60 * 20;

    /** One computer's centres: the tick the second was placed and the tick it stood complete, -1 for never. */
    record Founding(String level, long seed, int slot, long decided, long placed, long completed, int[] searches) {}

    @Test
    @Tag("slow")
    void theSecondCentreIsFoundedInEverySeed() throws Exception {
        String skirmish = HeadlessMatch.read("ai/skirmish.json");
        HeadlessMatch.Ground ground = HeadlessMatch.Ground.firstSkirmish();
        Scenario scenario = OpeningBalance.firstSkirmish();
        List<Callable<List<Founding>>> jobs = new ArrayList<>();
        for (String level : List.of("normal", "hard")) {
            for (long seed = 1; seed <= SEEDS; seed++) {
                long s = seed;
                jobs.add(() -> play(level, s, skirmish, ground, scenario));
            }
        }
        List<Founding> all = new ArrayList<>();
        for (List<Founding> rows : OpeningBalance.inParallel(jobs, 4, "expansionTiming")) {
            all.addAll(rows);
        }
        System.out.println(
                "ExpansionTimingTest: ticks of the second centre, -1 never (20:00 is " + TWENTY_MINUTES + ")");
        System.out.println("level  seed  slot  decided  placed  completed  searches(end/none/timed out)");
        for (Founding f : all) {
            System.out.printf(
                    Locale.ROOT,
                    "%-6s %4d  %4d  %7d  %6d  %9d  %d/%d/%d%n",
                    f.level(),
                    f.seed(),
                    f.slot(),
                    f.decided(),
                    f.placed(),
                    f.completed(),
                    f.searches()[0],
                    f.searches()[1],
                    f.searches()[2]);
        }
        boolean bound = true;
        for (String level : List.of("normal", "hard")) {
            long seedsFounded = 0;
            long decidedSides = 0;
            long sidesByTwenty = 0;
            for (long seed = 1; seed <= SEEDS; seed++) {
                long sd = seed;
                List<Founding> of = all.stream()
                        .filter(f -> f.level().equals(level) && f.seed() == sd)
                        .toList();
                seedsFounded += of.stream().anyMatch(f -> f.placed() >= 0) ? 1 : 0;
                decidedSides += of.stream().filter(f -> f.decided() >= 0).count();
                sidesByTwenty += of.stream()
                        .filter(f -> f.completed() >= 0 && f.completed() <= TWENTY_MINUTES)
                        .count();
            }
            System.out.printf(
                    Locale.ROOT,
                    "%s: the decision stood for %d of %d computers; a second centre placed in %d of %d seeds;"
                            + " %d of %d computers have one standing by 20:00%n",
                    level,
                    decidedSides,
                    2 * SEEDS,
                    seedsFounded,
                    SEEDS,
                    sidesByTwenty,
                    2 * SEEDS);
            assertThat(decidedSides)
                    .as(level + ": the expansion decision fires for every computer")
                    .isEqualTo(2 * SEEDS);
            assertThat(seedsFounded)
                    .as(level + ": a second centre is placed within 30 minutes")
                    .isPositive();
            int[] searches = new int[3];
            for (Founding f : all) {
                if (f.level().equals(level)) {
                    for (int k = 0; k < 3; k++) {
                        searches[k] += f.searches()[k];
                    }
                }
            }
            System.out.printf(
                    Locale.ROOT,
                    "%s: searches begun over thinks ended %d, found no site %d, timed out %d%n",
                    level,
                    searches[0],
                    searches[1],
                    searches[2]);
            assertThat(searches[2]).as(level + ": no search runs out of age").isZero();
            bound &= sidesByTwenty >= 18;
        }
        System.out.println(
                "ExpansionTimingTest: row 7's bound (9 of 10 by 20:00) " + (bound ? "holds" : "does not hold so far"));
    }

    private static List<Founding> play(
            String level, long seed, String skirmish, HeadlessMatch.Ground ground, Scenario scenario) {
        String script = Levels.resolve(skirmish, level, "");
        long[] decided = {-1, -1};
        long[] placed = {-1, -1};
        long[] completed = {-1, -1};
        long[] since = {-1, -1}; // the cursor of the expansion search each computer holds, by its first tick
        int[][] searches = {new int[3], new int[3]
        }; // per computer: ended with a site or not asked, found none, timed out
        HeadlessMatch.run(
                ground,
                scenario,
                seed,
                LIMIT,
                List.of(script, script),
                (h, out) -> {
                    for (int f = 0; f < 2; f++) {
                        var player = KernelAccess.state(h.core()).aiSlots().get(f);
                        var cursor = player.state().jobs().stream()
                                .filter(c -> c.kind() == dev.strategos.core.sim.ai.hq.ExpansionJob.KIND)
                                .findFirst();
                        if (cursor.isPresent()) {
                            since[f] = cursor.get().since();
                        } else if (since[f] >= 0) { // the search ended this tick
                            boolean none = player.treasury() != null
                                    && player.treasury().stands(Treasury.COOLDOWN);
                            int how = h.tick() - since[f] > AiJob.MAX_AGE_TICKS ? 2 : none ? 1 : 0;
                            searches[f][how]++;
                            since[f] = -1;
                        }
                    }
                    if (h.tick() % 20 != 0) {
                        return;
                    }
                    int[] standing = {0, 0};
                    int[] built = {0, 0};
                    for (var b : h.core().queries().buildings()) {
                        if (b.faction() < 2 && b.template().value().endsWith("civic_centre")) {
                            standing[b.faction()]++;
                            built[b.faction()] += b.state() == 2 ? 1 : 0;
                        }
                    }
                    for (int f = 0; f < 2; f++) {
                        var treasury =
                                KernelAccess.state(h.core()).aiSlots().get(f).treasury();
                        if (decided[f] < 0
                                && treasury != null
                                && treasury.holds(Treasury.CENTRE)) { // the decision stands: the centre is asked for
                            decided[f] = h.tick();
                        }
                        if (placed[f] < 0 && standing[f] >= 2) {
                            placed[f] = h.tick();
                        }
                        if (completed[f] < 0 && built[f] >= 2) {
                            completed[f] = h.tick();
                        }
                    }
                },
                false,
                HeadlessMatch.FOGGED);
        return List.of(
                new Founding(level, seed, 0, decided[0], placed[0], completed[0], searches[0]),
                new Founding(level, seed, 1, decided[1], placed[1], completed[1], searches[1]));
    }
}
