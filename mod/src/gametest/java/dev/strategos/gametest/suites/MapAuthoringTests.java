package dev.strategos.gametest.suites;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.map.MapAuthoring;
import dev.strategos.core.sim.map.MapChecker;
import dev.strategos.core.sim.world.WritePriority;
import dev.strategos.core.sim.world.WriteSite;
import dev.strategos.gametest.GameTestTickets;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.server.content.MapPackage;
import dev.strategos.mod.server.content.MapPackageLoader;
import dev.strategos.mod.server.match.MapAuthoringValidator;
import dev.strategos.mod.server.match.MapExporter;
import dev.strategos.mod.server.match.MapImporter;
import dev.strategos.mod.server.match.MatchRefusedException;
import dev.strategos.mod.server.world.BlockClassTable;
import dev.strategos.mod.server.world.BlockWriter;
import dev.strategos.mod.server.world.MaterialTable;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * MAP-05 creative map authoring GameTests: real-world validation via {@link MapAuthoringValidator}, export/import
 * parity via {@link MapExporter} and {@link MapImporter}, and refusal of unreachable or resource-imbalanced arenas.
 */
public final class MapAuthoringTests {
    private static final int FAR = 2_048;
    private static final int VALID_LANE = 35;
    private static final int INVALID_LANE = 36;
    private static final TemplateId IRON_CACHE = new TemplateId("strategos:treasure/iron_cache");

    private MapAuthoringTests() {}

