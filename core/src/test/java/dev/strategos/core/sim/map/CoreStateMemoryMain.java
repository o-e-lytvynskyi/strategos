package dev.strategos.core.sim.map;

import com.google.gson.GsonBuilder;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.diag.MatchLog;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.PageRef;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.map.MapGenerationRequest.Script;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.core.testkit.SimHarness;
import java.io.IOException;
import java.lang.instrument.Instrumentation;
import java.lang.management.ManagementFactory;
import java.lang.ref.Reference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.Buffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Budget G's core-heap census at fixed tick boundaries in a pure 384² seeded match. */
public final class CoreStateMemoryMain {
    // Use the binary byte convention of the navigation budget.
    private static final long LIMIT_BYTES = 64L << 20;
    private static final int SIZE = 384;
    private static final long SEED = 17;
    private static final int FACTIONS = 4;
    private static final int UNITS_PER_FACTION = 150;
    private static final int PAGES = (SIZE / VoxelSlice.SIDE) * (SIZE / VoxelSlice.SIDE);
    private static final int MAX_OBJECTS = 2_000_000;
    private static final String ROOT = "dev.strategos.core.sim.MatchCoreImpl";

    private record Census(long bytes, int objects, int classMirrors, long classMirrorBytes, int loggerEdges) {}

    private record Sample(
            String phase,
            long tick,
            long pathRequests,
            long pathsDecided,
            long routablePaths,
            long pathExpansions,
            long searchedJoins,
            Census census) {}

    private CoreStateMemoryMain() {}

    public static void main(String[] args) throws IOException, IllegalAccessException {
        Instrumentation sizing = CoreStateSizeAgent.instrumentation();
        Census oversized = checkCensus(sizing);
        SimHarness harness = fixture();
        require(harness.core().getClass().getName().equals(ROOT), "unexpected census root");

        List<Sample> samples = new ArrayList<>();
        samples.add(sample("cohort", harness, sizing));
        submitMoves(harness);
        long issued = harness.tick();
        for (int elapsed : new int[] {1, 8, 32, 96}) {
            harness.runTicks(Math.toIntExact(issued + elapsed - harness.tick()));
            samples.add(sample("movement+" + elapsed, harness, sizing));
        }
        int accepted = harness.events(CommandResult.class).stream()
                .filter(result -> result.kind().equals(CommandKinds.MOVE.id()))
                .mapToInt(CommandResult::accepted)
                .sum();
        require(accepted == FACTIONS * UNITS_PER_FACTION, "expected a move for each unit, accepted " + accepted);
        var paths = harness.queries().pathStats();
        require(paths.ok() + paths.partial() > 0, "no successful or partial routes during movement");
        require(paths.expansions() > 0, "no search expansions from completed path jobs during movement");

        long peak = samples.stream().mapToLong(s -> s.census().bytes()).max().orElseThrow();
        boolean passed = withinBudget(peak);
        Path report = Path.of(args[0]);
        Files.createDirectories(report.getParent());
        var data = Map.ofEntries(
                Map.entry("verdict", passed ? "PASS" : "FAIL"),
                Map.entry("limitBytes", LIMIT_BYTES),
                Map.entry("maxSampleBytes", peak),
                Map.entry("root", ROOT),
                Map.entry(
                        "boundary",
                        "Distinct heap objects reached through nonstatic fields and reference-array entries. "
                                + "Includes backing capacity and shared objects once per sample. "
                                + "Harness, Minecraft bodies and measurement objects are outside the root."),
                Map.entry(
                        "exclusions",
                        List.of(
                                "MatchLog.log: process-wide SLF4J backend",
                                "Class: shallow heap mirror counted; no traversal into JVM class metadata",
                                "Static fields, native memory, transient allocations between sample ticks")),
                Map.entry("method", "JVM-specific Instrumentation.getObjectSize heap estimate"),
                Map.entry("javaVersion", Runtime.version().toString()),
                Map.entry("vm", System.getProperty("java.vm.name")),
                Map.entry("vmArgs", ManagementFactory.getRuntimeMXBean().getInputArguments()),
                Map.entry("map", Map.of("script", Script.MAINLAND.id(), "seed", SEED, "sizeX", SIZE, "sizeZ", SIZE)),
                Map.entry("publishedPages", PAGES),
                Map.entry("factions", FACTIONS),
                Map.entry("unitsPerFaction", UNITS_PER_FACTION),
                Map.entry("units", FACTIONS * UNITS_PER_FACTION),
                Map.entry("negativeControl", Map.of("verdict", "FAIL", "census", oversized)),
                Map.entry("samples", samples));
        Files.writeString(report, new GsonBuilder().setPrettyPrinting().create().toJson(data) + "\n");
        System.out.printf(
                "M12 core state: %s, %d of %d bytes at peak sample%n", passed ? "PASS" : "FAIL", peak, LIMIT_BYTES);
        require(passed, "budget G exceeded; see " + report);
    }

