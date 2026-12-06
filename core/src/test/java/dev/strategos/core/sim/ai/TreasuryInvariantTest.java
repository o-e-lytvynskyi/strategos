package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.Scenario;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.OutputEvent;
import dev.strategos.core.sim.ai.board.RequestRecord;
import dev.strategos.core.sim.ai.board.Treasury;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * M11 T6 (AI-10.1): over 200 seeded AI-versus-AI matches (QA-12's five pairings in turn, on the first skirmish map, fog
 * on), each played for its first 20 game minutes, the treasury keeps its invariants at every think: the costs granted in
 * a think never exceed the stock the match itself held (read from the match, not from the treasury); no train,
 * placement, research or reseed a computer player sent was refused for resources; a standing request that became
 * affordable and within its patience is granted or withdrawn (or leaves the queue) within its patience plus two
 * thinks; and no record outlives its patience plus two thinks. (Twenty minutes, not QA-12's 45: the build order, the
 * first waves and the phases all fall inside them.)
 */
@Tag("slow") // 200 matches: verifySlow, not verify (core-test-budget)
class TreasuryInvariantTest {
    private static final int SEEDS = 200;
    private static final long LIMIT = 20 * 60 * 20L;
    private static final Set<String> SPENDERS =
            Set.of("strategos:train", "strategos:place_building", "strategos:research", "strategos:reseed");

    /** One match's verdict: what broke, and how much the treasury did. */
    private record Verdict(long seed, long thinks, long grants, long refusals, List<String> problems) {}

    private static Verdict play(OpeningBalance.Pairing p, long seed, String skirmish, Scenario scenario) {
        String a = Levels.resolve(skirmish, p.aLevel(), p.aOpening());
        String b = Levels.resolve(skirmish, p.bLevel(), p.bOpening());
        List<String> scripts = seed % 2 == 0 ? List.of(a, b) : List.of(b, a);
        List<String> problems = new ArrayList<>();
        long[] thinks = {0, 0};
        long[] grants = {0};
        long[] refusals = {0};
        long[] last = {-1, -1};
        long[][] before = new long[2][]; // the match's own stock at the end of the previous tick
        List<SortedMap<String, Long>> watched = List.of(new TreeMap<>(), new TreeMap<>());
        HeadlessMatch.run(
                HeadlessMatch.Ground.firstSkirmish(),
                scenario,
                seed,
                LIMIT,
                scripts,
                (h, out) -> {
                    for (OutputEvent e : out.events()) {
                        if (e instanceof CommandResult r
                                && !r.issuer().isAdmin()
                                && r.firstReason() == RejectReason.NOT_ENOUGH_RESOURCES
                                && SPENDERS.contains(r.kind())) {
                            problems.add("tick " + out.tick() + ": " + r.kind() + " granted and refused for resources");
                        }
                    }
                    for (int f = 0; f < 2; f++) {
                        List<Long> after =
                                h.core().queries().treasury(new FactionSlot(f)).stock();
                        long[] end = after.stream().mapToLong(Long::longValue).toArray();
                        long[] begin = before[f] == null ? end : before[f];
                        before[f] = end;
                        ComputerPlayer player =
                                KernelAccess.state(h.core()).aiSlots().get(f);
                        Treasury t = player == null ? null : player.treasury();
                        if (t == null || t.thinkTick() == last[f]) {
                            continue;
                        }
                        last[f] = t.thinkTick();
                        thinks[0]++;
                        long[] granted = t.granted();
                        for (int r = 0; r < granted.length && r < end.length; r++) {
                            // income only adds within a tick and commands apply a tick later: the think's stock lies
                            // between the match's stock at the previous tick's end and at this tick's
                            if (granted[r] > Math.max(begin[r], end[r])) {
                                problems.add("tick " + last[f] + ": granted " + granted[r] + " of resource " + r
                                        + " from a match stock of " + Math.max(begin[r], end[r]));
                            }
                        }
                        grants[0] += t.grants();
                        refusals[0] += t.ledgerRefusals();
                        serve(t, watched.get(f), player.period(), last[f], problems);
                    }
                },
                false,
                HeadlessMatch.FOGGED);
        return new Verdict(seed, thinks[0], grants[0], refusals[0], problems);
    }

    /**
     * A request is watched from the first think it is affordable and within its patience; it must be granted, withdrawn
     * or expired within its patience plus two thinks, and no record may stand longer than that from when it first stood.
     */
    private static void serve(
            Treasury t, SortedMap<String, Long> watched, int period, long now, List<String> problems) {
        SortedMap<String, Long> seen = new TreeMap<>();
        for (RequestRecord rec : t.standing()) {
            String key = rec.requester() + ":" + rec.category() + ":" + rec.item();
            long bound = t.patience(rec.category());
            bound = bound == Long.MAX_VALUE ? bound : bound + 2L * period;
            boolean ownerClears = rec.category() == Treasury.STEP
                    || rec.category() == Treasury.STEP_HELD
                    || rec.category() == Treasury.RESEARCH
                    || rec.category()
                            == Treasury.DROPSITE; // they stand until their owner clears them, as M10's due did
            if (!ownerClears && now - rec.since() > bound) {
                problems.add("tick " + now + ": " + key + " stands " + (now - rec.since()) + " ticks, patience "
                        + t.patience(rec.category()));
            }
            if (now - rec.lastAsked() >= (long) Treasury.EXPIRY_THINKS * period) {
                problems.add("tick " + now + ": " + key + " was last asked " + (now - rec.lastAsked()) + " ticks ago");
            }
            if (t.affordableStanding(rec)) {
                long from = watched.getOrDefault(key, now);
                seen.put(key, from);
                if (now - from > bound) {
                    problems.add("tick " + now + ": " + key + " affordable since " + from + " and neither granted nor"
                            + " withdrawn");
                }
            }
        }
        watched.clear();
        watched.putAll(seen); // a request that left the queue, or is not affordable now, starts again when it is
    }

    @Test
    void grantsNeverExceedTheStockNoGrantIsRefusedAndAnAffordableRequestIsServed() throws Exception {
        String skirmish = HeadlessMatch.read("ai/skirmish.json");
        Scenario scenario = OpeningBalance.firstSkirmish();
        List<OpeningBalance.Pairing> pairings = OpeningBalance.pairings();
        List<Callable<Verdict>> jobs = new ArrayList<>();
        for (long seed = 1; seed <= SEEDS; seed++) {
            long s = seed;
            OpeningBalance.Pairing p = pairings.get((int) ((s - 1) % pairings.size()));
            jobs.add(() -> play(p, s, skirmish, scenario));
        }
        int threads = Math.max(1, Runtime.getRuntime().availableProcessors() / 2);
        List<Verdict> verdicts = OpeningBalance.inParallel(jobs, threads, "treasuryInvariant");
        long thinks = 0;
        long grants = 0;
        long refusals = 0;
        for (Verdict v : verdicts) {
            assertThat(v.problems()).as("seed " + v.seed()).isEmpty();
            thinks += v.thinks();
            grants += v.grants();
            refusals += v.refusals();
        }
        assertThat(thinks).as("the matches were played, the computers thought").isGreaterThan(SEEDS * 100L);
        System.out.println(
                "TREASURY same-think second spends refused by the ledger: " + refusals + " in " + thinks + " thinks");
        assertThat(grants).as("and the treasury granted").isGreaterThan(SEEDS * 20L);
    }
}
