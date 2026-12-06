package dev.strategos.core.sim.map;

import com.google.gson.GsonBuilder;
import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.MapObject;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.SpawnDeposit;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MapGeneratorVersion;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchEnded;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.OutputEvent;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.TickOutputs;
import dev.strategos.core.sim.ai.Levels;
import dev.strategos.core.sim.command.ScenarioSetup;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.journal.JournalExport;
import dev.strategos.core.sim.map.MapGenerationRequest.Script;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.Material;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.SliceMaterials;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.core.testkit.JournalFiles;
import dev.strategos.core.testkit.ProvingGround;
import dev.strategos.core.testkit.SimHarness;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;

/**
 * MAP-04's fixed 200-seed AI-versus-AI side-bias matrix, run by {@code :core:mapBiasMatrix}: each of the four seeded
 * map scripts ({@code mainland}, {@code river}, {@code highlands}, {@code forest}) at size 256 for 2 players on fixed
 * seeds {@code 0..seedsPerScript-1}, both sides playing symmetric {@code ai:skirmish} at normal difficulty with fog on
 * and conquest victory. It writes {@code summary.json} and {@code summary.md} and exits 1 if any match errors or if
 * either start wins 121 or more of 200 seeds.
 */
public final class MapBiasMatrix {
    /** MAP-04 AC#2: fixed seeds per script. */
    static final int SEEDS = 200;

    /** Standard 2-player seeded arena size. */
    static final int SIZE = 256;

    /** Two symmetric starts per match. */
    static final int PLAYERS = 2;

    /** MAP-04 AC#2: neither start may win 121 or more of 200 seeds. */
    static final int BIAS_LIMIT_EXCLUSIVE = 121;

    /** Default match tick limit: 60 game minutes. */
    static final long LIMIT = 60L * 1_200;

    /** Fogged conquest with fair AI, matching live skirmish play. */
    static final PlayRules FOGGED = new PlayRules(PlayRules.Victory.CONQUEST, false, false, false);

    /** Production resource yields for the seeded map palette. */
    static final Map<String, Material> BLOCK_YIELDS = Map.of(
            "minecraft:stone", new Material(MaterialKind.STONE, "stone", "rock", 5_000),
            "minecraft:oak_log", ProvingGround.LOG_MATERIAL,
            "minecraft:oak_leaves", ProvingGround.LEAF_MATERIAL,
            "minecraft:sweet_berry_bush", ProvingGround.BUSH_MATERIAL);

    /** Production navigation classes for the seeded map palette. */
    static final Map<String, Short> BLOCK_CLASSES = Map.of(
            "minecraft:air", BlockClass.AIR,
            "minecraft:stone", BlockClass.SOLID,
            "minecraft:dirt", BlockClass.SOLID,
            "minecraft:grass_block", BlockClass.SOLID,
            "minecraft:oak_log", BlockClass.SOLID,
            "minecraft:oak_leaves", BlockClass.of(16, BlockClass.LEAVES),
            "minecraft:sweet_berry_bush", BlockClass.of(0, BlockClass.PASSABLE | BlockClass.HAZARD),
            "minecraft:water", BlockClass.of(0, BlockClass.PASSABLE | BlockClass.WATER));

    /** One match outcome. {@code winnerSlot} is 0, 1, or -1 for a draw/unfinished match or error. */
    record Row(
            String script,
            long seed,
            int winnerSlot,
            long ticks,
            long stateHash,
            List<Long> commands,
            long wallMillis,
            String failure) {
        boolean failed() {
            return !failure.isEmpty();
        }

        boolean draw() {
            return failure.isEmpty() && winnerSlot < 0;
        }
    }

    /** Per-script side-bias tally. */
    record ScriptTally(
            String script,
            int seeds,
            int start0Wins,
            int start1Wins,
            int draws,
            int errors,
            int maxSideWins,
            long medianTicks,
            long longestTicks,
            boolean passed) {}

    /** Structured JSON report written to {@code summary.json}. */
    record Summary(
            int seedsPerScript,
            int size,
            int players,
            long limitTicks,
            int maxSideWinsAllowed,
            List<ScriptTally> scripts,
            List<String> failures,
            List<Row> rows) {}

    /** The end event distinguishes mutual elimination from a draw at the tick limit. */
    record PlayedMatch(Row row, boolean ended) {}