    /**
     * MAP-05 AC#1: a symmetric flat arena with 2 starts, symmetric quarry and iron mine deposits, and a treasure
     * validates cleanly, exports with starts/population/terrain hash, reloads identically, and imports block-for-block
     * into a second area with the same terrain hash.
     */
    @StrategosTest(batch = "map_authoring", solo = true, timeoutTicks = 20_000)
    public static void creativeAuthoredArenaValidatesExportsAndImportsIdentically(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        StrategosServer server = StrategosServer.get();
        BlockWriter writer = server.writer();
        int sizeX = 32;
        int height = 16;
        int sizeZ = 32;
        BlockPos corner = h.absolutePos(BlockPos.ZERO);
        BlockPos origin = new BlockPos(corner.getX() + VALID_LANE * FAR, corner.getY(), corner.getZ());
        BlockPos target = origin.offset(0, 0, 256);

        Set<ChunkPos> chunks = new LinkedHashSet<>();
        forcePadded(level, chunks, origin, sizeX, sizeZ);
        forcePadded(level, chunks, target, sizeX, sizeZ);

        WriteSite site = new WriteSite(0, 71);
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
        for (int x = 0; x < sizeX; x++) {
            for (int z = 0; z < sizeZ; z++) {
                writer.enqueue(level, site, WritePriority.IMPORT, origin.offset(x, 0, z), grass, 0);
            }
        }

        MapAuthoring draft = MapAuthoring.begin(MapAuthoring.Bounds.between(
                        origin.getX(),
                        origin.getY(),
                        origin.getZ(),
                        origin.getX() + sizeX - 1,
                        origin.getY() + height - 1,
                        origin.getZ() + sizeZ - 1))
                .markStart(origin.getX() + 4, origin.getY() + 1, origin.getZ() + 16, 90f)
                .markStart(origin.getX() + 27, origin.getY() + 1, origin.getZ() + 16, 270f)
                .markResource(MapPopulation.DEFAULT_QUARRY, origin.getX() + 6, origin.getY() + 1, origin.getZ() + 8)
                .markResource(MapPopulation.DEFAULT_QUARRY, origin.getX() + 25, origin.getY() + 1, origin.getZ() + 23)
                .markResource(MapPopulation.DEFAULT_IRON_MINE, origin.getX() + 6, origin.getY() + 1, origin.getZ() + 23)
                .markResource(MapPopulation.DEFAULT_IRON_MINE, origin.getX() + 25, origin.getY() + 1, origin.getZ() + 8)
                .markTreasure(IRON_CACHE, origin.getX() + 16, origin.getY() + 1, origin.getZ() + 16);

        ResourceLocation id = Ids.id("authoring/valid_" + Math.abs(origin.getX() % 10_000));
        var state = new Object() {
            @Nullable MapManifest exported;

            @Nullable MapImporter importer;
        };

        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(
                        allLoaded(level, chunks) && writer.pending(level) == 0, "preparing authored arena"))
                .thenExecute(() -> {
                    try {
                        TemplateSet templates = server.templates().set();
                        BlockClassTable classes = server.blockClasses();
                        MaterialTable materials = server.materials();
                        EconomyRules economy = server.economy();

                        MapChecker.Report report =
                                MapAuthoringValidator.validate(level, draft, templates, classes, materials, economy);
                        h.assertTrue(report.ok(), "valid arena failed validation: " + report.problems());

                        MapManifest exported =
                                MapExporter.export(level, id, draft, templates, classes, materials, economy);
                        state.exported = exported;
                        assertValidationReport(h, level, id, report);
                        h.assertTrue(
                                MapPackageLoader.list(level.getServer()).contains(id), "nested map missing from list");

                        MapPackage pkg = MapPackageLoader.load(level.getServer(), id);
                        MapManifest reloaded = pkg.manifest();
                        h.assertTrue(
                                exported.terrainHash().equals(reloaded.terrainHash()),
                                "reloaded terrainHash " + reloaded.terrainHash() + " != " + exported.terrainHash());
                        h.assertTrue(
                                draft.starts().equals(reloaded.startSlots()),
                                "reloaded startSlots " + reloaded.startSlots() + " != " + draft.starts());
                        h.assertTrue(
                                draft.population().equals(reloaded.population()),
                                "reloaded population " + reloaded.population() + " != " + draft.population());
                        h.assertTrue(
                                exported.packageHash().equals(reloaded.packageHash()),
                                "reloaded packageHash " + reloaded.packageHash() + " != " + exported.packageHash());

                        state.importer = server.mapImports().start(new MapImporter(level, pkg, target, 0, writer));
                    } catch (RuntimeException | Error e) {
                        releaseAll(level, chunks);
                        throw e;
                    }
                })
                .thenWaitUntil(() -> {
                    MapImporter importer = Objects.requireNonNull(state.importer);
                    h.assertTrue(importer.hash() != null, "importing exported map");
                })
                .thenExecute(() -> {
                    try {
                        MapManifest exported = Objects.requireNonNull(state.exported);
                        MapImporter importer = Objects.requireNonNull(state.importer);
                        h.assertTrue(
                                exported.terrainHash().equals(importer.hash()),
                                "exported " + exported.terrainHash() + ", imported " + importer.hash());
                        for (int x = 0; x < sizeX; x++) {
                            for (int y = 0; y < height; y++) {
                                for (int z = 0; z < sizeZ; z++) {
                                    BlockState a = level.getBlockState(origin.offset(x, y, z));
                                    BlockState b = level.getBlockState(target.offset(x, y, z));
                                    h.assertTrue(
                                            a.equals(b),
                                            "block mismatch at (" + x + ", " + y + ", " + z + "): " + a + " vs " + b);
                                }
                            }
                        }
                    } finally {
                        releaseAll(level, chunks);
                    }
                })
                .thenSucceed();
    }

    @StrategosTest(batch = "map_authoring_identifiers", solo = true)
    public static void rejectsUnsafeExportIdentifiers(GameTestHelper h) {
        var server = h.getLevel().getServer();
        for (String path :
                new String[] {"", "/arena", "arena//nested", "arena/./nested", "arena/../nested", "arena/"}) {
            ResourceLocation id = Ids.id(path);
            try {
                MapPackageLoader.manifest(server, id);
            } catch (IllegalArgumentException e) {
                h.assertTrue(
                        String.valueOf(e.getMessage()).contains("unsafe map path"),
                        "did not reject unsafe identifier " + id + ": " + e.getMessage());
                continue;
            }
            h.fail("accepted unsafe map identifier " + id);
        }
        h.succeed();
    }

    /**
     * MAP-05 AC#2: a dividing wall splitting the two starts fails validation with a reachability problem, and a clear
     * arena with resources only near start 0 fails validation with a resource imbalance problem; in both cases
     * {@link MapExporter#export} throws {@link MatchRefusedException} without writing any package files.
     */
    @StrategosTest(batch = "map_authoring_invalid", solo = true, timeoutTicks = 20_000)
    public static void invalidAuthoredArenaReportsUnreachableStartsAndImbalanceAndRefusesExport(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        StrategosServer server = StrategosServer.get();
        BlockWriter writer = server.writer();
        BlockPos corner = h.absolutePos(BlockPos.ZERO);
        BlockPos originA = new BlockPos(corner.getX() + INVALID_LANE * FAR, corner.getY(), corner.getZ());
        BlockPos originB = originA.offset(0, 0, 128);

        int sizeXA = 32;
        int sizeXB = 64;
        int height = 16;
        int sizeZ = 32;

        Set<ChunkPos> chunks = new LinkedHashSet<>();
        forcePadded(level, chunks, originA, sizeXA, sizeZ);
        forcePadded(level, chunks, originB, sizeXB, sizeZ);

        WriteSite site = new WriteSite(0, 72);
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
        BlockState wall = Blocks.STONE_BRICKS.defaultBlockState();
        for (int x = 0; x < sizeXA; x++) {
            for (int z = 0; z < sizeZ; z++) {
                writer.enqueue(level, site, WritePriority.IMPORT, originA.offset(x, 0, z), grass, 0);
                if (x == 16) {
                    for (int y = 1; y <= 6; y++) {
                        writer.enqueue(level, site, WritePriority.IMPORT, originA.offset(x, y, z), wall, 0);
                    }
                }
            }
        }
        for (int x = 0; x < sizeXB; x++) {
            for (int z = 0; z < sizeZ; z++) {
                writer.enqueue(level, site, WritePriority.IMPORT, originB.offset(x, 0, z), grass, 0);
            }
        }

        MapAuthoring splitDraft = MapAuthoring.begin(MapAuthoring.Bounds.between(
                        originA.getX(),
                        originA.getY(),
                        originA.getZ(),
                        originA.getX() + sizeXA - 1,
                        originA.getY() + height - 1,
                        originA.getZ() + sizeZ - 1))
                .markStart(originA.getX() + 6, originA.getY() + 1, originA.getZ() + 16, 90f)
                .markStart(originA.getX() + 25, originA.getY() + 1, originA.getZ() + 16, 270f);

        MapAuthoring imbalancedDraft = MapAuthoring.begin(MapAuthoring.Bounds.between(
                        originB.getX(),
                        originB.getY(),
                        originB.getZ(),
                        originB.getX() + sizeXB - 1,
                        originB.getY() + height - 1,
                        originB.getZ() + sizeZ - 1))
                .markStart(originB.getX() + 6, originB.getY() + 1, originB.getZ() + 16, 90f)
                .markStart(originB.getX() + 57, originB.getY() + 1, originB.getZ() + 16, 270f)
                .markResource(MapPopulation.DEFAULT_QUARRY, originB.getX() + 8, originB.getY() + 1, originB.getZ() + 8);

        int suffix = Math.abs(originA.getX() % 10_000);
        ResourceLocation idA = Ids.id("authoring_wall_" + suffix);
        ResourceLocation idB = Ids.id("authoring_imbalanced_" + suffix);

        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(
                        allLoaded(level, chunks) && writer.pending(level) == 0, "preparing invalid arenas"))
                .thenExecute(() -> {
                    try {
                        TemplateSet templates = server.templates().set();
                        BlockClassTable classes = server.blockClasses();
                        MaterialTable materials = server.materials();
                        EconomyRules economy = server.economy();

                        MapChecker.Report reportA = MapAuthoringValidator.validate(
                                level, splitDraft, templates, classes, materials, economy);
                        h.assertTrue(!reportA.ok(), "wall-split arena unexpectedly validated");
                        h.assertTrue(
                                reportA.problems().stream().anyMatch(p -> p.contains("is not reached from start")),
                                "expected reachability problem, got " + reportA.problems());
                        assertExportRefusedWithoutFiles(
                                h, level, idA, splitDraft, templates, classes, materials, economy);

                        MapChecker.Report reportB = MapAuthoringValidator.validate(
                                level, imbalancedDraft, templates, classes, materials, economy);
                        h.assertTrue(!reportB.ok(), "imbalanced arena unexpectedly validated");
                        h.assertTrue(
                                reportB.problems().stream()
                                        .anyMatch(p -> p.contains("differs between the starts by more than 5 %")),
                                "expected resource imbalance problem, got " + reportB.problems());
                        assertExportRefusedWithoutFiles(
                                h, level, idB, imbalancedDraft, templates, classes, materials, economy);
                    } finally {
                        releaseAll(level, chunks);
                    }
                })
                .thenSucceed();
    }

    private static void assertExportRefusedWithoutFiles(
            GameTestHelper h,
            ServerLevel level,
            ResourceLocation id,
            MapAuthoring draft,
            TemplateSet templates,
            BlockClassTable classes,
            MaterialTable materials,
            EconomyRules economy) {
        Path dir = MapPackageLoader.exports(level.getServer()).resolve(id.getNamespace());
        Path manifestFile = dir.resolve(id.getPath() + ".json");
        Path tilesDir = dir.resolve(id.getPath());
        boolean refused = false;
        try {
            MapExporter.export(level, id, draft, templates, classes, materials, economy);
        } catch (MatchRefusedException expected) {
            refused = true;
        }
        h.assertTrue(refused, "expected MatchRefusedException when exporting invalid arena " + id);
        h.assertTrue(!Files.exists(manifestFile), "refused export created manifest " + manifestFile);
        h.assertTrue(!Files.exists(tilesDir), "refused export created tiles directory " + tilesDir);
    }

    private static void assertValidationReport(
            GameTestHelper h, ServerLevel level, ResourceLocation id, MapChecker.Report report) {
        Path file = MapPackageLoader.exports(level.getServer())
                .resolve(id.getNamespace())
                .resolve(id.getPath())
                .resolve("@validation.json");
        h.assertTrue(Files.isRegularFile(file), "authored export missing validation report");
        try (Reader reader = Files.newBufferedReader(file)) {
            JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
            h.assertTrue(json.get("ok").getAsBoolean(), "exported validation report is invalid");
            h.assertTrue(json.getAsJsonArray("problems").size() == 0, "valid export reports problems");
            h.assertTrue(
                    json.getAsJsonArray("measures").size() == report.measures().size(), "missing report measures");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void forcePadded(ServerLevel level, Set<ChunkPos> tracked, BlockPos origin, int sizeX, int sizeZ) {
        int minCx = (origin.getX() - 1) >> 4;
        int maxCx = (origin.getX() + sizeX) >> 4;
        int minCz = (origin.getZ() - 1) >> 4;
        int maxCz = (origin.getZ() + sizeZ) >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                ChunkPos chunk = new ChunkPos(cx, cz);
                if (tracked.add(chunk)) {
                    GameTestTickets.force(level, chunk);
                }
            }
        }
    }

    private static boolean allLoaded(ServerLevel level, Set<ChunkPos> chunks) {
        for (ChunkPos chunk : chunks) {
            if (!level.hasChunk(chunk.x, chunk.z) || level.getChunkSource().getChunkNow(chunk.x, chunk.z) == null) {
                return false;
            }
        }
        return true;
    }

    private static void releaseAll(ServerLevel level, Set<ChunkPos> chunks) {
        for (ChunkPos chunk : chunks) {
            GameTestTickets.release(level, chunk);
        }
    }
}
