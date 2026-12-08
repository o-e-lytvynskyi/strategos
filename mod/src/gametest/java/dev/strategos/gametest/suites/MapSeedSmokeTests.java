package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.TerrainHash;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.map.GeneratedMap;
import dev.strategos.core.sim.map.MapGenerationRequest;
import dev.strategos.core.sim.map.MapGenerationRequest.Script;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.gametest.LightBarrier;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.content.GeneratedMapPackage;
import dev.strategos.mod.server.content.MapPackage;
import dev.strategos.mod.server.content.MapTile;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.world.BlockClassTable;
import dev.strategos.mod.server.world.MaterialTable;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * MAP-04 AC#3: 20-seed L3 smoke tests per seeded map script, in {@code runGameTestSlow}. Each test validates all 20
 * fixed seeds ({@code 0..19}) through {@link GeneratedMapPackage} against the server's live block-class, material,
 * template and economy tables, then imports and boots each seed into a {@link MatchLifecycle#RUNNING} match through
 * {@link dev.strategos.mod.server.match.MapImporter} and {@link dev.strategos.mod.server.match.MatchRegistry}.
 */
public final class MapSeedSmokeTests {
    private static final Logger LOG = LoggerFactory.getLogger(MapSeedSmokeTests.class);
    private static final int SEEDS = 20;
    private static final int SIZE = 256;
    private static final int PLAYERS = 2;
    private static final int SEED_TIMEOUT_TICKS = 40_000;
    private static final int SCRIPT_TIMEOUT_TICKS = SEEDS * (SEED_TIMEOUT_TICKS + 2);
    private static final int STRIDE = SIZE + 64; // fresh columns: packages omit air, and import does not clear it
    private static final int FAR = 2_048;
    private static final int MAINLAND_LANE = 30;
    private static final int RIVER_LANE = 31;
    private static final int HIGHLANDS_LANE = 32;
    private static final int FOREST_LANE = 33;

    private MapSeedSmokeTests() {}

    @StrategosTest(batch = "map_seed_mainland", solo = true, timeoutTicks = SCRIPT_TIMEOUT_TICKS)
    public static void mainlandTwentySeedSmoke(GameTestHelper h) {
        verifyScript(h, Script.MAINLAND, MAINLAND_LANE);
    }

    @StrategosTest(batch = "map_seed_river", solo = true, timeoutTicks = SCRIPT_TIMEOUT_TICKS)
    public static void riverTwentySeedSmoke(GameTestHelper h) {
        verifyScript(h, Script.RIVER, RIVER_LANE);
    }

    @StrategosTest(batch = "map_seed_highlands", solo = true, timeoutTicks = SCRIPT_TIMEOUT_TICKS)
    public static void highlandsTwentySeedSmoke(GameTestHelper h) {
        verifyScript(h, Script.HIGHLANDS, HIGHLANDS_LANE);
    }

    @StrategosTest(batch = "map_seed_forest", solo = true, timeoutTicks = SCRIPT_TIMEOUT_TICKS)
    public static void forestTwentySeedSmoke(GameTestHelper h) {
        verifyScript(h, Script.FOREST, FOREST_LANE);
    }

    private static void verifyScript(GameTestHelper h, Script script, int lane) {
        StrategosServer server = StrategosServer.get();
        TemplateSet templates = server.templates().set();
        BlockClassTable blockClasses = server.blockClasses();
        MaterialTable materials = server.materials();
        EconomyRules economy = server.economy();

        Set<String> hashes = new HashSet<>();
        BlockPos corner = h.absolutePos(BlockPos.ZERO).offset(lane * FAR, 0, 0);
        var state = new Object() {
            @Nullable MatchRuntime match;

            @Nullable MapManifest manifest;

            @Nullable StartupSnapshot startup;

            @Nullable LightBarrier light;

            int activeSeed = -1;
        };
        var sequence = h.startSequence();
        for (int seed = 0; seed < SEEDS; seed++) {
            int currentSeed = seed;
            String label = script.id() + " seed " + seed;
            sequence.thenExecute(() -> {
                MapPackage map =
                        generateAndVerify(script, currentSeed, templates, blockClasses, materials, economy, hashes);
                MapManifest manifest = map.manifest();
                BlockPos origin = corner.offset(0, 0, currentSeed * STRIDE);
                MatchSpace space = new MatchSpace(
                        h.getLevel().dimension(),
                        origin,
                        manifest.sizeX(),
                        manifest.sizeZ(),
                        origin.getY(),
                        origin.getY() + manifest.height() - 1);
                ResourceLocation mapId = Objects.requireNonNull(
                        ResourceLocation.tryParse(manifest.id()), "invalid map id " + manifest.id());
                MatchOptions options = MatchFixture.options(SimHarness.DEFAULT_SEED, h)
                        .withMap(
                                mapId,
                                origin.getY() + manifest.startSlots().getFirst().y());
                MatchRuntime rt = server.matches().create(h.getLevel(), space, options, map);
                state.match = rt;
                state.manifest = manifest;
                state.activeSeed = currentSeed;
                rt.addListener(out -> {
                    if (state.startup == null && rt.lifecycle() == MatchLifecycle.PREPARING) {
                        state.startup = StartupSnapshot.of(core(rt).snapshot());
                    }
                });
                h.runAfterDelay(SEED_TIMEOUT_TICKS, () -> {
                    if (state.activeSeed == currentSeed) {
                        MatchRuntime timedOut = Objects.requireNonNull(state.match);
                        LightBarrier light = state.light;
                        server.matches().dispose(timedOut.id());
                        throw new GameTestAssertException(label + ": "
                                + (timedOut.lifecycle() == MatchLifecycle.PREPARING
                                        ? "match did not finish preparation"
                                        : "light did not settle, " + (light == null ? "?" : light.waiting())
                                                + " chunks wait")
                                + " after " + SEED_TIMEOUT_TICKS + " ticks");
                    }
                });
            });
            sequence.thenWaitUntil(() -> check(
                    Objects.requireNonNull(state.match).lifecycle() != MatchLifecycle.PREPARING, "importing " + label));
            // twenty imports back to back leave millions of light tasks queued unless each one's light runs first
            sequence.thenExecute(() -> state.light = LightBarrier.of(
                    h.getLevel(), Objects.requireNonNull(state.match).space()));
            sequence.thenWaitUntil(() -> {
                LightBarrier light = Objects.requireNonNull(state.light);
                check(light.done(), "lighting " + label + ": " + light.waiting() + " chunks wait");
            });
            sequence.thenExecute(() -> {
                MatchRuntime rt = Objects.requireNonNull(state.match);
                try {
                    verifyRunning(label, rt, Objects.requireNonNull(state.manifest), state.startup);
                    LOG.info("MAP-04 L3 smoke: {} imported and ran in {} ms", label, rt.importMillis());
                } finally {
                    server.matches().dispose(rt.id());
                    state.match = null;
                    state.manifest = null;
                    state.startup = null;
                    state.light = null;
                    state.activeSeed = -1;
                }
            });
        }
        sequence.thenExecute(() -> LOG.info("MAP-04 L3 smoke: {} imported and ran all {} seeds", script.id(), SEEDS))
                .thenSucceed();
    }

    private static void verifyRunning(
            String label, MatchRuntime rt, MapManifest manifest, @Nullable StartupSnapshot startup) {
        check(
                rt.lifecycle() == MatchLifecycle.RUNNING,
                label + " match is " + rt.lifecycle() + ": " + rt.faultMessage());
        check(
                manifest.terrainHash().equals(rt.importedHash()),
                label + " imported " + rt.importedHash() + ", manifest " + manifest.terrainHash());
        var match = core(rt).queries();
        check(match.config().starts().equals(manifest.startSlots()), label + " start slots differ from manifest");
        List<NodeView> nodes = match.nodes();
        int expectedDeposits = manifest.population().nodes().size();
        long deposits = nodes.stream()
                .filter(node -> node.kind() == MaterialKind.DEPOSIT)
                .count();
        check(deposits == expectedDeposits, label + " spawned " + deposits + " deposits, expected " + expectedDeposits);
        check(nodes.stream().anyMatch(node -> node.kind() == MaterialKind.LOG), label + " discovered no timber nodes");
        check(
                nodes.stream().anyMatch(node -> node.kind() == MaterialKind.FORAGE),
                label + " discovered no forage nodes");
        check(startup != null, label + " did not produce a PREPARING snapshot");
        StartupSnapshot snapshot = Objects.requireNonNull(startup);
        SurfaceGrid grid = match.surfaces();
        check(
                snapshot.tick() == 1
                        && snapshot.pendingCommands() == 0
                        && snapshot.pages() == grid.pagesX() * grid.pagesZ()
                        && snapshot.deposits() == expectedDeposits,
                label + " has incomplete startup state: " + snapshot);
        verifyRoutes(label, grid, manifest.startSlots());
    }

    private static void verifyRoutes(String label, SurfaceGrid grid, List<StartSlot> starts) {
        int first = startNode(grid, starts.get(0));
        int second = startNode(grid, starts.get(1));
        check(first >= 0 && second >= 0, label + ": a declared start is missing a walkable surface");
        check(
                grid.reachableFrom(first).get(grid.component(second))
                        && grid.reachableFrom(second).get(grid.component(first)),
                label + ": the imported starts cannot reach each other");
    }

    private static int startNode(SurfaceGrid grid, StartSlot start) {
        for (int layer = 0; layer < grid.count(start.x(), start.z()); layer++) {
            int surface = grid.surface(start.x(), start.z(), layer);
            if (Surface.passable(surface) && Surface.floor(surface) == start.y() * 16) {
                return grid.node(start.x(), start.z(), layer);
            }
        }
        return -1;
    }

    private record StartupSnapshot(long tick, int pendingCommands, int pages, long deposits) {
        static StartupSnapshot of(MatchSnapshot snapshot) {
            long deposits = snapshot.nodes().stream()
                    .filter(node -> node.kind() == MaterialKind.DEPOSIT.code())
                    .count();
            return new StartupSnapshot(
                    snapshot.tick(),
                    snapshot.pendingCommands().size(),
                    snapshot.pages().size(),
                    deposits);
        }
    }

    private static MapPackage generateAndVerify(
            Script script,
            long seed,
            TemplateSet templates,
            BlockClassTable blockClasses,
            MaterialTable materials,
            EconomyRules economy,
            Set<String> hashes) {
        GeneratedMap generated = GeneratedMapPackage.generate(
                new MapGenerationRequest(script, SIZE, seed, PLAYERS), templates, blockClasses, materials, economy);
        MapPackage pkg = GeneratedMapPackage.create(generated);
        verifyPackage(script, seed, generated, pkg);
        check(hashes.add(pkg.manifest().terrainHash()), script.id() + " seed " + seed + " repeated a terrain hash");
        return pkg;
    }

    private static void verifyPackage(Script script, long seed, GeneratedMap generated, MapPackage pkg) {
        MapManifest manifest = pkg.manifest();
        String label = script.id() + " seed " + seed;
        check(manifest.equals(generated.manifest()), label + ": package manifest differs from generated manifest");
        check(
                manifest.id().equals("strategos:generated/" + script.id()),
                label + ": unexpected manifest id " + manifest.id());
        check(
                manifest.sizeX() == SIZE && manifest.sizeZ() == SIZE,
                label + ": unexpected size " + manifest.sizeX() + "x" + manifest.sizeZ());
        check(
                manifest.startSlots().size() == PLAYERS,
                label + ": expected " + PLAYERS + " starts, got "
                        + manifest.startSlots().size());
        check(
                manifest.population().nodes().size() == PLAYERS * 2,
                label + ": expected " + (PLAYERS * 2) + " deposits, got "
                        + manifest.population().nodes().size());

        int[] restored = new int[manifest.sizeX() * manifest.sizeZ() * manifest.height()];
        int[] lowest = new int[manifest.sizeX() * manifest.sizeZ()];
        Arrays.fill(lowest, manifest.height());
        for (int j = 0; j < manifest.tilesZ(); j++) {
            for (int i = 0; i < manifest.tilesX(); i++) {
                for (MapTile.Placed block : pkg.tile(i, j)) {
                    int x = i * manifest.tileSize() + block.x();
                    int z = j * manifest.tileSize() + block.z();
                    int column = x * manifest.sizeZ() + z;
                    lowest[column] = Math.min(lowest[column], block.y());
                    int index = pkg.paletteIndex(block.state());
                    if (index >= manifest.palette().size()) {
                        throw new GameTestAssertException(label + ": unlisted palette state " + block.state());
                    }
                    restored[column * manifest.height() + block.y()] = index;
                }
            }
        }
        int base = pkg.paletteIndex(pkg.base());
        check(base < manifest.palette().size(), label + ": unlisted base state " + pkg.base());
        for (int column = 0; column < lowest.length; column++) {
            if (lowest[column] < manifest.height()) {
                Arrays.fill(restored, column * manifest.height(), column * manifest.height() + lowest[column], base);
            }
        }
        String hash = TerrainHash.of(
                manifest.sizeX(),
                manifest.sizeZ(),
                manifest.height(),
                (x, y, z) -> restored[(x * manifest.sizeZ() + z) * manifest.height() + y]);
        check(
                manifest.terrainHash().equals(hash),
                label + ": package hash " + hash + " differs from manifest " + manifest.terrainHash());
    }
}
