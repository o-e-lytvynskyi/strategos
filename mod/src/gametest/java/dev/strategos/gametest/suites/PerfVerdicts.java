package dev.strategos.gametest.suites;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.strategos.core.diag.AiTimers;
import dev.strategos.core.sim.econ.EconomyTimes;
import dev.strategos.core.sim.territory.TerritorySystem;
import dev.strategos.core.testkit.AiGate;
import dev.strategos.core.testkit.BattleScene;
import dev.strategos.core.testkit.BudgetCheck;
import dev.strategos.core.testkit.EconomyScene;
import dev.strategos.core.testkit.ForeignLoad;
import dev.strategos.core.testkit.ForeignLoad.Assessment;
import dev.strategos.core.testkit.ForeignLoad.Reading;
import dev.strategos.core.testkit.GeneratedMultiplayerScene;
import dev.strategos.core.testkit.M10Scene;
import dev.strategos.core.testkit.M11Scene;
import dev.strategos.core.testkit.M14Scene;
import dev.strategos.core.testkit.MultiplayerScene;
import dev.strategos.core.testkit.MvpScene;
import dev.strategos.core.testkit.Percentiles;
import dev.strategos.core.testkit.TerritoryScene;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.gametest.framework.GameTestHelper;
import org.jspecify.annotations.Nullable;

/**
 * What the perf GameTests share: their verdicts and JSON files ({@code pass}, {@code fail}, {@code report-only} or
 * {@code invalid}, see {@link PerfTests}), the soaks' judgement, the gate list, the CI factor and the foreign-load
 * window. Split out of {@link PerfTests} in M3 T1, so the suite keeps its tests and their names.
 */
final class PerfVerdicts {
    static final long MS = 1_000_000L;

    /**
     * The first-loop soak per unit on the M4 Pro ({@code perf/first-loop-m4pro.json}), the base both scenes' soaks
     * compare with (PERF-06.2 and PERF-07.2): budget A's p95 and budget B's p95 a unit, re-taken in M4 T22 on map v3
     * with the workers gathering. M1's crowd soak, 600 walkers, was PERF-06's base while the first loop's workers stood
     * idle in the arena; gathering, they cost twice a walker's share, another load.
     */
    static final double M3_A_PER_UNIT = 11_648;

    static final double M3_B_PER_UNIT = 12_630;

    /**
     * The economy soak per unit on the M4 Pro ({@code perf/economy-m4pro.json}, {@code perUnitP95Ns}), the base the
     * battle soak compares with (PERF-08): budget A's p95 a unit with 316 units alive.
     */
    static final double M4_A_PER_UNIT = 6_878;

    static final double M4_B_PER_UNIT = 10_109;

    /**
     * The battle soak per unit on the M4 Pro ({@code perf/battle-m4pro.json}), the base the MVP soak's A p95 a unit is
     * held to, within {@link #PER_UNIT_GROWTH} (PERF-09). M5's report gives it as 1.139 x M4's base; the MVP soak holds A
     * without the AI's phase to it, the AI being M6's own new cost and reported beside it (the branch file's Decisions).
     */
    static final double M5_A_PER_UNIT =
            1.139 * M4_A_PER_UNIT; // M5 spec §11: the battle soak's A per unit, 1.139 x M4's

    /** PERF-06.2 and PERF-07.2: a unit-driven bucket's p95 per unit grows at most 15 % over its base's. */
    static final double PER_UNIT_GROWTH = 1.15;

    private PerfVerdicts() {}