    /** Evidence for one seed range. The complete script verdict is produced after aggregation. */
    record ShardReport(
            int schemaVersion,
            String script,
            int seedStart,
            int seedCount,
            int generatorVersion,
            String sourceSha,
            int size,
            int players,
            long limitTicks,
            List<PlayedMatch> rows) {}

    private MapBiasMatrix() {}

    static String readSkirmishScript() {
        Path repo = Path.of(System.getProperty("strategos.repoRoot", ".."));
        Path file = repo.resolve("mod/src/main/resources/data/strategos/strategos/ai/skirmish.json");
        if (!Files.exists(file)) {
            file = Path.of("mod/src/main/resources/data/strategos/strategos/ai/skirmish.json");
        }
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read ai/skirmish.json from " + file, e);
        }
    }

    static String normalSkirmishScript() {
        return Levels.resolve(readSkirmishScript(), "normal");
    }

    /** Parses a comma-separated script list, or returns all four scripts when blank. */
    static List<Script> parseScripts(String csv) {
        if (csv.isBlank()) {
            return List.of(Script.values());
        }
        List<Script> selected = new ArrayList<>();
        for (String token : csv.split(",")) {
            String trimmed = token.trim().toLowerCase(Locale.ROOT);
            if (trimmed.isEmpty()) {
                continue;
            }
            Script found = null;
            for (Script candidate : Script.values()) {
                if (candidate.id().equals(trimmed)) {
                    found = candidate;
                    break;
                }
            }
            if (found == null) {
                throw new IllegalArgumentException("unknown map script: " + token);
            }
            if (!selected.contains(found)) {
                selected.add(found);
            }
        }
        if (selected.isEmpty()) {
            throw new IllegalArgumentException("no map scripts selected");
        }
        return List.copyOf(selected);
    }

    /** Plays one headless AI-vs-AI match on {@code script} with {@code seed} up to {@code limit} ticks. */
    static Row play(
            Script script,
            long seed,
            long limit,
            TemplateSet templates,
            String normalScript,
            @Nullable Path reportDir) {
        return play(script, seed, limit, templates, normalScript, reportDir, 0, null);
    }

    @FunctionalInterface
    interface Observer {
        void afterTick(SimHarness harness, TickOutputs output, boolean terminal);
    }

    /** Diagnostic variant: observes completed ticks and can grant both factions wood during normal setup. */
    static Row play(
            Script script,
            long seed,
            long limit,
            TemplateSet templates,
            String normalScript,
            @Nullable Path reportDir,
            int extraWoodPerSlot,
            @Nullable Observer observer) {
        return playMatch(script, seed, limit, templates, normalScript, reportDir, extraWoodPerSlot, observer)
                .row();
    }

    private static PlayedMatch playMatch(
            Script script,
            long seed,
            long limit,
            TemplateSet templates,
            String normalScript,
            @Nullable Path reportDir,
            int extraWoodPerSlot,
            @Nullable Observer observer) {
        long started = System.nanoTime();
        SimHarness harness = null;
        long[] commands = new long[PLAYERS];
        int winner = -1;
        boolean ended = false;
        String failure = "";
        try {
            GeneratedMap map = SeededMaps.generate(
                    new MapGenerationRequest(script, SIZE, seed, PLAYERS),
                    templates,
                    BLOCK_YIELDS,
                    BLOCK_CLASSES,
                    EconomyRules.DEFAULTS);
            MapManifest manifest = map.manifest();
            int minY = manifest.minY();
            int maxY = minY + manifest.height() - 1;
            double floorY = minY + manifest.startSlots().getFirst().y();
            harness = SimHarness.builder()
                    .templates(templates)
                    .size(manifest.sizeX(), manifest.sizeZ())
                    .yBand(minY, maxY, floorY)
                    .seed(seed)
                    .factions(PLAYERS)
                    .rules(MatchRules.DEFAULTS
                            .withEconomy(EconomyRules.DEFAULTS)
                            .withPlay(FOGGED))
                    .starts(manifest.startSlots())
                    .build();
            publishTerrain(harness, map);
            harness.step();
            if (harness.queries().nodes().isEmpty()) {
                throw new IllegalStateException("no resource nodes discovered for " + script.id() + " seed " + seed);
            }

            Scenario.Slot slot =
                    new Scenario.Slot(ScenarioSetup.AI + Levels.PROFILE, Map.of(), List.of(), CivId.DEFAULT, true);
            Scenario scenario = new Scenario(manifest.id(), PlayRules.Victory.CONQUEST.id(), List.of(slot, slot));
            List<Command> setupCommands = new ArrayList<>(ScenarioSetup.commands(
                    scenario, manifest.startSlots(), templates, profile -> normalScript, List.of(), r -> r));
            setupCommands.addAll(ScenarioSetup.herds(scenario, manifest.herds(), templates));
            for (MapObject node : manifest.population().nodes()) {
                UnitTemplate template = templates.byId(node.template());
                if (template == null) {
                    throw new IllegalStateException("missing deposit template " + node.template());
                }
                Blueprint blueprint = templates.blueprint(template.netIndex());
                if (blueprint == null) {
                    throw new IllegalStateException("missing deposit blueprint " + node.template());
                }
                Footprint probe = Footprint.of(blueprint, 0, 0, 0);
                setupCommands.add(
                        new SpawnDeposit(node.template(), node.x() - probe.spanX() / 2, node.z() - probe.spanZ() / 2));
            }
            if (extraWoodPerSlot > 0) {
                for (int slotIndex = 0; slotIndex < PLAYERS; slotIndex++) {
                    setupCommands.add(new Grant(new FactionSlot(slotIndex), "wood", extraWoodPerSlot));
                }
            }
            for (Command command : setupCommands) {
                harness.submit(PlayerSlot.ADMIN, command);
            }

            if (harness.tick() < limit) {
                TickOutputs setupOut = harness.step();
                for (OutputEvent event : setupOut.events()) {
                    if (event instanceof CommandResult result
                            && result.issuer().isAdmin()
                            && result.outcome() != CommandOutcome.ACCEPTED) {
                        failure = "setup command rejected: " + result;
                        break;
                    }
                    if (event instanceof MatchEnded matchEnded) {
                        winner = matchEnded.winner();
                        ended = true;
                    }
                }
                if (failure.isEmpty()) {
                    for (int faction = 0; faction < PLAYERS; faction++) {
                        if (!harness.queries().computerControlled(new FactionSlot(faction))) {
                            failure = "faction " + faction + " is not computer-controlled after setup";
                            break;
                        }
                    }
                }
                if (observer != null && failure.isEmpty()) {
                    observer.afterTick(harness, setupOut, ended || harness.tick() >= limit);
                }
            }

            while (failure.isEmpty() && harness.tick() < limit && !ended) {
                TickOutputs out = harness.step();
                for (OutputEvent event : out.events()) {
                    switch (event) {
                        case CommandResult result
                        when !result.issuer().isAdmin() -> {
                            int issuer = result.issuer().value();
                            if (issuer >= 0 && issuer < PLAYERS) {
                                commands[issuer]++;
                            }
                        }
                        case MatchEnded matchEnded -> {
                            winner = matchEnded.winner();
                            ended = true;
                        }
                        default -> {}
                    }
                }
                if (observer != null) {
                    observer.afterTick(harness, out, ended || harness.tick() >= limit);
                }
            }
        } catch (RuntimeException | AssertionError e) {
            long atTick = harness == null ? 0 : harness.tick();
            failure = "exception at tick " + atTick + ": " + e;
            winner = -1;
        }
        long ticks = harness == null ? 0 : harness.tick();
        long stateHash = harness == null ? 0 : harness.stateHash();
        if (!failure.isEmpty() && reportDir != null && harness != null) {
            JournalFiles.write(
                    reportDir.resolve(script.id() + "-seed-" + seed + JournalFiles.EXTENSION),
                    new JournalExport(harness.core().journal(), ticks, stateHash));
        }
        long wallMillis = (System.nanoTime() - started) / 1_000_000;
        Row row = new Row(
                script.id(), seed, winner, ticks, stateHash, List.of(commands[0], commands[1]), wallMillis, failure);
        return new PlayedMatch(row, ended);
    }

    /** Builds every initial {@link TerrainPage} directly from {@code map} with palette classes and resource yields. */
    static void publishTerrain(SimHarness harness, GeneratedMap map) {
        MapManifest manifest = map.manifest();
        short[] classesByIndex = new short[manifest.palette().size()];
        List<Material> legend = new ArrayList<>();
        int[] materialByIndex = new int[classesByIndex.length];
        Arrays.fill(materialByIndex, -1);
        for (int i = 0; i < classesByIndex.length; i++) {
            String state = manifest.palette().get(i);
            int properties = state.indexOf('[');
            String block = properties < 0 ? state : state.substring(0, properties);
            Short blockClass = BLOCK_CLASSES.get(block);
            if (blockClass == null) {
                throw new IllegalArgumentException("missing navigation class for " + state);
            }
            classesByIndex[i] = blockClass;
            Material material = BLOCK_YIELDS.get(block);
            if (material != null) {
                int entry = legend.indexOf(material);
                if (entry < 0) {
                    entry = legend.size();
                    legend.add(material);
                }
                materialByIndex[i] = entry;
            }
        }
        int pagesX = manifest.sizeX() / VoxelSlice.SIDE;
        int pagesZ = manifest.sizeZ() / VoxelSlice.SIDE;
        int height = manifest.height();
        int pageVolume = VoxelSlice.SIDE * VoxelSlice.SIDE * height;
        int[] materialVoxels = new int[pageVolume];
        int[] materialEntries = new int[pageVolume];
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        for (int pz = 0; pz < pagesZ; pz++) {
            for (int px = 0; px < pagesX; px++) {
                short[] classes = new short[pageVolume];
                int count = 0;
                for (int x = 0; x < VoxelSlice.SIDE; x++) {
                    for (int z = 0; z < VoxelSlice.SIDE; z++) {
                        int localX = px * VoxelSlice.SIDE + x;
                        int localZ = pz * VoxelSlice.SIDE + z;
                        for (int y = 0; y < height; y++) {
                            int index = map.indexAt(localX, y, localZ);
                            int voxel = VoxelSlice.index(x, y, z, height);
                            classes[voxel] = classesByIndex[index];
                            int entry = materialByIndex[index];
                            if (entry >= 0) {
                                materialVoxels[count] = voxel;
                                materialEntries[count++] = entry;
                            }
                        }
                    }
                }
                SliceMaterials materials = count == 0
                        ? SliceMaterials.none()
                        : new SliceMaterials(
                                legend, Arrays.copyOf(materialVoxels, count), Arrays.copyOf(materialEntries, count));
                VoxelSlice slice = new VoxelSlice(height, classes, materials);
                harness.publish(TerrainPage.build(new PageCoord(px, pz), slice, builder));
            }
        }
    }

    /** Plays {@code seedsPerScript} consecutive seeds beginning at {@code seedStart} for each selected script. */
    static List<PlayedMatch> playAll(
            List<Script> scripts,
            int seedStart,
            int seedsPerScript,
            long limit,
            int threads,
            TemplateSet templates,
            String normalScript,
            @Nullable Path reportDir)
            throws Exception {
        if (seedStart < 0) {
            throw new IllegalArgumentException("seedStart must be nonnegative: " + seedStart);
        }
        if (seedsPerScript <= 0) {
            throw new IllegalArgumentException("seedsPerScript must be positive: " + seedsPerScript);
        }
        if (threads <= 0) {
            throw new IllegalArgumentException("threads must be positive: " + threads);
        }
        if (reportDir != null) {
            Files.createDirectories(reportDir);
        }
        List<Callable<PlayedMatch>> jobs = new ArrayList<>(scripts.size() * seedsPerScript);
        for (Script script : scripts) {
            for (int i = 0; i < seedsPerScript; i++) {
                long seed = (long) seedStart + i;
                jobs.add(() -> playMatch(script, seed, limit, templates, normalScript, reportDir, 0, null));
            }
        }
        return inParallel(jobs, threads);
    }

    private static List<PlayedMatch> inParallel(List<Callable<PlayedMatch>> jobs, int threads) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<PlayedMatch>> futures = new ArrayList<>(jobs.size());
            AtomicInteger done = new AtomicInteger();
            int total = jobs.size();
            for (Callable<PlayedMatch> job : jobs) {
                futures.add(pool.submit(() -> {
                    PlayedMatch result = job.call();
                    int finished = done.incrementAndGet();
                    if (finished % 25 == 0 || finished == total) {
                        System.out.println("mapBiasMatrix: " + finished + " of " + total + " matches played");
                    }
                    return result;
                }));
            }
            List<PlayedMatch> results = new ArrayList<>(jobs.size());
            for (Future<PlayedMatch> future : futures) {
                results.add(future.get());
            }
            return List.copyOf(results);
        } finally {
            pool.shutdownNow();
        }
    }

    static List<Row> of(List<Row> rows, Script script) {
        return rows.stream().filter(r -> r.script().equals(script.id())).toList();
    }

    /** Computes the per-script tally and MAP-04 AC#2 pass/fail flag. */
    static ScriptTally tally(Script script, List<Row> rows) {
        int start0 = 0;
        int start1 = 0;
        int draws = 0;
        int errors = 0;
        List<Long> ticks = new ArrayList<>(rows.size());
        for (Row row : rows) {
            ticks.add(row.ticks());
            if (row.failed()) {
                errors++;
            } else if (row.winnerSlot() == 0) {
                start0++;
            } else if (row.winnerSlot() == 1) {
                start1++;
            } else {
                draws++;
            }
        }
        int maxSide = Math.max(start0, start1);
        boolean passed = errors == 0 && start0 < BIAS_LIMIT_EXCLUSIVE && start1 < BIAS_LIMIT_EXCLUSIVE;
        long longest = ticks.isEmpty() ? 0 : Collections.max(ticks);
        return new ScriptTally(
                script.id(), rows.size(), start0, start1, draws, errors, maxSide, median(ticks), longest, passed);
    }

    /**
     * Evaluates MAP-04 AC#2 over {@code rows}: zero match errors and neither start reaching 121 wins on any script.
     */
    static List<String> judge(List<Script> scripts, List<Row> rows) {
        List<String> failures = new ArrayList<>();
        for (Row row : rows) {
            if (row.failed()) {
                failures.add(row.script() + " seed " + row.seed() + ": " + row.failure());
            }
        }
        for (Script script : scripts) {
            ScriptTally t = tally(script, of(rows, script));
            if (t.start0Wins() >= BIAS_LIMIT_EXCLUSIVE) {
                failures.add(String.format(
                        Locale.ROOT,
                        "%s: start 0 won %d of %d seeds (MAP-04: must be below %d)",
                        script.id(),
                        t.start0Wins(),
                        t.seeds(),
                        BIAS_LIMIT_EXCLUSIVE));
            }
            if (t.start1Wins() >= BIAS_LIMIT_EXCLUSIVE) {
                failures.add(String.format(
                        Locale.ROOT,
                        "%s: start 1 won %d of %d seeds (MAP-04: must be below %d)",
                        script.id(),
                        t.start1Wins(),
                        t.seeds(),
                        BIAS_LIMIT_EXCLUSIVE));
            }
        }
        return List.copyOf(failures);
    }

    static String clock(long ticks) {
        long seconds = ticks / 20;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    static long median(List<Long> values) {
        if (values.isEmpty()) {
            return 0;
        }
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return sorted.get(sorted.size() / 2);
    }

    static String markdown(Summary summary) {
        StringBuilder md = new StringBuilder("# MAP-04: seeded map AI-vs-AI bias matrix\n\n");
        md.append(String.format(
                Locale.ROOT,
                "Size %d, %d players, fog on, conquest, symmetric `ai:skirmish` normal, limit %s; "
                        + "fixed seeds `0..%d`; criterion: `errors == 0` and each start `< %d` wins.%n%n",
                summary.size(),
                summary.players(),
                clock(summary.limitTicks()),
                summary.seedsPerScript() - 1,
                BIAS_LIMIT_EXCLUSIVE));
        md.append("| Script | Seeds | Start 0 wins | Start 1 wins | Draws | Errors");
        md.append(" | Max side wins | Median | Longest | Verdict |\n");
        md.append("|---|---|---|---|---|---|---|---|---|---|\n");
        for (ScriptTally t : summary.scripts()) {
            md.append(String.format(
                    Locale.ROOT,
                    "| %s | %d | %d | %d | %d | %d | %d | %s | %s | %s |%n",
                    t.script(),
                    t.seeds(),
                    t.start0Wins(),
                    t.start1Wins(),
                    t.draws(),
                    t.errors(),
                    t.maxSideWins(),
                    clock(t.medianTicks()),
                    clock(t.longestTicks()),
                    t.passed() ? "PASS" : "FAIL"));
        }
        md.append("\n## Failures\n\n");
        if (summary.failures().isEmpty()) {
            md.append("none\n");
        } else {
            for (String failure : summary.failures()) {
                md.append("- ").append(failure).append('\n');
            }
        }
        return md.toString();
    }

    static Summary writeReports(Path dir, List<Script> scripts, List<Row> rows, int seedsPerScript, long limitTicks)
            throws IOException {
        Files.createDirectories(dir);
        List<ScriptTally> tallies =
                scripts.stream().map(s -> tally(s, of(rows, s))).toList();
        List<String> failures = judge(scripts, rows);
        Summary summary = new Summary(
                seedsPerScript, SIZE, PLAYERS, limitTicks, BIAS_LIMIT_EXCLUSIVE - 1, tallies, failures, rows);
        String json = new GsonBuilder().setPrettyPrinting().create().toJson(summary);
        Files.writeString(dir.resolve("summary.json"), json);
        Files.writeString(dir.resolve("summary.md"), markdown(summary));
        return summary;
    }

    static void writeShard(
            Path dir, Script script, int seedStart, int seedCount, String sourceSha, List<PlayedMatch> rows)
            throws IOException {
        ShardReport report = new ShardReport(
                1,
                script.id(),
                seedStart,
                seedCount,
                MapGeneratorVersion.CURRENT,
                sourceSha,
                SIZE,
                PLAYERS,
                LIMIT,
                rows);
        String json = new GsonBuilder().setPrettyPrinting().create().toJson(report);
        Files.writeString(dir.resolve("shard.json"), json);
    }

    /**
     * Arguments: {@code reportDir}, {@code seedsPerScript} (200), {@code scriptsCsv} (all four scripts),
     * {@code threads} (available processors), {@code limitMinutes} (60), optional {@code seedStart} and
     * {@code sourceSha}. Setting {@code seedStart} selects one shard of a single script at the fixed match limit.
     */
    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args.length > 0 ? args[0] : "build/reports/map-bias-matrix");
        int seeds = args.length > 1 ? Integer.parseInt(args[1]) : SEEDS;
        List<Script> scripts = parseScripts(args.length > 2 ? args[2] : "");
        int threads = args.length > 3
                ? Integer.parseInt(args[3])
                : Runtime.getRuntime().availableProcessors();
        long limitMinutes = args.length > 4 ? Long.parseLong(args[4]) : LIMIT / 1_200L;
        long limit = limitMinutes * 1_200L;
        boolean shard = args.length > 5;
        int seedStart = shard ? Integer.parseInt(args[5]) : 0;
        String sourceSha = args.length > 6 ? args[6] : "";
        if (shard
                && (scripts.size() != 1
                        || seedStart < 0
                        || seeds <= 0
                        || (long) seedStart + seeds > SEEDS
                        || limitMinutes != LIMIT / 1_200L
                        || !sourceSha.matches("[0-9a-f]{40}"))) {
            throw new IllegalArgumentException(
                    "a shard requires one script, a seed range within 0..199, the fixed tick limit, and a source SHA");
        }
        TemplateSet templates = TemplateSet.builtin();
        String normalScript = normalSkirmishScript();
        long started = System.nanoTime();
        List<PlayedMatch> matches = playAll(scripts, seedStart, seeds, limit, threads, templates, normalScript, dir);
        double minutes = (System.nanoTime() - started) / 6e10;
        System.out.printf(
                Locale.ROOT,
                "%d matches in %.1f minutes of wall time on %d threads%n",
                matches.size(),
                minutes,
                threads);
        if (shard) {
            writeShard(dir, scripts.getFirst(), seedStart, seeds, sourceSha, matches);
            System.out.println("mapBiasMatrix: shard written for aggregation; " + dir.resolve("shard.json"));
            if (matches.stream().map(PlayedMatch::row).anyMatch(Row::failed)) {
                System.exit(1);
            }
            return;
        }
        Summary summary = writeReports(
                dir, scripts, matches.stream().map(PlayedMatch::row).toList(), seeds, limit);
        System.out.println(markdown(summary));
        for (String failure : summary.failures()) {
            System.out.println("FAILED " + failure);
        }
        if (!summary.failures().isEmpty()) {
            System.exit(1);
        }
        System.out.println("mapBiasMatrix: every script passed; " + dir.resolve("summary.md"));
    }
}
