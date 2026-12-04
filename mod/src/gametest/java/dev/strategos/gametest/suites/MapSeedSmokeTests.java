package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.TerrainHash;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.map.GeneratedMap;
import dev.strategos.core.sim.map.MapGenerationRequest;
import dev.strategos.core.sim.map.MapGenerationRequest.Script;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.testkit.SimHarness;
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
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * MAP-04 AC#3: 20-seed L3 smoke tests per seeded map script, in {@code runGameTestSlow}. Each test validates all 20
 * fixed seeds ({@code 0..19}) through {@link GeneratedMapPackage} against the server's live block-class, material,
 * template and economy tables, then imports and boots seed 0 into a {@link MatchLifecycle#RUNNING} match through
 * {@link dev.strategos.mod.server.match.MapImporter} and {@link dev.strategos.mod.server.match.MatchRegistry}.
 */
public final class MapSeedSmokeTests {
    private static final Logger LOG = LoggerFactory.getLogger(MapSeedSmokeTests.class);
    private static final int SEEDS = 20;
    private static final int SIZE = 256;
    private static final int PLAYERS = 2;
    private static final int FAR = 2_048;
    private static final int MAINLAND_LANE = 30;
    private static final int RIVER_LANE = 31;
    private static final int HIGHLANDS_LANE = 32;
    private static final int FOREST_LANE = 33;

    private MapSeedSmokeTests() {}

    @StrategosTest(batch = "map_seed_mainland", solo = true, timeoutTicks = 40_000)
    public static void mainlandTwentySeedSmoke(GameTestHelper h) {
        verifyScript(h, Script.MAINLAND, MAINLAND_LANE);
    }

    @StrategosTest(batch = "map_seed_river", solo = true, timeoutTicks = 40_000)
    public static void riverTwentySeedSmoke(GameTestHelper h) {
        verifyScript(h, Script.RIVER, RIVER_LANE);
    }

    @StrategosTest(batch = "map_seed_highlands", solo = true, timeoutTicks = 40_000)
    public static void highlandsTwentySeedSmoke(GameTestHelper h) {
        verifyScript(h, Script.HIGHLANDS, HIGHLANDS_LANE);
    }

    @StrategosTest(batch = "map_seed_forest", solo = true, timeoutTicks = 40_000)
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
        MapPackage representative = generateAndVerify(script, 0L, templates, blockClasses, materials, economy, hashes);
        for (long seed = 1; seed < SEEDS; seed++) {
            generateAndVerify(script, seed, templates, blockClasses, materials, economy, hashes);
        }
        check(
                hashes.size() == SEEDS,
                script.id() + ": expected " + SEEDS + " distinct terrain hashes, got " + hashes.size());

        MapManifest manifest = representative.manifest();
        BlockPos corner = h.absolutePos(BlockPos.ZERO);
        BlockPos origin = new BlockPos(corner.getX() + lane * FAR, corner.getY(), corner.getZ());
        MatchSpace space = new MatchSpace(
                h.getLevel().dimension(),
                origin,
                manifest.sizeX(),
                manifest.sizeZ(),
                origin.getY(),
                origin.getY() + manifest.height() - 1);
        ResourceLocation mapId =
                Objects.requireNonNull(ResourceLocation.tryParse(manifest.id()), "invalid map id " + manifest.id());
        MatchOptions options = MatchFixture.options(SimHarness.DEFAULT_SEED, h)
                .withMap(mapId, origin.getY() + manifest.startSlots().getFirst().y());
        MatchRuntime rt = server.matches().create(h.getLevel(), space, options, representative);
        h.startSequence()
                .thenWaitUntil(() -> check(rt.lifecycle() != MatchLifecycle.PREPARING, "importing " + script.id()))
                .thenExecute(() -> {
                    check(
                            rt.lifecycle() == MatchLifecycle.RUNNING,
                            script.id() + " match is " + rt.lifecycle() + ": " + rt.faultMessage());
                    check(
                            manifest.terrainHash().equals(rt.importedHash()),
                            script.id() + " imported " + rt.importedHash() + ", manifest " + manifest.terrainHash());
                    MatchCore matchCore = core(rt);
                    check(
                            matchCore.queries().config().starts().equals(manifest.startSlots()),
                            script.id() + " start slots differ from manifest");
                    List<NodeView> nodes = matchCore.queries().nodes();
                    long deposits = nodes.stream()
                            .filter(node -> node.kind() == MaterialKind.DEPOSIT)
                            .count();
                    int expectedDeposits = manifest.population().nodes().size();
                    check(
                            deposits == expectedDeposits,
                            script.id() + " spawned " + deposits + " deposits, expected " + expectedDeposits);
                    check(
                            nodes.stream().anyMatch(node -> node.kind() == MaterialKind.LOG),
                            script.id() + " discovered no timber nodes after import");
                    check(
                            nodes.stream().anyMatch(node -> node.kind() == MaterialKind.FORAGE),
                            script.id() + " discovered no forage nodes after import");
                    LOG.info(
                            "MAP-04 L3 smoke: {} validated {} seeds and imported seed 0 in {} ms",
                            script.id(),
                            SEEDS,
                            rt.importMillis());
                })
                .thenSucceed();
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
        hashes.add(pkg.manifest().terrainHash());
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
                    check(index < manifest.palette().size(), label + ": unlisted palette state " + block.state());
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