    /**
     * The soak's verdicts: its own failures always (the melee soak's and the first loop's only reported: fighting units
     * stand by design), each budget as its gate says; an invalid run asserts nothing. A soak paced faster than 20 ticks
     * a second gates only budget C, its p95 at most 23 ms over the speed (MATCH-05.4: 15.3 ms at 1.5).
     */
    static void judgeSoak(GameTestHelper h, SoakResult r, Window window, boolean stress) {
        boolean generated = r.config().scene() instanceof GeneratedMultiplayerScene.Config;
        boolean multiplayer = generated || r.config().scene() instanceof MultiplayerScene.Config;
        boolean melee = r.config().melee();
        boolean loose = melee || r.config().firstLoop();
        boolean fast = r.config().speed() > 1;
        // PERF-16 and PERF-17 (the M10 scene): four computer factions on MAP-02, A-C and E gate, D and G are reported
        boolean m10Scene = r.config().scene() instanceof M10Scene.Config;
        // PERF-11 (the M11 scene): three computers at the top level and an idle seat, gated as the territory soak is
        boolean m11Scene = r.config().scene() instanceof M11Scene.Config;
        // PERF-18 (the M14 scene): the lake map's four factions, gated as the M10 and M11 scenes are, plus D: ships'
        // paths are its own new cost
        boolean m14Scene = r.config().scene() instanceof M14Scene.Config;
        boolean territoryScene =
                r.config().scene() instanceof TerritoryScene.Config || m10Scene || m11Scene || m14Scene;
        // PERF-13 (the open-world scene): A-C and G gate; D is reported, and E is: the walkers' chunks are most of its
        // bytes
        OpenWorldScene.Config openWorld = r.config().scene() instanceof OpenWorldScene.Config ow ? ow : null;
        SoakResult.GeneratedLoad generatedLoad = generated
                ? Objects.requireNonNull(
                        Objects.requireNonNull(r.multiplayerLoad()).generated())
                : null;
        long[] baselineInclusive = generatedLoad == null ? r.baseline() : inclusiveBaseline(generatedLoad.baseline());
        long without = Percentiles.percentile(baselineInclusive, 0.50);
        long[] b = new long[r.tick().length];
        long[] c = new long[r.tick().length];
        for (int i = 0; i < c.length; i++) {
            c[i] = r.tick()[i] + r.between()[i];
            b[i] = Math.max(0, (generated ? c[i] : r.tick()[i]) - without);
        }
        double seconds = r.tick().length / 20.0;
        List<String> broken = new ArrayList<>();
        JsonObject budgets = new JsonObject();
        if (fast) {
            long limit = scaled(Math.round(23 * MS / r.config().speed()));
            budgets.add(
                    "c", budget("c", "budget C at " + r.config().speed() + "x", c, 0.95, limit, broken, gated("c")));
            budgets.add("a", budget("a", "budget A", r.core(), 0.99, Long.MAX_VALUE, broken, false));
        } else if (stress) {
            budgets.add("c", budget("c", "budget C, stress", c, 0.95, scaled(50 * MS), broken, true));
            budgets.add("a", budget("a", "budget A", r.core(), 0.99, Long.MAX_VALUE, broken, false));
            budgets.add("d", budget("d", "budget D", r.paths(), 0.99, Long.MAX_VALUE, broken, false));
        } else {
            budgets.add("a", budget("a", "budget A", r.core(), 0.50, scaled(5 * MS), broken, gated("a")));
            budgets.add("a_p99", budget("a", "budget A", r.core(), 0.99, scaled(10 * MS), broken, gated("a")));
            budgets.add("b", budget("b", "budget B", b, 0.95, scaled(17 * MS), broken, generated || gated("b")));
            budgets.add("c", budget("c", "budget C", c, 0.95, scaled(23 * MS), broken, gated("c")));
            if (r.config().scene() instanceof MvpScene.Config) { // PERF-09.2: 23 ms over D-18's fastest speed, 1.5
                budgets.add(
                        "c_fastest_speed",
                        budget(
                                "c",
                                "budget C at 1.5x",
                                c,
                                0.95,
                                scaled(Math.round(23 * MS / 1.5)),
                                broken,
                                gated("c")));
            }
            budgets.add(
                    "d",
                    budget(
                            "d",
                            "budget D",
                            r.paths(),
                            0.99,
                            scaled(2 * MS),
                            broken,
                            gated("d") && !melee && (!territoryScene || m14Scene) && openWorld == null));
            JsonArray viewers = new JsonArray();
            for (long bytes : r.viewerBytes()) {
                long perSecond = Math.round(bytes / seconds);
                JsonObject viewer = new JsonObject();
                viewer.addProperty("bytesPerSecond", perSecond);
                viewer.addProperty("limit", 100 * 1024);
                if (multiplayer && !generated) viewer.addProperty("totalGameplayBytes", bytes);
                if (generated) viewer.addProperty("totalEncodedBytes", bytes);
                boolean exceeds = multiplayer ? bytes > (100 * 1024) * seconds : perSecond > 100 * 1024;
                if (exceeds && gated("e") && !melee && openWorld == null) {
                    broken.add("budget E: " + perSecond + " bytes per second for a viewer, above 102,400");
                }
                viewers.add(viewer);
            }
            budgets.add("e", viewers);
            budgets.addProperty("e_bodies_paired_mean", r.viewerUnits());
            budgets.addProperty("e_bodies_paired_most", r.viewerUnitsMost());
            if (r.navBytes() > 32L << 20 && gated("g") && !melee && !territoryScene) {
                broken.add("budget G: nav takes " + r.navBytes() + " bytes at " + (generated ? "512²" : "384²"));
            }
        }
        JsonObject json = new JsonObject();
        json.addProperty("test", r.config().name());
        json.addProperty("seed", r.seed());
        json.addProperty("units", r.units());
        json.addProperty("ticks", r.config().ticks());
        json.addProperty("samples", r.tick().length);
        if (r.config().scene() instanceof MultiplayerScene.Config setup) {
            json.addProperty("factions", MultiplayerScene.FACTIONS);
            json.addProperty("populationPerFactionAtStart", setup.scale().population());
            json.addProperty("buildingsPerFactionAtStart", setup.scale().buildings());
            json.addProperty("terrainExcludedFromE", true);
            var load = Objects.requireNonNull(r.multiplayerLoad());
            json.add(
                    "workload",
                    multiplayerLoad(
                            setup.scale().population(), setup.scale().buildings(), load, broken, "PERF-10", false));
            if (r.refusedOrders() != 0) broken.add("PERF-10 workload commands refused: " + r.refusedOrders());
        }
        if (r.config().scene() instanceof GeneratedMultiplayerScene.Config setup) {
            var load = Objects.requireNonNull(r.multiplayerLoad());
            var proof = Objects.requireNonNull(generatedLoad);
            JsonObject evidence = multiplayerLoad(
                    setup.scale().population(), setup.scale().buildings(), load, broken, "PERF-12", true);
            evidence.addProperty("populationPerFactionAtStart", setup.scale().population());
            evidence.addProperty("populationCapPerFactionAtStart", setup.scale().population());
            evidence.add("populationEveryTick", populationEvidence(proof, r.tick().length, broken));
            evidence.addProperty("populationRecoveryTailTicks", proof.recoveryTailTicks());
            JsonArray carrying = new JsonArray();
            Arrays.stream(proof.carry()).forEach(carrying::add);
            evidence.add("secondsWithWorkersCarryingResources", carrying);
            evidence.addProperty("constructionCompleted", proof.construction());
            evidence.addProperty("fightHits", proof.hits());
            evidence.addProperty("fightDeaths", proof.deaths());
            json.add("workload", evidence);
            json.addProperty("factions", GeneratedMultiplayerScene.FACTIONS);
            json.addProperty("mapSize", M12Workload.SIZE);
            json.addProperty("terrainHash", proof.terrainHash());
            json.addProperty("baselineIncludesBetweenTicks", true);
            json.addProperty("baselineRegisteredMatches", 0);
            json.addProperty("baselineChunks", proof.baseline().chunks());
            json.addProperty("baselineVanillaViewers", proof.baseline().viewers());
            json.addProperty("baselineSamples", baselineInclusive.length);
            json.addProperty(
                    "baselineBetweenTicksP50",
                    Percentiles.percentile(proof.baseline().betweenTicks(), 0.50));
            json.addProperty(
                    "baselineBetweenTicksP95",
                    Percentiles.percentile(proof.baseline().betweenTicks(), 0.95));
            json.addProperty("baselineCombinedP50", without);
            json.addProperty("baselineCombinedP95", Percentiles.percentile(baselineInclusive, 0.95));
            json.addProperty("terrainExcludedFromE", false);
            if (r.tick().length != (stress ? 6_000 : 24_000)
                    || load.samples() != r.tick().length / 20
                    || r.viewerBytes().length != GeneratedMultiplayerScene.FACTIONS
                    || proof.baseline().viewers() != GeneratedMultiplayerScene.FACTIONS
                    || baselineInclusive.length != CrowdSoak.BASELINE) {
                broken.add("PERF-12: incomplete samples or viewers");
            }
            if (r.refusedOrders() != 0) broken.add("PERF-12 workload commands refused: " + r.refusedOrders());
            if (r.unitOrders() == 0) broken.add("PERF-12: no accepted movement orders");
            if (!stress) {
                SoakCosts generatedCosts = r.costs();
                if (r.navBytes() <= 0 || generatedCosts == null || generatedCosts.saveNanos() <= 0) {
                    broken.add("PERF-12: missing navigation memory or persistent snapshot sample");
                }
                if (proof.hits() == 0
                        || proof.construction() == 0
                        || Arrays.stream(proof.carry()).min().orElse(0) == 0) {
                    broken.add("PERF-12: missing combat, completed construction or real resource hauling");
                }
                if (Arrays.stream(r.viewerBytes()).anyMatch(bytes -> bytes <= 0) || r.viewerUnitsMost() <= 0) {
                    broken.add("PERF-12: no encoded player traffic or paired bodies");
                }
            }
        }
        json.addProperty("baselineTickP50", Percentiles.percentile(r.baseline(), 0.50));
        json.addProperty("baselineTickP95", Percentiles.percentile(r.baseline(), 0.95));
        json.addProperty("tickP50", Percentiles.percentile(r.tick(), 0.50));
        json.addProperty("tickP95", Percentiles.percentile(r.tick(), 0.95));
        json.addProperty("betweenTicksMax", Arrays.stream(r.between()).max().orElse(0));
        json.add("budgets", budgets);
        json.addProperty("navBytes", r.navBytes());
        json.addProperty("groupOrders", r.groupOrders());
        json.addProperty("unitOrders", r.unitOrders());
        json.addProperty("failedOrders", r.failedOrders());
        json.addProperty("nudges", r.nudges());
        JsonArray rungs = new JsonArray();
        Arrays.stream(r.rungs()).forEach(rungs::add);
        json.add("ladderRungs", rungs);
        JsonArray histogram = new JsonArray();
        Arrays.stream(r.stuck()).forEach(histogram::add);
        json.add("stuckHistogram", histogram);
        json.addProperty("stuckHistogramBuckets", "<40, 40, 100, 200, 400, 600+ ticks without progress");
        json.addProperty("mostStuck", r.mostStuck());
        json.addProperty("worst", r.worst());
        json.addProperty("journal", String.valueOf(r.journal()));
        window.addTo(json);
        SoakCosts costs = r.costs();
        if (costs != null) {
            json.add(
                    multiplayer
                            ? "multiplayer"
                            : r.config().scene() instanceof MvpScene.Config
                                    ? "mvp"
                                    : openWorld != null
                                            ? "m13"
                                            : m14Scene
                                                    ? "m14"
                                                    : m11Scene
                                                            ? "m11"
                                                            : m10Scene
                                                                    ? "m10"
                                                                    : territoryScene
                                                                            ? "territory"
                                                                            : r.config()
                                                                                                    .scene()
                                                                                            instanceof
                                                                                            BattleScene.Config
                                                                                    ? "battle"
                                                                                    : r.config()
                                                                                                            .scene()
                                                                                                    instanceof
                                                                                                    EconomyScene.Config
                                                                                            ? "economy"
                                                                                            : "firstLoop",
                    firstLoop(r, costs, b, broken, !stress && !fast && !territoryScene && openWorld == null));
            if (openWorld != null) {
                json.add("openWorld", openWorld.probe().report(broken));
            }
            if (m11Scene && costs.thinks() != null) {
                json.add("ai", aiGate(costs, broken));
            }
            if (costs.territory() != null) {
                json.add("systems", systems(costs.territory(), broken));
            }
            if (costs.depth() != null) {
                json.add("systems", depth(costs.depth()));
            }
            if (costs.expansion() != null) {
                json.add("systems", M14Perf.systems(costs.expansion()));
            }
            if (costs.fog() != null) {
                boolean fogEdge = r.config().scene() instanceof MultiplayerScene.Config mc && mc.fogEdge();
                boolean teamsLocked = fogEdge && r.fights().length >= 3 && r.fights()[0] != 0;
                long crossBoundaryHits = fogEdge && r.fights().length >= 3 ? r.fights()[1] : 0;
                long crossBoundaryDeaths = fogEdge && r.fights().length >= 3 ? r.fights()[2] : 0;
                json.add("fog", fog(costs.fog(), fogEdge, teamsLocked, crossBoundaryHits, crossBoundaryDeaths));
            }
        }
        if (melee) {
            json.addProperty("waves", r.fights()[0]);
            json.addProperty("hits", r.fights()[1]);
            json.addProperty("deaths", r.fights()[2]);
            JsonArray notes = new JsonArray();
            r.failures().forEach(notes::add); // the crowd soak's own checks: fighting units stand by design
            json.add("crowdChecks", notes);
        }
        if (loose && !melee) {
            JsonArray notes = new JsonArray();
            r.failures().forEach(notes::add);
            json.add("crowdChecks", notes);
        }
        List<String> failures = loose ? List.of() : r.failures();
        JsonArray failed = new JsonArray();
        failures.forEach(failed::add);
        broken.forEach(failed::add);
        json.add("violations", failed);
        String verdict = window.gateInvalid() ? "invalid" : failed.isEmpty() ? "pass" : "fail";
        json.addProperty("verdict", verdict);
        write(r.config().name(), json);
        if (verdict.equals("fail")) {
            h.fail(String.join("; ", failures.isEmpty() ? broken : failures));
        } else {
            h.succeed();
        }
    }

