package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.ai.board.PlanRecord;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * AI-14.1 (M11 §2.7): the personalities play measurably differently. Over {@value #SEEDS} seeds per personality, in
 * mirror matches at Normal (both seats the same personality, pinned), the median first-attack launch time (the first rush, wave or all-in to leave home; a raid is no attack) or the
 * median second-centre time differs by at least two minutes between every pair of personalities. The test prints the
 * medians and the plan mix (how many of each plan type left home, per personality, over the seeds).
 *
 * <p>A match runs {@value #MINUTES} game minutes: past the first attacks of every personality, short of the 30 where
 * second centres come in about three matches of ten (spec row 15), so a pair that only a second-centre median would
 * tell apart is not asked of this test (a seed with no launch or no second centre counts as the limit).
 */
@Tag("slow") // 160 matches: verifySlow, not verify (core-test-budget)
class PersonalityTimingTest {
    static final int SEEDS = 40;
    /** A raid is a skirmish at a dropsite, not the first attack. */
    static final int RAID = 1;

    static final int MINUTES = 24;
    static final long LIMIT = 1_200L * MINUTES;
    static final long TWO_MINUTES = 2 * 1_200L;
    static final List<String> PERSONALITIES = List.of("balanced", "aggressive", "defensive", "economic");

    /** One match: the tick of the first plan to leave home on either side, of the second centre, and the plans left. */
    @SuppressWarnings("ArrayRecordComponent")
    record Seed(long firstAttack, long secondCentre, int[] launched) {}

    /** One personality over the seeds. */
    @SuppressWarnings("ArrayRecordComponent")
    record Row(String name, long firstAttack, long secondCentre, int[] mix, List<String> openings) {}

    @Test
    void everyPairOfPersonalitiesIsTwoMinutesApartInItsFirstAttackOrItsSecondCentre() throws Exception {
        String skirmish = HeadlessMatch.read("ai/skirmish.json");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Row> rows = new ArrayList<>();
        try {
            for (String personality : PERSONALITIES) {
                String script = Levels.resolve(skirmish, "normal", "", personality);
                List<Future<Seed>> futures = new ArrayList<>();
                List<String> openings = java.util.Collections.synchronizedList(new ArrayList<>());
                for (long seed = 1; seed <= SEEDS; seed++) {
                    long s = seed;
                    futures.add(pool.submit(() -> play(s, script, openings)));
                }
                long[] attacks = new long[SEEDS];
                long[] centres = new long[SEEDS];
                int[] mix = new int[4];
                for (int k = 0; k < SEEDS; k++) {
                    Seed seed = futures.get(k).get();
                    attacks[k] = seed.firstAttack();
                    centres[k] = seed.secondCentre();
                    for (int t = 0; t < 4; t++) {
                        mix[t] += seed.launched()[t];
                    }
                }
                rows.add(new Row(personality, median(attacks), median(centres), mix, openings));
            }
        } finally {
            pool.shutdownNow();
        }
        System.out.println(
                "PersonalityTimingTest: " + SEEDS + " seeds per personality, Normal mirror, " + MINUTES + " minutes");
        for (Row r : rows) {
            long drawn = r.openings().stream().filter("rush"::equals).count();
            System.out.printf(
                    "  %-10s first attack %s, second centre %s, plans left home rush/raid/attack/allIn %s, rush openings"
                            + " %d of %d seats%n",
                    r.name(),
                    clock(r.firstAttack()),
                    clock(r.secondCentre()),
                    Arrays.toString(r.mix()),
                    drawn,
                    r.openings().size());
        }
        for (int a = 0; a < rows.size(); a++) {
            for (int b = a + 1; b < rows.size(); b++) {
                Row x = rows.get(a);
                Row y = rows.get(b);
                boolean apart = Math.abs(x.firstAttack() - y.firstAttack()) >= TWO_MINUTES
                        || Math.abs(x.secondCentre() - y.secondCentre()) >= TWO_MINUTES;
                assertThat(apart)
                        .as(x.name() + " and " + y.name() + ": first attack " + clock(x.firstAttack()) + " against "
                                + clock(y.firstAttack()) + ", second centre " + clock(x.secondCentre())
                                + " against " + clock(y.secondCentre()))
                        .isTrue();
            }
        }
    }

    private static Seed play(long seed, String script, List<String> openings) {
        long[] firstAttack = {LIMIT + 1};
        long[] secondCentre = {LIMIT + 1};
        int[] launched = new int[4];
        boolean[][] out = new boolean[2][5]; // by seat, by plan id: whether it is away from home
        HeadlessMatch.run(
                HeadlessMatch.Ground.firstSkirmish(),
                DifficultyTest.firstSkirmish(),
                seed,
                LIMIT,
                List.of(script, script),
                (h, tick) -> {
                    long now = tick.tick();
                    if (now == 300) {
                        for (int f = 0; f < 2; f++) {
                            openings.add(KernelAccess.state(h.core())
                                    .aiSlots()
                                    .get(f)
                                    .openingName());
                        }
                    }
                    if (now % 20 == 0) {
                        for (int f = 0; f < 2; f++) {
                            ComputerPlayer p =
                                    KernelAccess.state(h.core()).aiSlots().get(f);
                            if (p == null) {
                                continue;
                            }
                            boolean[] away = new boolean[5];
                            for (PlanRecord plan : p.state().plans()) {
                                if (!plan.atHome() && plan.type() < 4) {
                                    away[plan.type()] = true;
                                    if (!out[f][plan.type()]) {
                                        launched[plan.type()]++;
                                        if (plan.type() != RAID) {
                                            firstAttack[0] = Math.min(firstAttack[0], now);
                                        }
                                    }
                                }
                            }
                            out[f] = away;
                        }
                    }
                    if (now % 600 == 0 && secondCentre[0] > LIMIT) {
                        int[] centres = new int[2];
                        for (var building : h.core().queries().buildings()) {
                            if (building.faction() < 2
                                    && building.template().value().endsWith("civic_centre")) {
                                centres[building.faction()]++;
                            }
                        }
                        if (centres[0] >= 2 || centres[1] >= 2) {
                            secondCentre[0] = now;
                        }
                    }
                },
                false,
                HeadlessMatch.FOGGED);
        return new Seed(firstAttack[0], secondCentre[0], launched);
    }

    private static long median(long[] values) {
        long[] sorted = values.clone();
        Arrays.sort(sorted);
        return (sorted[sorted.length / 2 - 1] + sorted[sorted.length / 2]) / 2;
    }

    private static String clock(long ticks) {
        long seconds = ticks / 20;
        return ticks > LIMIT ? "never" : String.format("%d:%02d", seconds / 60, seconds % 60);
    }
}
