package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.port.MetricsSink;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.PageRef;
import dev.strategos.core.sim.map.MapGenerationRequest;
import dev.strategos.core.sim.map.MapGenerationRequest.Script;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.gametest.suites.PerfVerdicts.Window;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.content.GeneratedMapPackage;
import dev.strategos.mod.server.content.MapPackage;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSource;
import dev.strategos.mod.server.match.MatchSpace;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;

/** MAP-03 generation and PERF-12 startup through the real generated-package importer. */
final class M12MapStartupPerf {
    private static final long SEED = 17L;
    private static final Script SCRIPT = Script.MAINLAND;
    private static final int FACTIONS = 4;
    private static final long LIMIT_NANOS = 60_000_000_000L;
    private static final long NAV_LIMIT_BYTES = 32L << 20;
    private static final long NANOS_PER_MILLI = 1_000_000L;

    private M12MapStartupPerf() {}

    static void run(GameTestHelper h) {
        StrategosServer server = StrategosServer.get();
        Window generationWindow = new Window();
        JsonObject generation = new JsonObject();
        generationWindow.start();
        measureGeneration(server, 384, generation);
        List<String> generationViolations = new ArrayList<>();
        if (generation.get("generationNanos").getAsLong() >= LIMIT_NANOS) {
            generationViolations.add("MAP-03: the 384-square package took 60 seconds or longer");
        }
        generation.addProperty("limitNanosExclusive", LIMIT_NANOS);
        verdict(h, "m12_generation_384", generation, generationWindow, generationViolations);

        Window largeGenerationWindow = new Window();
        JsonObject largeGeneration = new JsonObject();
        largeGenerationWindow.start();
        MapPackage map = measureGeneration(server, 512, largeGeneration);
        largeGeneration.addProperty("test", "m12_generation_512");
        largeGenerationWindow.addTo(largeGeneration);
        largeGeneration.addProperty("verdict", largeGenerationWindow.gateInvalid() ? "invalid" : "report-only");
        PerfVerdicts.write("m12_generation_512", largeGeneration);

        MapManifest manifest = map.manifest();
        JsonObject startup = new JsonObject();
        describeMap(manifest, startup);
        BlockPos origin = h.absolutePos(BlockPos.ZERO).offset(52 * 2_048, 0, 0);
        MatchSpace space = new MatchSpace(
                h.getLevel().dimension(),
                origin,
                manifest.sizeX(),
                manifest.sizeZ(),
                origin.getY(),
                origin.getY() + manifest.height() - 1);
        ResourceLocation mapId = Objects.requireNonNull(ResourceLocation.tryParse(manifest.id()));
        MatchOptions options = new MatchOptions(
                SEED,
                FACTIONS,
                false,
                MatchSource.GAMETEST,
                null,
                MetricsSink.none(),
                origin.getY() + manifest.startSlots().getFirst().y(),
                mapId);
        // Window samples in the background throughout asynchronous import and prewarm.
        Window startupWindow = new Window();
        startupWindow.start();
        long started = System.nanoTime();
        MatchRuntime runtime = server.matches().create(h.getLevel(), space, options, map);
        int expectedPages = (manifest.sizeX() / VoxelSlice.SIDE) * (manifest.sizeZ() / VoxelSlice.SIDE);
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(
                        runtime.lifecycle() == MatchLifecycle.FAULTED
                                || (runtime.lifecycle() == MatchLifecycle.RUNNING && ready(runtime, expectedPages)),
                        "importing and publishing all generated terrain pages"))
                .thenExecute(() -> {
                    long launchNanos = System.nanoTime() - started;
                    long importerMillis = runtime.importMillis();
                    startup.addProperty("launchNanos", launchNanos);
                    startup.addProperty("importMillis", importerMillis);
                    startup.addProperty("prewarmLimitNanosExclusive", LIMIT_NANOS);
                    startup.addProperty("navLimitBytes", NAV_LIMIT_BYTES);
                    startup.addProperty("expectedPages", expectedPages);
                    startup.addProperty("lifecycle", runtime.lifecycle().name());
                    List<String> violations = new ArrayList<>();
                    if (runtime.lifecycle() == MatchLifecycle.RUNNING) {
                        // The remainder also counts registration, population and the observation delay.
                        long prewarmUpperBound = launchNanos - importerMillis * NANOS_PER_MILLI;
                        long navBytes = core(runtime).queries().navigationBytes();
                        startup.addProperty("prewarmUpperBoundNanos", prewarmUpperBound);
                        startup.addProperty(
                                "publishedPages",
                                core(runtime).queries().pageRefs().size());
                        startup.addProperty("navBytes", navBytes);
                        if (!manifest.terrainHash().equals(runtime.importedHash())) {
                            violations.add("PERF-12: imported terrain differs from the generated package");
                        }
                        if (importerMillis < 0 || prewarmUpperBound < 0 || prewarmUpperBound >= LIMIT_NANOS) {
                            violations.add("PERF-12: initial prewarm upper bound was not below 60 seconds");
                        }
                        if (navBytes <= 0 || navBytes > NAV_LIMIT_BYTES) {
                            violations.add("Budget G: generated arena navigation uses " + navBytes + " bytes");
                        }
                    } else {
                        violations.add("PERF-12: the generated match faulted: " + runtime.faultMessage());
                    }
                    try {
                        verdict(h, "m12_startup_512", startup, startupWindow, violations);
                    } finally {
                        server.matches().dispose(runtime.id());
                    }
                })
                .thenSucceed();
    }

    private static void verdict(
            GameTestHelper h, String name, JsonObject report, Window window, List<String> violations) {
        report.addProperty("test", name);
        window.addTo(report);
        JsonArray broken = new JsonArray();
        violations.forEach(broken::add);
        report.add("violations", broken);
        String verdict = window.gateInvalid() ? "invalid" : violations.isEmpty() ? "pass" : "fail";
        report.addProperty("verdict", verdict);
        PerfVerdicts.write(name, report);
        if (verdict.equals("fail")) {
            h.fail(String.join("; ", violations));
        }
    }

    private static MapPackage measureGeneration(StrategosServer server, int size, JsonObject report) {
        long start = System.nanoTime();
        MapPackage map = GeneratedMapPackage.prepare(
                        new MapGenerationRequest(SCRIPT, size, SEED, FACTIONS),
                        server.templates().set(),
                        server.blockClasses(),
                        server.materials(),
                        server.economy())
                .build();
        long nanos = System.nanoTime() - start;
        describeMap(map.manifest(), report);
        report.addProperty("generationNanos", nanos);
        return map;
    }

    private static void describeMap(MapManifest manifest, JsonObject report) {
        report.addProperty("script", SCRIPT.id());
        report.addProperty("seed", SEED);
        report.addProperty("size", manifest.sizeX());
        report.addProperty("factions", FACTIONS);
        report.addProperty("terrainHash", manifest.terrainHash());
    }

    private static boolean ready(MatchRuntime runtime, int expectedPages) {
        List<PageRef> refs = core(runtime).queries().pageRefs();
        return refs.size() == expectedPages && refs.stream().noneMatch(PageRef::pending);
    }
}