    private static long[] inclusiveBaseline(M12Workload.BaselineReceipt receipt) {
        long[] ticks = receipt.serverTicks();
        long[] between = receipt.betweenTicks();
        long[] inclusive = new long[ticks.length];
        for (int i = 0; i < inclusive.length; i++) inclusive[i] = ticks[i] + between[i];
        return inclusive;
    }

    private static JsonArray populationEvidence(SoakResult.GeneratedLoad proof, int samples, List<String> broken) {
        JsonArray factions = new JsonArray();
        for (int f = 0; f < proof.population().length; f++) {
            var recovery = proof.population()[f];
            JsonObject row = new JsonObject();
            row.addProperty("faction", f);
            row.addProperty("samples", recovery.samples());
            row.addProperty("minLivingUnits", recovery.minimumLiving());
            row.addProperty("maxLivingUnits", recovery.maximumLiving());
            row.addProperty("deficitTicks", recovery.deficitTicks());
            row.addProperty("longestMeasuredDeficitTicks", recovery.longestDeficit());
            row.addProperty("overshootTicks", recovery.overshootTicks());
            row.addProperty("wrongCapTicks", recovery.wrongCapTicks());
            row.addProperty("missedRefillDeadlines", recovery.missedDeadlines());
            row.addProperty("pendingRefill", recovery.pending());
            if (recovery.samples() != samples || !recovery.sustained() || recovery.minimumLiving() == 0) {
                broken.add("PERF-12 faction " + f + " did not sustain its population within the refill schedule");
            }
            factions.add(row);
        }
        return factions;
    }

