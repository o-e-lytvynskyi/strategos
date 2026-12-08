package dev.strategos.core.sim.ai;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.diag.AiTimers.ModuleRun;
import dev.strategos.core.diag.AiTimers.Think;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.command.ScenarioSetup;
import dev.strategos.core.testkit.AiProfileFiles;
import dev.strategos.core.testkit.FirstSkirmish;
import dev.strategos.core.testkit.M11Scene;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.SoakScene;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The AI's per-tick cost under PERF-11's load without a Minecraft server, run by {@code :core:aiLoadProfile}: the
 * {@code m_11_ai} scene (the shipped team skirmish, three {@code very_hard} computers at the population cap) on the core
 * alone and the real clock. An unmeasured run of {@code -Pwarmup} ticks plays first, then the measured one of
 * {@code -Pticks}. The core's think window holds 16,384 thinks, so the run's thinks are collected every
 * {@link #SAMPLE} ticks. {@code -Pjfr=true} records a Flight Recorder file beside the report.
 */
public final class AiLoadProfile {
    /** How often the think window is read, in ticks (far fewer thinks than the window in between). */
    private static final int SAMPLE = 200;

    private static final Path DATA = HeadlessMatch.DATA;

    private AiLoadProfile() {}

    /** What one run left: the thinks, the ticks played and the units alive per faction. */
    private record Run(List<Think> thinks, long start, long ticks, List<Integer> units, long[] phase) {}

    private static M11Scene.Config config() throws IOException {
        Scenario shipped = Scenario.CODEC
                .parse(
                        JsonOps.INSTANCE,
                        JsonParser.parseString(Files.readString(DATA.resolve("scenarios/team_skirmish.json"))))
                .getOrThrow();
        List<Scenario.Slot> slots = new ArrayList<>();
        for (int k = 0; k < shipped.slots().size(); k++) {
            Scenario.Slot slot = shipped.slots().get(k);
            slots.add(
                    k < M11Scene.FIRST_COMPUTER
                            ? slot
                            : slot.with(ScenarioSetup.AI + Levels.PROFILE, slot.resources()));
        }
        String script = Levels.resolve(AiProfileFiles.script(DATA, Levels.PROFILE), Levels.TOP);
        return new M11Scene.Config(new Scenario(shipped.map(), "none", slots), script, SkirmishSetup.MAX_POPULATION);
    }

    private static Run play(M11Scene.Config config, FirstSkirmish map, long ticks) {
        long[] phase = new long[(int) ticks + 2];
        long[][] all = new long[dev.strategos.core.sim.Phase.values().length][(int) ticks + 2];
        long[] base = {-1};
        SimHarness h = SimHarness.builder()
                .clock(System::nanoTime)
                .metrics(new dev.strategos.core.port.MetricsSink() {
                    @Override
                    public void onPhase(long tick, int phaseOrdinal) {}

                    @Override
                    public void onTick(long tick, long[] phaseNanos) {
                        if (base[0] >= 0) {
                            int i = (int) (tick - base[0]);
                            if (i >= 0 && i < phase.length) {
                                phase[i] = phaseNanos[dev.strategos.core.sim.Phase.AI.ordinal()];
                                for (int k = 0; k < all.length && k < phaseNanos.length; k++) {
                                    all[k][i] = phaseNanos[k];
                                }
                            }
                        }
                    }
                })
                .size(FirstSkirmish.SIZE, FirstSkirmish.SIZE)
                .yBand(0, FirstSkirmish.HEIGHT, 16)
                .seed(SimHarness.DEFAULT_SEED)
                .factions(M11Scene.FACTIONS)
                .rules(MatchRules.DEFAULTS.withPlay(PlayRules.DEFAULTS))
                .starts(map.startSlots())
                .build();
        h.publishAll(map.voxels());
        h.step();
        SoakScene scene = config.create(map.startSlots());
        for (SoakScene.Issue i : scene.setup(TemplateSet.builtin())) {
            h.submit(i.issuer(), i.command());
        }
        List<Think> thinks = new ArrayList<>();
        long start = h.tick();
        base[0] = start;
        long from = start; // thinks at or after this tick are not yet collected
        for (long t = 0; t < ticks; t++) {
            h.step();
            for (SoakScene.Issue i : scene.next(h.core().queries())) {
                h.submit(i.issuer(), i.command());
            }
            if ((t + 1) % SAMPLE == 0 || t + 1 == ticks) {
                for (Think k : h.core().queries().aiTimes().recent()) {
                    if (k.tick() >= from) {
                        thinks.add(k);
                    }
                }
                from = h.tick();
            }
        }
        for (dev.strategos.core.sim.Phase ph : dev.strategos.core.sim.Phase.values()) {
            System.out.println(dist("phase " + ph, all[ph.ordinal()]));
        }
        List<Integer> units = new ArrayList<>();
        for (int f = 0; f < M11Scene.FACTIONS; f++) {
            units.add(h.core().queries().unitHandlesOf(new FactionSlot(f)).length);
        }
        return new Run(thinks, start, ticks, units, phase);
    }

    private static long pct(long[] sorted, double p) {
        return sorted.length == 0 ? 0 : sorted[(int) Math.min(sorted.length - 1, Math.ceil(p * sorted.length) - 1)];
    }

    private static String dist(String label, long[] v) {
        long[] s = v.clone();
        Arrays.sort(s);
        return String.format(
                Locale.ROOT,
                "%s (n=%d): p50 %d, p95 %d, p99 %d, p99.9 %d, max %d ns",
                label,
                s.length,
                pct(s, 0.5),
                pct(s, 0.95),
                pct(s, 0.99),
                pct(s, 0.999),
                s.length == 0 ? 0 : s[s.length - 1]);
    }

    /** The report of {@code run}: per-tick AI phase, per-module figures, the worst thinks, the end population. */
    static String report(Run run, long warmup) {
        long[] perTick = new long[(int) run.ticks()];
        for (Think t : run.thinks()) {
            int i = (int) (t.tick() - run.start());
            if (i >= 0 && i < perTick.length) {
                perTick[i] += t.nanos();
            }
        }
        long[] busy = Arrays.stream(perTick).filter(n -> n > 0).toArray();
        StringBuilder md = new StringBuilder("# The AI's load profile (M11 scene, core only)\n\n");
        md.append(String.format(
                Locale.ROOT,
                "`m_11_ai` on the core alone, real clock: %d warm-up ticks, then %d measured; %d thinks collected.%n%n",
                warmup,
                run.ticks(),
                run.thinks().size()));
        md.append("## AI phase per tick (sum of the tick's think nanos)\n\n");
        md.append("- ").append(dist("all ticks", perTick)).append('\n');
        md.append("- ").append(dist("ticks with a think", busy)).append('\n');
        md.append("- ")
                .append(dist("the AI phase as PERF-11's gate reads it (all ticks)", run.phase()))
                .append("\n\n");
        Map<String, List<ModuleRun>> byModule = new TreeMap<>();
        for (Think t : run.thinks()) {
            for (ModuleRun m : t.modules()) {
                byModule.computeIfAbsent(m.module(), k -> new ArrayList<>()).add(m);
            }
        }
        md.append("## Modules\n\n| module | runs | units mean | ns p50 | ns p95 | ns max | total ms |\n");
        md.append("|---|---:|---:|---:|---:|---:|---:|\n");
        byModule.forEach((name, runs) -> {
            long[] ns = runs.stream().mapToLong(ModuleRun::nanos).sorted().toArray();
            md.append(String.format(
                    Locale.ROOT,
                    "| %s | %d | %.2f | %d | %d | %d | %.1f |%n",
                    name,
                    ns.length,
                    runs.stream().mapToInt(ModuleRun::units).average().orElse(0),
                    pct(ns, 0.5),
                    pct(ns, 0.95),
                    ns[ns.length - 1],
                    Arrays.stream(ns).sum() / 1e6));
        });
        md.append("\n## The 10 worst thinks\n\n");
        run.thinks().stream()
                .sorted(Comparator.comparingLong(Think::nanos).reversed())
                .limit(10)
                .forEach(t -> {
                    md.append(String.format(
                            Locale.ROOT,
                            "- tick %d, faction %d: %d ns, %d units;",
                            t.tick(),
                            t.faction(),
                            t.nanos(),
                            t.units()));
                    for (ModuleRun m : t.modules()) {
                        md.append(String.format(Locale.ROOT, " %s %d ns / %d u,", m.module(), m.nanos(), m.units()));
                    }
                    md.setLength(md.length() - 1);
                    md.append('\n');
                });
        md.append("\n## Units alive at the end\n\n");
        for (int f = 0; f < run.units().size(); f++) {
            md.append(String.format(
                    Locale.ROOT, "- faction %d: %d%n", f, run.units().get(f)));
        }
        return md.toString();
    }

    public static void main(String[] args) throws IOException {
        Path out = Path.of(args.length > 0 ? args[0] : "build/reports/ai-load.md");
        long ticks = args.length > 1 ? Long.parseLong(args[1]) : 18_000;
        long warmup = args.length > 2 ? Long.parseLong(args[2]) : 6_000;
        M11Scene.Config config = config();
        FirstSkirmish map = FirstSkirmish.generateTeamSkirmish();
        if (warmup > 0) {
            System.out.println("warm-up run (unmeasured): " + warmup + " ticks");
            play(config, map, warmup);
        }
        System.out.println("measured run: " + ticks + " ticks");
        Run run = play(config, map, ticks);
        String md = report(run, warmup);
        Files.createDirectories(out.toAbsolutePath().getParent());
        Files.writeString(out, md);
        System.out.println(md);
    }
}
