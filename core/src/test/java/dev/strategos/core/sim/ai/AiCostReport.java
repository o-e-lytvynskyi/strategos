package dev.strategos.core.sim.ai;

import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.diag.AiTimers;
import dev.strategos.core.diag.AiTimers.Think;
import dev.strategos.core.testkit.SimHarness;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * M11 T3's cost of the AI's thinking, run by {@code :core:aiCostReport}: fogged conquest mirrors on the first skirmish
 * map, Normal against Normal and Hard against Hard, one match at a time on a real clock (this is test code, outside
 * {@code sim..}). It writes a Markdown report of every module's and every think's time and work units, and the worst
 * thinks with their breakdown. The first {@link #WARM_UP} ticks of each match are left out of the figures, and an
 * unmeasured match plays first, for the JVM to warm up. Run it with nothing else on the machine.
 */
public final class AiCostReport {
    /** The first two game minutes of a match, which the figures skip. */
    static final long WARM_UP = 2_400;

    private static final long MINUTE = 1_200;

    private AiCostReport() {}

    /** The thinks of one match of {@code level} against itself, played to {@code limit} ticks on the real clock. */
    static List<Think> play(
            String level, long seed, long limit, HeadlessMatch.Ground ground, Scenario scenario, String skirmish) {
        String script = Levels.resolve(skirmish, level, "");
        SimHarness[] seen = {null};
        HeadlessMatch.Result r = HeadlessMatch.run(
                ground,
                scenario,
                seed,
                limit,
                List.of(script, script),
                (h, out) -> seen[0] = h,
                false,
                HeadlessMatch.FOGGED,
                TemplateSet.builtin(),
                List.of(),
                System::nanoTime);
        if (r.summary().failed()) {
            throw new IllegalStateException(
                    level + " seed " + seed + ": " + r.summary().failure());
        }
        System.out.printf(
                Locale.ROOT,
                "%s seed %d: %d ticks, winner %d%n",
                level,
                seed,
                r.summary().ticks(),
                r.summary().winner());
        return seen[0].core().queries().aiTimes().recent();
    }

    /** The report over the thinks of Normal and of Hard (their ticks past the warm-up count). */
    static String report(List<Think> normal, List<Think> hard, int seeds, long limitMinutes) {
        StringBuilder md = new StringBuilder("# The AI's cost\n\n");
        md.append(String.format(
                Locale.ROOT,
                "%d seeded mirrors each of Normal and Hard on the first skirmish map (fog, conquest), at most %d game "
                        + "minutes, one at a time on `System.nanoTime`. Thinks in the first %d game minutes of each match "
                        + "are left out (JVM warm-up); an unmeasured match plays first when `-Pwarmup` is above 0. Nanos "
                        + "are wall time of one think or module run; units are the AI's work units.%n%n",
                seeds,
                limitMinutes,
                WARM_UP / MINUTE));
        List<Think> all = new ArrayList<>(normal);
        all.addAll(hard);
        section(md, "Normal", normal);
        section(md, "Hard", hard);
        section(md, "Both", all);
        return md.toString();
    }

    private static void section(StringBuilder md, String title, List<Think> thinks) {
        List<Think> kept = thinks.stream().filter(t -> t.tick() >= WARM_UP).toList();
        AiTimers.Stats s = AiTimers.summarise(kept);
        md.append("## ").append(title).append(" (").append(s.thinks()).append(" thinks)\n\n");
        md.append("| module | thinks | units mean | units max | ns p50 | ns p95 | ns max | ns per unit |\n");
        md.append("|---|---:|---:|---:|---:|---:|---:|---:|\n");
        for (AiTimers.Module m : s.modules()) {
            md.append(String.format(
                    Locale.ROOT,
                    "| %s | %d | %.2f | %d | %d | %d | %d | %s |%n",
                    m.name(),
                    m.thinks(),
                    m.thinks() == 0 ? 0.0 : (double) m.sumUnits() / m.thinks(),
                    m.maxUnits(),
                    m.nanos().p50(),
                    m.nanos().p95(),
                    m.nanos().max(),
                    perUnit(m.sumNanos(), m.sumUnits())));
        }
        md.append(String.format(
                Locale.ROOT,
                "%nPer think: ns p50 %d, p95 %d, max %d; units p50 %d, p95 %d, max %d.%n%n",
                s.nanos().p50(),
                s.nanos().p95(),
                s.nanos().max(),
                s.units().p50(),
                s.units().p95(),
                s.units().max()));
        md.append("The ").append(AiTimers.WORST).append(" most expensive thinks:\n\n");
        for (Think t : s.worst()) {
            md.append(String.format(
                    Locale.ROOT,
                    "- tick %d, faction %d: %d ns, %d units;",
                    t.tick(),
                    t.faction(),
                    t.nanos(),
                    t.units()));
            for (AiTimers.ModuleRun r : t.modules()) {
                md.append(String.format(Locale.ROOT, " %s %d ns / %d u,", r.module(), r.nanos(), r.units()));
            }
            md.setLength(md.length() - 1);
            md.append('\n');
        }
        md.append('\n');
    }

    private static String perUnit(long nanos, long units) {
        return units == 0 ? "-" : String.format(Locale.ROOT, "%.0f", (double) nanos / units);
    }

    /** {@code "n"} is seeds 1..n, {@code "a..b"} is a..b. */
    static long[] seedRange(String spec) {
        String[] parts = spec.split("\\.\\.");
        return parts.length == 2
                ? new long[] {Long.parseLong(parts[0]), Long.parseLong(parts[1])}
                : new long[] {1, Long.parseLong(parts[0])};
    }

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args.length > 0 ? args[0] : "build/reports/ai-cost.md");
        long[] seeds = seedRange(args.length > 1 ? args[1] : "10");
        long limitMinutes = args.length > 2 ? Long.parseLong(args[2]) : 45;
        long warmupMinutes = args.length > 3 ? Long.parseLong(args[3]) : 10;
        String skirmish = HeadlessMatch.read("ai/skirmish.json");
        HeadlessMatch.Ground ground = HeadlessMatch.Ground.firstSkirmish();
        Scenario scenario = OpeningBalance.firstSkirmish();
        if (warmupMinutes > 0) {
            System.out.println("warm-up match (unmeasured)");
            play("normal", 0, warmupMinutes * MINUTE, ground, scenario, skirmish);
        }
        List<List<Think>> byLevel = new ArrayList<>();
        for (String level : Stream.of("normal", "hard").toList()) {
            List<Think> thinks = new ArrayList<>();
            for (long seed = seeds[0]; seed <= seeds[1]; seed++) {
                thinks.addAll(play(level, seed, limitMinutes * MINUTE, ground, scenario, skirmish));
            }
            byLevel.add(thinks);
        }
        String md = report(byLevel.get(0), byLevel.get(1), (int) (seeds[1] - seeds[0] + 1), limitMinutes);
        Files.createDirectories(out.toAbsolutePath().getParent());
        Files.writeString(out, md);
        System.out.println(md);
        System.out.println("aiCostReport: " + out);
    }
}