    /**
     * PERF-11: the AI phase's p50, p95, p99 and largest over the sampled ticks, the slice's time (a think runs over
     * its level's slices, one a tick, M11 §2.4) and the work units it spends, over the window's slices, and the
     * modules' time and the worst slices; the AI phase's p95 at most 2.5 ms, scaled by the CI factor, gates under {@code a},
     * and the longest slice is reported only (judged through budgets A and C).
     */
    private static JsonObject aiGate(SoakCosts costs, List<String> broken) {
        int ai = costs.phaseNames().indexOf("AI");
        long[] phase = new long[costs.phases().length];
        for (int i = 0; i < phase.length; i++) {
            phase[i] = costs.phases()[i] == null || ai < 0 ? 0 : costs.phases()[i][ai];
        }
        AiGate.Report report = AiGate.measure(phase, Objects.requireNonNull(costs.thinks()));
        List<String> over = AiGate.violations(report, ciFactor());
        JsonObject json = new JsonObject();
        JsonObject phaseJson = new JsonObject();
        phaseJson.addProperty("samples", report.ticks());
        phaseJson.addProperty("p50", report.phaseP50());
        phaseJson.addProperty("p95", report.phaseP95());
        phaseJson.addProperty("p99", report.phaseP99());
        phaseJson.addProperty("max", report.phaseMax());
        phaseJson.addProperty("limitP95", Math.round(AiGate.PHASE_P95_LIMIT * ciFactor()));
        json.add("phasePerTick", phaseJson);
        JsonObject slice = new JsonObject();
        slice.addProperty("thinks", report.thinks());
        slice.addProperty("p50", report.sliceP50());
        slice.addProperty("p95", report.sliceP95());
        slice.addProperty("max", report.sliceMax());
        json.add("slice", slice);
        JsonObject units = new JsonObject();
        units.addProperty("p50", report.unitsP50());
        units.addProperty("p95", report.unitsP95());
        units.addProperty("max", report.unitsMax());
        json.add("workUnitsPerThink", units);
        JsonArray modules = new JsonArray();
        for (AiTimers.Module m : AiTimers.summarise(costs.thinks()).modules()) {
            JsonObject row = new JsonObject();
            row.addProperty("module", m.name());
            row.addProperty("runs", m.thinks());
            row.addProperty("sumMs", m.sumNanos() / 1_000_000);
            row.addProperty("p50", m.nanos().p50());
            row.addProperty("p95", m.nanos().p95());
            row.addProperty("max", m.nanos().max());
            row.addProperty("sumUnits", m.sumUnits());
            row.addProperty("maxUnits", m.maxUnits());
            modules.add(row);
        }
        json.add("modules", modules);
        JsonArray worst = new JsonArray();
        for (AiTimers.Think t : AiTimers.summarise(costs.thinks()).worst()) {
            JsonObject row = new JsonObject();
            row.addProperty("tick", t.tick());
            row.addProperty("faction", t.faction());
            row.addProperty("nanos", t.nanos());
            row.addProperty("units", t.units());
            JsonArray runs = new JsonArray();
            t.modules().forEach(m -> runs.add(m.module() + " " + m.nanos() / 1_000 + "us " + m.units() + "u"));
            row.add("modules", runs);
            worst.add(row);
        }
        json.add("worst", worst);
        boolean gates = gated("a");
        json.addProperty("verdict", over.isEmpty() ? "pass" : gates ? "fail" : "report-only");
        JsonArray notes = new JsonArray();
        over.forEach(notes::add);
        json.add("violations", notes);
        if (gates) {
            broken.addAll(over);
        }
        return json;
    }

    private static JsonObject multiplayerLoad(
            int population,
            int buildings,
            SoakResult.MultiplayerLoad load,
            List<String> broken,
            String card,
            boolean generated) {
        String[] metrics = {"population", "livingUnits", "finishedBuildings"};
        var factions = new JsonArray();
        for (int f = 0; f < MultiplayerScene.FACTIONS; f++) {
            var row = new JsonObject();
            row.addProperty("faction", f);
            for (int metric = 0; metric < metrics.length; metric++) {
                var range = new JsonObject();
                range.addProperty("min", load.minimum(metric, f));
                range.addProperty("max", load.maximum(metric, f));
                range.addProperty("mean", load.mean(metric, f));
                row.add(metrics[metric], range);
            }
            if ((!generated && load.mean(0, f) < population)
                    || load.minimum(1, f) == 0
                    || load.mean(2, f) < buildings) {
                broken.add(card + " faction " + f + " fell below the measured workload");
            }
            factions.add(row);
        }
        var result = new JsonObject();
        result.addProperty("samples", load.samples());
        result.addProperty("unitReplacements", load.unitReplacements());
        result.addProperty("buildingReplacements", load.buildingReplacements());
        result.add("factions", factions);
        return result;
    }

    /** PERF-15: vision, targeted re-tracking, pairing and fog-edge combat telemetry over the sampled window. */
    private static JsonObject fog(
            SoakCosts.Fog f, boolean fogEdge, boolean teamsLocked, long crossBoundaryHits, long crossBoundaryDeaths) {
        JsonObject json = new JsonObject();
        json.addProperty("fogEdge", fogEdge);
        json.addProperty("teamsLocked", teamsLocked);
        json.addProperty("crossBoundaryHits", crossBoundaryHits);
        json.addProperty("crossBoundaryDeaths", crossBoundaryDeaths);
        JsonObject vision = spread(f.vision());
        vision.addProperty("meanPerTick", Arrays.stream(f.vision()).average().orElse(0));
        vision.addProperty("totalNanos", Arrays.stream(f.vision()).sum());
        json.add("vision", vision);

        JsonObject retracking = spread(f.retracking());
        retracking.addProperty(
                "meanPerTick", Arrays.stream(f.retracking()).average().orElse(0));
        retracking.addProperty("totalNanos", Arrays.stream(f.retracking()).sum());
        long[] activeRetrack = Arrays.stream(f.retracking()).filter(v -> v > 0).toArray();
        retracking.addProperty("activeTicks", activeRetrack.length);
        retracking.add("active", spread(activeRetrack));
        json.add("retracking", retracking);

        long totalPairs = Arrays.stream(f.pairing()).sum();
        long activePairTicks = Arrays.stream(f.pairing()).filter(v -> v > 0).count();
        JsonObject pairing = new JsonObject();
        pairing.addProperty("totalPairs", totalPairs);
        pairing.addProperty("meanPerTick", Arrays.stream(f.pairing()).average().orElse(0));
        pairing.addProperty("maxPerTick", Arrays.stream(f.pairing()).max().orElse(0));
        pairing.addProperty("activeTicks", activePairTicks);
        pairing.addProperty(
                "meanPerActiveRefresh", activeRetrack.length == 0 ? 0.0 : (double) totalPairs / activeRetrack.length);
        json.add("pairing", pairing);
        return json;
    }