    private static SimHarness fixture() {
        TemplateSet templates = TemplateSet.builtin();
        GeneratedMap map = SeededMaps.generate(
                new MapGenerationRequest(Script.MAINLAND, SIZE, SEED, FACTIONS),
                templates,
                MapBiasMatrix.BLOCK_YIELDS,
                MapBiasMatrix.BLOCK_CLASSES,
                EconomyRules.DEFAULTS);
        MapManifest manifest = map.manifest();
        require(manifest.sizeX() == SIZE && manifest.sizeZ() == SIZE, "unexpected map size");
        require(manifest.startSlots().size() == FACTIONS, "unexpected number of starts");
        int minY = manifest.minY();
        SimHarness harness = SimHarness.builder()
                .templates(templates)
                .size(SIZE, SIZE)
                .yBand(
                        minY,
                        minY + manifest.height() - 1,
                        minY + manifest.startSlots().getFirst().y())
                .seed(SEED)
                .factions(FACTIONS)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, false, false)))
                .starts(manifest.startSlots())
                .build();
        MapBiasMatrix.publishTerrain(harness, map);
        harness.step();
        List<PageRef> pages = harness.queries().pageRefs();
        require(pages.size() == PAGES && pages.stream().noneMatch(PageRef::pending), "missing published terrain pages");
        require(!harness.queries().nodes().isEmpty(), "terrain published without resource nodes");
        for (int slot = 0; slot < FACTIONS; slot++) {
            StartSlot start = manifest.startSlots().get(slot);
            harness.spawn(new FactionSlot(slot), new Vec2d(start.x() + 0.5, start.z() + 0.5), UNITS_PER_FACTION, 10);
        }
        return harness;
    }

    private static void submitMoves(SimHarness harness) {
        List<StartSlot> starts = harness.queries().config().starts();
        for (int slot = 0; slot < FACTIONS; slot++) {
            StartSlot start = starts.get(slot);
            int[] units = harness.queries().unitHandlesOf(new FactionSlot(slot));
            double center = SIZE / 2.0;
            Vec2d target = new Vec2d((start.x() + center) / 2, (start.z() + center) / 2);
            harness.submit(new PlayerSlot(slot), new Move(UnitSet.of(units), target, QueueMode.REPLACE, 0));
        }
    }

    private static Sample sample(String phase, SimHarness harness, Instrumentation sizing)
            throws IllegalAccessException {
        require(harness.queries().unitCount() == FACTIONS * UNITS_PER_FACTION, "unexpected unit count at " + phase);
        for (int slot = 0; slot < FACTIONS; slot++) {
            require(
                    harness.queries().unitHandlesOf(new FactionSlot(slot)).length == UNITS_PER_FACTION,
                    "unexpected unit count for slot " + slot + " at " + phase);
        }
        var paths = harness.queries().pathStats();
        return new Sample(
                phase,
                harness.tick(),
                paths.requests(),
                paths.decided(),
                paths.ok() + paths.partial(),
                paths.expansions(),
                paths.joins(),
                census(harness.core(), sizing));
    }

    private static Census checkCensus(Instrumentation sizing) throws IllegalAccessException {
        ArrayList<Object> list = new ArrayList<>(128);
        byte[] shared = new byte[129];
        Object[] cycle = {list, shared, shared};
        list.add(cycle);
        long expected = sizing.getObjectSize(list)
                + sizing.getObjectSize(new Object[128])
                + sizing.getObjectSize(cycle)
                + sizing.getObjectSize(shared);
        Census known = census(list, sizing);
        require(known.objects() == 4 && known.bytes() == expected, "cycle/shared/backing capacity control failed");
        require(withinBudget(LIMIT_BYTES), "budget must include its boundary");

        Census oversized = census(new byte[Math.toIntExact(LIMIT_BYTES) + 1], sizing);
        require(!withinBudget(oversized.bytes()), "oversized control passed budget G");
        return oversized;
    }

    private static Census census(Object root, Instrumentation sizing) throws IllegalAccessException {
        IdentityHashMap<Object, Boolean> seen = new IdentityHashMap<>();
        Map<Class<?>, List<Field>> fields = new IdentityHashMap<>();
        ArrayDeque<Object> pending = new ArrayDeque<>();
        enqueue(root, seen, pending);
        long bytes = 0;
        int classMirrors = 0;
        long classMirrorBytes = 0;
        int loggerEdges = 0;
        while (!pending.isEmpty()) {
            Object object = pending.removeLast();
            long size = sizing.getObjectSize(object);
            require(size > 0, "nonpositive shallow size");
            bytes = Math.addExact(bytes, size);
            if (object instanceof Class<?>) {
                classMirrors++;
                classMirrorBytes += size;
            } else if (object instanceof Object[] array) {
                for (Object element : array) {
                    enqueue(element, seen, pending);
                }
            } else if (!object.getClass().isArray()) {
                if (object instanceof Thread
                        || object instanceof ClassLoader
                        || object instanceof Reference<?>
                        || object instanceof Buffer) {
                    throw new IllegalStateException("unexpected host object in census: " + object.getClass());
                }
                for (Field field : fields.computeIfAbsent(object.getClass(), CoreStateMemoryMain::referenceFields)) {
                    Object value = field.get(object);
                    if (value != null) {
                        if (field.getDeclaringClass() == MatchLog.class
                                && field.getName().equals("log")) {
                            loggerEdges++;
                        } else {
                            enqueue(value, seen, pending);
                        }
                    }
                }
            }
        }
        return new Census(bytes, seen.size(), classMirrors, classMirrorBytes, loggerEdges);
    }

    private static void enqueue(
            @Nullable Object object, IdentityHashMap<Object, Boolean> seen, ArrayDeque<Object> pending) {
        if (object != null && seen.put(object, Boolean.TRUE) == null) {
            require(seen.size() <= MAX_OBJECTS, "census traversal limit exceeded");
            pending.add(object);
        }
    }

    private static List<Field> referenceFields(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        for (Class<?> owner = type; owner != null; owner = owner.getSuperclass()) {
            for (Field field : owner.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive()) {
                    require(field.trySetAccessible(), "cannot measure reference field " + field);
                    fields.add(field);
                }
            }
        }
        return fields;
    }

    private static boolean withinBudget(long bytes) {
        return bytes <= LIMIT_BYTES;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }
}