    /**
     * A scene's report, the first loop's (PERF-06.2 and .4) or the economy's (PERF-07.2 and .4): the placements'
     * commands phase, the writer's and the fx's time a tick, the scene's counts, the node index's and the dropsite
     * queries' times, the blob's save in the window (budget G, at most 100 ms), A's split into the core's step, its
     * phases and the mod's part, and A's and B's p95 per unit against the first loop's base; with {@code gates}, A per
     * unit gates under {@code a} and the save under {@code g}.
     */
    private static JsonObject firstLoop(SoakResult r, SoakCosts costs, long[] b, List<String> broken, boolean gates) {
        JsonObject json = new JsonObject();
        json.add("placement", spread(costs.placement()));
        json.add("writer", spread(costs.writer()));
        json.add("fx", spread(costs.fx()));
        json.add("adapter", spread(costs.adapter())); // budget A's mod part; the rest is the core's step
        long[] step = new long[Math.min(r.core().length, costs.adapter().length)];
        for (int i = 0; i < step.length; i++) {
            step[i] = r.core()[i] - costs.adapter()[i];
        }
        json.add("step", spread(step));
        JsonObject phases = new JsonObject(); // the step's phases
        for (int p = 0; p < costs.phaseNames().size(); p++) {
            long[] v = new long[costs.phases().length];
            for (int i = 0; i < v.length; i++) {
                v[i] = costs.phases()[i] == null ? 0 : costs.phases()[i][p];
            }
            phases.add(costs.phaseNames().get(p), spread(v));
        }
        json.add("phases", phases);
        json.addProperty("placed", costs.placed());
        json.addProperty("placementsRefused", costs.refused());
        json.addProperty("waves", costs.waves());
        json.addProperty("buildingsAtEnd", costs.buildings());
        json.addProperty("saveNanos", costs.saveNanos());
        EconomyTimes.Stats e = costs.economy();
        JsonObject economy = new JsonObject(); // PERF-07.4
        economy.addProperty("nodeIndexSearches", e.searches());
        economy.addProperty("nodeIndexSearchNsMean", e.searches() == 0 ? 0 : e.searchNanos() / e.searches());
        economy.addProperty("nodeIndexBuilds", e.builds());
        economy.addProperty("nodeIndexBuildNsMean", e.builds() == 0 ? 0 : e.buildNanos() / e.builds());
        economy.addProperty("dropsiteQueries", e.dropsites());
        economy.addProperty("dropsiteQueryNsMean", e.dropsites() == 0 ? 0 : e.dropsiteNanos() / e.dropsites());
        json.add("economyTimes", economy);
        boolean openWorld =
                r.config().scene() instanceof OpenWorldScene.Config; // its save gates, its per-unit A does not
        if ((gates || openWorld) && gated("g") && costs.saveNanos() > scaled(100 * MS)) {
            broken.add("budget G: the save took " + costs.saveNanos() + " ns, above " + scaled(100 * MS));
        }
        if (r.config().scene() instanceof MvpScene.Config
                || r.config().scene() instanceof TerritoryScene.Config
                || r.config().scene() instanceof M10Scene.Config
                || openWorld
                || r.config().scene() instanceof MultiplayerScene.Config
                || r.config().scene() instanceof GeneratedMultiplayerScene.Config) {
            mvp(json, r, costs, b, broken, gates);
            return json;
        }
        boolean battle = r.config().scene() instanceof BattleScene.Config; // against M4's economy soak
        boolean m4 = battle || r.config().scene() instanceof EconomyScene.Config;
        double aBase = battle ? M4_A_PER_UNIT : M3_A_PER_UNIT;
        double bBase = battle ? M4_B_PER_UNIT : M3_B_PER_UNIT;
        int units = r.config().expectedUnits();
        int ai = costs.phaseNames().indexOf("AI");
        long[] withoutAi = new long[Math.min(r.core().length, costs.phases().length)];
        for (int i = 0; i < withoutAi.length; i++) { // M6's AI is a new system, reported in systemsPerTick
            long aiNanos = costs.phases()[i] == null || ai < 0 ? 0 : costs.phases()[i][ai];
            withoutAi[i] = r.core()[i] - aiNanos;
        }
        double aPerUnit = (double) Percentiles.percentile(withoutAi, 0.95) / units;
        double aWithAiPerUnit = (double) Percentiles.percentile(r.core(), 0.95) / units;
        double bPerUnit = (double) Percentiles.percentile(b, 0.95) / units;
        JsonObject perUnit = new JsonObject();
        perUnit.addProperty("units", units);
        perUnit.addProperty(
                "base", battle ? "the economy soak, map v3 (M4 T28)" : "the first-loop soak, map v3 (M4 T22)");
        perUnit.addProperty("aP95PerUnitNs", aPerUnit);
        perUnit.addProperty("aP95PerUnitWithAiNs", aWithAiPerUnit);
        perUnit.addProperty("aBasePerUnitNs", aBase);
        perUnit.addProperty("aGrowth", aPerUnit / aBase);
        perUnit.addProperty("bP95PerUnitNs", bPerUnit);
        perUnit.addProperty("bBasePerUnitNs", bBase);
        perUnit.addProperty("bGrowth", bPerUnit / bBase);
        perUnit.addProperty(
                "note",
                "A gates; B is reported: below 600 units the tick's fixed work, not the units, makes most of B's p95");
        json.add("perUnit", perUnit);
        if (gates && gated("a") && aPerUnit > aBase * PER_UNIT_GROWTH * ciFactor()) {
            broken.add(String.format(
                    "budget A per unit: p95 %.0f ns a unit, over %.0f (the %s's base %.0f + 15 %%)",
                    aPerUnit, aBase * PER_UNIT_GROWTH, battle || m4 ? "economy" : "first loop", aBase));
        }
        SoakCosts.Combat combat = costs.combat();
        if (combat != null) {
            json.add("combat", combat(combat, r.core().length));
        }
        return json;
    }

    /**
     * PERF-09: the MVP soak's part of the report, beside the first loop's: the systems M6 adds, a tick's cost in
     * nanoseconds over the sampled window (the AI's phase; the WORLD phase, which runs the vision first and the
     * terrain's edits, the gear and the alerts after it; the trackers' refresh, which runs one tick in five), and A's
     * and B's p95 per unit. A's is held to the M5 battle soak's within 15 % once that base is archived
     * ({@link #M5_A_PER_UNIT}); until then the comparison is skipped and says so.
     */
    private static void mvp(
            JsonObject json, SoakResult r, SoakCosts costs, long[] b, List<String> broken, boolean gates) {
        JsonObject systems = new JsonObject();
        for (String name : List.of("AI", "WORLD")) {
            int p = costs.phaseNames().indexOf(name);
            long[] v = new long[costs.phases().length];
            for (int i = 0; i < v.length; i++) {
                v[i] = costs.phases()[i] == null || p < 0 ? 0 : costs.phases()[i][p];
            }
            systems.add(name.equals("AI") ? "ai" : "vision", spread(v));
        }
        JsonObject trackers = spread(costs.trackers());
        trackers.addProperty(
                "meanPerTick", Arrays.stream(costs.trackers()).average().orElse(0));
        systems.add("trackersRefresh", trackers);
        systems.addProperty(
                "note",
                "vision is the WORLD phase (vision, then terrain edits, gear and alerts); the trackers' refresh runs"
                        + " one tick in five, so read its meanPerTick");
        json.add("systemsPerTick", systems);
        int units = r.config().expectedUnits();
        int ai = costs.phaseNames().indexOf("AI");
        long[] withoutAi = new long[Math.min(r.core().length, costs.phases().length)];
        for (int i = 0; i < withoutAi.length; i++) { // M6's AI is a new system, reported in systemsPerTick
            long aiNanos = costs.phases()[i] == null || ai < 0 ? 0 : costs.phases()[i][ai];
            withoutAi[i] = r.core()[i] - aiNanos;
        }
        double aPerUnit = (double) Percentiles.percentile(withoutAi, 0.95) / units;
        double aWithAiPerUnit = (double) Percentiles.percentile(r.core(), 0.95) / units;
        double bPerUnit = (double) Percentiles.percentile(b, 0.95) / units;
        JsonObject perUnit = new JsonObject();
        perUnit.addProperty("units", units);
        perUnit.addProperty("aP95PerUnitNs", aPerUnit);
        perUnit.addProperty("aP95PerUnitWithAiNs", aWithAiPerUnit);
        perUnit.addProperty("bP95PerUnitNs", bPerUnit);
        if (Double.isNaN(M5_A_PER_UNIT)) {
            perUnit.addProperty("comparison", "skipped: no base archived (perf/battle-m4pro.json)");
        } else {
            perUnit.addProperty("base", "the battle soak, M5 spec §11 (1.139 x M4's base), A without the AI's phase");
            perUnit.addProperty("aBasePerUnitNs", M5_A_PER_UNIT);
            perUnit.addProperty("aGrowth", aPerUnit / M5_A_PER_UNIT);
            // Per §17.3, per-unit normalization applies below 600 units; PERF-12 runs at 600 units gated by Budget A.
            if (gates
                    && gated("a")
                    && !(r.config().scene() instanceof GeneratedMultiplayerScene.Config)
                    && aPerUnit > M5_A_PER_UNIT * PER_UNIT_GROWTH * ciFactor()) {
                broken.add(String.format(
                        "budget A per unit: p95 %.0f ns a unit, over %.0f (the battle soak's base %.0f + 15 %%)",
                        aPerUnit, M5_A_PER_UNIT * PER_UNIT_GROWTH, M5_A_PER_UNIT));
            }
        }
        json.add("perUnit", perUnit);
    }

    /**
     * PERF-16: the territory and garrison systems' part of the report, {@code systems}: the territory system's run each
     * sampled tick, which is the {@code WORLD} phase's territory share, its recomputes in the window and the most in any
     * {@value TerritorySystem#CADENCE} ticks, the tick thread's wait on the recompute job (the territory never blocks a
     * tick), and the garrison and capture systems' runs. Two gates, under {@code c}: the join's p99 at most half a
     * millisecond, and no window of {@value TerritorySystem#CADENCE} ticks holding two recomputes.
     */
    private static JsonObject systems(SoakCosts.Territory t, List<String> broken) {
        JsonObject territory = spread(t.territory());
        long recomputes = Arrays.stream(t.recomputes()).sum();
        long most = 0;
        long window = 0;
        for (int i = 0; i < t.recomputes().length; i++) {
            window += t.recomputes()[i];
            if (i >= TerritorySystem.CADENCE) {
                window -= t.recomputes()[i - TerritorySystem.CADENCE];
            }
            most = Math.max(most, window);
        }
        territory.addProperty("recomputes", recomputes);
        territory.addProperty("mostRecomputesPerCadenceWindow", most);
        territory.addProperty("cadenceTicks", TerritorySystem.CADENCE);
        JsonObject join = spread(t.join());
        long joinLimit = scaled(MS / 2);
        join.addProperty("limitP99", joinLimit);
        territory.add("join", join);
        JsonObject garrison = spread(t.garrison());
        JsonObject capture = spread(t.capture());
        garrison.add("capture", capture);
        JsonObject systems = new JsonObject();
        systems.add("territory", territory);
        systems.add("garrison", garrison);
        systems.addProperty(
                "note",
                "territory is the territory system's run, part of the WORLD phase; join is the tick thread's wait on"
                        + " its recompute job; garrison's capture is the capture system's run, in the COMBAT phase");
        if (gated("c")) {
            long p99 = t.join().length == 0 ? 0 : Percentiles.percentile(t.join(), 0.99);
            if (p99 > joinLimit) {
                broken.add("territory blocks the tick: its job's join waits p99 " + p99 + " ns, above " + joinLimit);
            }
            if (most > 1) {
                broken.add("territory recomputes " + most + " times within " + TerritorySystem.CADENCE
                        + " ticks, above 1");
            }
        }
        return systems;
    }

    /**
     * PERF-17: the M10 systems' part of the report, {@code systems}: what the formation system, the wild animals'
     * thinking (fauna) and the ability system (cooldowns, buffs, autocast) cost a sampled tick, in nanoseconds. Reported,
     * not gated: they are inside budget A, which gates.
     */
    private static JsonObject depth(SoakCosts.Depth d) {
        JsonObject systems = new JsonObject();
        systems.add("formation", spread(d.formation()));
        systems.add("fauna", spread(d.fauna()));
        systems.add("ability", spread(d.ability()));
        systems.addProperty("formedFraction", d.formed());
        JsonObject scene = new JsonObject();
        scene.addProperty("marches", d.marches());
        scene.addProperty("charges", d.charges());
        scene.addProperty("researches", d.researches());
        JsonArray phases = new JsonArray();
        for (String phase : d.phases()) {
            phases.add(phase);
        }
        scene.add("phases", phases);
        systems.add("scene", scene);
        systems.addProperty(
                "note",
                "formation is the formation system's run and ability the ability system's, both UNIT_AI; fauna is the"
                        + " Gaia units' own turns to think inside the units' state machines (UNIT_AI), the animals'"
                        + " fleeing and hunting included; the abilities' orders and the units' use of them count in the"
                        + " units' thinking, not here");
        return systems;
    }

    /**
     * PERF-08: what the combat systems cost a tick (nanoseconds, over the sampled window): the units' targeting, the
     * centres' volleys, the shot system, the damage system and their sum, and the window's searches, shots fired,
     * hits and deaths with the means per tick.
     */
    private static JsonObject combat(SoakCosts.Combat c, int ticks) {
        JsonObject json = new JsonObject();
        json.add("targetingPerTick", spread(c.targeting()));
        json.add("volleysPerTick", spread(c.volleys()));
        json.add("shotsPerTick", spread(c.shots()));
        json.add("damagePerTick", spread(c.damage()));
        long[] sum = new long[c.targeting().length];
        for (int i = 0; i < sum.length; i++) {
            sum[i] = c.targeting()[i] + c.volleys()[i] + c.shots()[i] + c.damage()[i];
        }
        json.add("combatPerTick", spread(sum));
        json.addProperty("targetingSearches", c.searches());
        json.addProperty("targetingSearchesPerTick", ticks == 0 ? 0 : (double) c.searches() / ticks);
        json.addProperty("shotsFired", c.shotsFired());
        json.addProperty("shotsFiredPerTick", ticks == 0 ? 0 : (double) c.shotsFired() / ticks);
        json.addProperty("hits", c.hits());
        json.addProperty("hitsPerTick", ticks == 0 ? 0 : (double) c.hits() / ticks);
        json.addProperty("deaths", c.deaths());
        return json;
    }

    /** A sample's count, p50, p95, p99 and largest, in nanoseconds. */
    static JsonObject spread(long[] samples) {
        JsonObject json = new JsonObject();
        json.addProperty("samples", samples.length);
        if (samples.length == 0) {
            return json;
        }
        json.addProperty("p50", Percentiles.percentile(samples, 0.50));
        json.addProperty("p95", Percentiles.percentile(samples, 0.95));
        json.addProperty("p99", Percentiles.percentile(samples, 0.99));
        json.addProperty("max", Arrays.stream(samples).max().orElse(0));
        return json;
    }

    /** One budget's figure as JSON; a breach of a gated one joins {@code broken}. */
    private static JsonObject budget(
            String gate, String name, long[] samples, double q, long limit, List<String> broken, boolean gates) {
        long value = Percentiles.percentile(samples, q);
        JsonObject json = new JsonObject();
        json.addProperty("gate", gate);
        json.addProperty("percentile", q);
        json.addProperty("ns", value);
        json.addProperty("p50", Percentiles.percentile(samples, 0.50));
        json.addProperty("max", Arrays.stream(samples).max().orElse(0));
        json.addProperty("limit", limit == Long.MAX_VALUE ? -1 : limit);
        boolean over = value > limit;
        json.addProperty("verdict", limit == Long.MAX_VALUE || !gates ? "report-only" : over ? "fail" : "pass");
        if (over && gates) {
            broken.add(name + ": p" + Math.round(q * 100) + " " + value + " ns above the limit " + limit);
        }
        return json;
    }

    /** Whether a gate is listed in {@code strategos.perf.gates}, so it fails the run rather than reports. */
    static boolean gated(String gate) {
        return Arrays.asList(
                        System.getProperty("strategos.perf.gates", "a,c,d,e,g").split(","))
                .contains(gate);
    }

    static long scaled(long limit) {
        return Math.round(limit * ciFactor());
    }

    static double ciFactor() {
        return Double.parseDouble(System.getProperty("strategos.perf.ciFactor", "1"));
    }

    /** Writes the result and fails a listed gate on a breach; an invalid run asserts nothing. */
    static void verdict(
            GameTestHelper h,
            String name,
            String gate,
            BudgetCheck budget,
            long[] samples,
            Window window,
            JsonObject extra) {
        List<String> violations = budget.violations(samples);
        boolean listed = Arrays.asList(
                        System.getProperty("strategos.perf.gates", "a,c,d,e,g").split(","))
                .contains(gate);
        String verdict;
        if (window.gateInvalid()) {
            verdict = "invalid";
        } else if (!listed) {
            verdict = "report-only";
        } else {
            verdict = violations.isEmpty() ? "pass" : "fail";
        }
        JsonObject json = new JsonObject();
        json.addProperty("test", name);
        json.addProperty("gate", gate);
        json.addProperty("unit", "ns");
        json.addProperty("samples", samples.length);
        json.addProperty("p50", Percentiles.percentile(samples, 0.50));
        json.addProperty("p95", Percentiles.percentile(samples, 0.95));
        json.addProperty("p99", Percentiles.percentile(samples, 0.99));
        json.addProperty("max", Arrays.stream(samples).max().orElse(0));
        json.addProperty("p50Limit", budget.p50Limit());
        json.addProperty("p99Limit", budget.p99Limit());
        window.addTo(json);
        json.addProperty("verdict", verdict);
        JsonArray broken = new JsonArray();
        violations.forEach(broken::add);
        json.add("violations", broken);
        extra.entrySet().forEach(e -> json.add(e.getKey(), e.getValue()));
        write(name, json);
        if (verdict.equals("fail")) {
            h.fail(String.join("; ", violations) + " (ns)");
        }
    }

    static void write(String name, JsonObject json) {
        if (json.has("foreignCpu")) {
            json.addProperty("foreignCpuSource", Window.source());
        }
        Path dir = Path.of(System.getProperty("strategos.perf.out", "build/reports/perf"));
        try {
            Files.createDirectories(dir);
            Files.writeString(
                    dir.resolve(name + ".json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(json) + "\n",
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The foreign CPU load over a measured window, from the one-second readings of {@link ForeignLoadSampler} (plus a
     * fresh reading at each end), all cumulative counters over the same interval. A counter that cannot be read makes
     * the window unavailable and the run {@code invalid}, never zero. The explicit
     * {@code strategos.perf.fakeForeignLoad} self-test override is identified in every report (QA-07.3). The
     * assessment is taken once, at the first question after the window ends, so every verdict of one window agrees.
     */
    static final class Window {
        /** The first window's start in the JVM: the preflight is everything the sampler read before it. */
        private static final AtomicReference<@Nullable Long> FIRST_START = new AtomicReference<>();
        /**
         * The shortest span the load is judged over. Mach ticks are sampled at 100 Hz while the process's CPU time is
         * exact, so a window of a few ticks gives nonsense (a 46 ms window read 56 % with one busy core of twelve,
         * calibration (b)); a shorter window is judged by the sampler's readings just before it, at least its last
         * minute: 10 s spans overlapped quiet and busy stretches of a noisy machine (ADR-0026 round 4).
         */
        private static final long MIN_SPAN_NANOS = 60_000_000_000L;
        /** Wall-clock time beyond the monotonic clock that counts as sleep, above clock corrections. */
        private static final long SLEEP_TOLERANCE_MILLIS = 2_000;

        private @Nullable Reading startReading;
        private @Nullable String startFailure;
        private long startNanos;
        private long startWallMillis;
        private double windowSeconds;
        private boolean started;
        private @Nullable ForeignLoad frozen;

        /** The window opens: its first reading. */
        void start() {
            started = true;
            frozen = null;
            startReading = null;
            startFailure = null;
            startNanos = System.nanoTime();
            startWallMillis = System.currentTimeMillis();
            FIRST_START.compareAndSet(null, startNanos);
            if (fake() != null) {
                return;
            }
            try {
                startReading = ForeignLoadSampler.now();
            } catch (CpuCounters.Unavailable e) {
                startFailure = e.getMessage();
            }
        }

        /** The sampler thread already reads every second; kept so the callers' per-second hooks need no change. */
        void sampleForeignLoad() {}

        private static @Nullable Double fake() {
            String fake = System.getProperty("strategos.perf.fakeForeignLoad", "");
            return fake.isBlank() ? null : Double.parseDouble(fake);
        }

        private ForeignLoad load() {
            ForeignLoad load = frozen;
            if (load == null) {
                load = measure();
                frozen = load;
            }
            return load;
        }

        private ForeignLoad measure() {
            Double fake = fake();
            if (fake != null) {
                return ForeignLoad.fixed(fake);
            }
            if (!started) {
                return ForeignLoad.unavailable("CPU measurement window was not started");
            }
            String failure = ForeignLoadSampler.failure();
            if (failure != null) {
                return ForeignLoad.unavailable(failure);
            }
            Reading first = startReading;
            if (first == null) {
                return ForeignLoad.unavailable(startFailure == null ? "no first CPU reading" : startFailure);
            }
            Reading end;
            try {
                end = ForeignLoadSampler.now();
            } catch (CpuCounters.Unavailable e) {
                return ForeignLoad.unavailable(e.getMessage());
            }
            // nanoTime and the CPU counters stop while the machine sleeps; the wall clock does not. A run that slept
            // (the Mac's idle sleep, calibration round 2) measured a machine in and out of dark wake, not this one.
            long sleptMillis =
                    System.currentTimeMillis() - startWallMillis - (System.nanoTime() - startNanos) / 1_000_000;
            if (sleptMillis > SLEEP_TOLERANCE_MILLIS) {
                return ForeignLoad.unavailable(
                        "the machine slept about " + sleptMillis / 1000 + " s during the window");
            }
            windowSeconds = (end.nanos() - first.nanos()) / 1e9;
            long from = Math.min(first.nanos(), end.nanos() - MIN_SPAN_NANOS);
            List<Reading> readings = new ArrayList<>(ForeignLoadSampler.between(from, first.nanos() - 1));
            readings.add(first);
            for (Reading r : ForeignLoadSampler.between(first.nanos(), end.nanos())) {
                if (r.nanos() > first.nanos() && r.nanos() < end.nanos()) {
                    readings.add(r);
                }
            }
            readings.add(end);
            return ForeignLoad.of(readings);
        }

        private ForeignLoad preflight() {
            Long first = FIRST_START.get();
            if (first == null || fake() != null) {
                return ForeignLoad.unavailable("no preflight");
            }
            return ForeignLoad.of(ForeignLoadSampler.between(Long.MIN_VALUE, first));
        }

        private Assessment assessment() {
            return load().assess(Runtime.getRuntime().availableProcessors(), preflight());
        }

        /** The mean foreign load over the window (1 when it could not be measured). */
        double meanForeignLoad() {
            return load().mean();
        }

        /** True when the run is invalid under the gate: the mean is over the limit, or the load is unavailable. */
        boolean gateInvalid() {
            return assessment().gateInvalid();
        }

        /** The window's load in a result file: the gate's number, and the telemetry beside it. */
        void addTo(JsonObject json) {
            json.addProperty("foreignCpu", meanForeignLoad());
            json.add("foreignLoad", telemetry());
        }

        JsonObject telemetry() {
            ForeignLoad load = load();
            Assessment a = assessment();
            int cpus = Runtime.getRuntime().availableProcessors();
            JsonObject json = new JsonObject();
            json.addProperty("source", source());
            json.addProperty("logicalCpus", cpus);
            json.addProperty("intervalSeconds", fake() != null ? 0 : 1);
            json.addProperty("intervals", load.intervals());
            json.addProperty("windowSeconds", windowSeconds);
            json.addProperty("seconds", load.seconds());
            json.addProperty("available", load.available());
            json.addProperty("mean", load.mean());
            json.addProperty("p95", load.p95());
            json.addProperty("peak", load.peak());
            json.addProperty("gateLimit", ForeignLoad.meanLimit(cpus));
            json.addProperty("proposedBurstLimit", ForeignLoad.proposedBurstLimit(cpus));
            json.addProperty("proposedValid", a.proposedValid());
            JsonArray reasons = new JsonArray();
            a.reasons().forEach(reasons::add);
            json.add("reasons", reasons);
            ForeignLoad pre = preflight();
            JsonObject preflight = new JsonObject();
            preflight.addProperty("seconds", pre.seconds());
            preflight.addProperty("mean", pre.mean());
            preflight.addProperty("p95", pre.p95());
            preflight.addProperty("peak", pre.peak());
            json.add("preflight", preflight);
            return json;
        }

        /** Names where the numbers came from, in every report. */
        static String source() {
            return fake() != null ? "self-test override" : CpuCounters.source();
        }
    }
}
