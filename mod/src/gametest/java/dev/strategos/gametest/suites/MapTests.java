package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;
import static dev.strategos.gametest.suites.Units.move;
import static dev.strategos.gametest.suites.Units.onlyUnit;
import static dev.strategos.gametest.suites.Units.spawn;
import static dev.strategos.gametest.suites.Units.unit;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.MapObject;
import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.TerrainHash;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.content.ValuePath;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.MotionStore;
import dev.strategos.core.sim.TickInputs;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.econ.Amount;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.journal.ReplayDriver;
import dev.strategos.core.sim.journal.ReplayResult;
import dev.strategos.core.sim.map.GeneratedMap;
import dev.strategos.core.sim.map.MapGenerationRequest;
import dev.strategos.core.sim.nav.GridAStar;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.sim.nav.PathService;
import dev.strategos.core.sim.nav.PathStatus;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.world.WritePriority;
import dev.strategos.core.sim.world.WriteSite;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.gametest.GameTestTickets;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.server.content.GeneratedMapPackage;
import dev.strategos.mod.server.content.MapPackage;
import dev.strategos.mod.server.content.MapPackageLoader;
import dev.strategos.mod.server.content.MapTile;
import dev.strategos.mod.server.match.MapExporter;
import dev.strategos.mod.server.match.MapImporter;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRecord;
import dev.strategos.mod.server.match.MatchRefusedException;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.persist.MatchData;
import dev.strategos.mod.server.persist.RegistryData;
import dev.strategos.mod.server.world.BlockWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The map batch (spec §7.4, MAP-01), in {@code runGameTestSlow}: each test alone in its batch, importing far from its
 * own structure, in air, and holding its own tickets there. The batches' structures stand a few dozen blocks apart, and
 * an import never clears air, so each test imports at its own multiple of 2,048 blocks east: what one left never lies
 * in another's area. Imports are wall-clock work on the IO and light threads, and the GameTest server ticks back to
 * back, so the timeouts are generous in ticks.
 */
public final class MapTests {
    static final ResourceLocation PROVING_GROUND = Ids.id("proving_ground");
    /** The proving ground with four sacred sites (MATCH-15), the same terrain. */
    static final ResourceLocation PROVING_GROUND_SITES = Ids.id("proving_ground_sites");

    static final ResourceLocation FIRST_SKIRMISH = Ids.id("first_skirmish");
    static final ResourceLocation TEAM_SKIRMISH = Ids.id("team_skirmish");
    private static final Logger LOG = LoggerFactory.getLogger(MapTests.class);
    private static final int FAR = 2_048;
    private static final int IMPORT_LANE = 1;
    private static final int TWICE_LANE = 2;
    private static final int ROUNDTRIP_LANE = 3;
    private static final int CROSS_LANE = 4;
    private static final int BODY_LANE = 5;
    private static final int FIFTY_LANE = 6;
    private static final int FIFTY = 50;
    private static final int CROWD_LANE = 7;
    private static final int CROWD = 200;
    private static final int HORSEMEN_LANE = 10;
    private static final int HORSEMEN = 30;
    private static final int SOAK_LANE = 8;
    private static final int SKIRMISH_LANE = 9;
    private static final int BATTLE_LANE = 11;
    private static final int FIRST_SKIRMISH_LANE = 12;
    private static final int GENERATED_LANE = 37;
    private static final int GENERATED_STANDALONE_LANE = 38;
    private static final int POPULATION_LANE = 39;
    private static final int POPULATION_BAD_Y_LANE = 40;

    private MapTests() {}

    /**
     * MAP-01.1: a match on the proving ground imports and prepares within 30 s of wall time, and what stands in the level
     * hashes to the manifest's terrain hash.
     */
    @StrategosTest(batch = "map_import", solo = true, timeoutTicks = 40_000)
    public static void provingGroundImportsWithin30s(GameTestHelper h) {
        MatchRuntime rt = provingGround(h, IMPORT_LANE, 0);
        String expected = manifest(h).terrainHash();
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "importing"))
                .thenExecute(() -> {
                    h.assertTrue(
                            rt.lifecycle() == MatchLifecycle.RUNNING,
                            "the match is " + rt.lifecycle() + ": " + rt.faultMessage());
                    h.assertTrue(expected.equals(rt.importedHash()), "terrain " + rt.importedHash());
                    h.assertTrue(rt.importMillis() <= 30_000, "the import took " + rt.importMillis() + " ms");
                })
                .thenSucceed();
    }

    /**
     * MAP-02.5: a match on the first skirmish map, the package the jar ships, imports and runs, and what stands in the
     * level hashes to the manifest's terrain hash.
     */
    @StrategosTest(batch = "map_first_skirmish", solo = true, timeoutTicks = 40_000)
    public static void firstSkirmishImportsWithItsTerrainHash(GameTestHelper h) {
        MapManifest m =
                MapPackageLoader.load(h.getLevel().getServer(), FIRST_SKIRMISH).manifest();
        BlockPos corner = h.absolutePos(BlockPos.ZERO);
        BlockPos origin = new BlockPos(corner.getX() + FIRST_SKIRMISH_LANE * FAR, corner.getY(), corner.getZ());
        MatchSpace space = new MatchSpace(
                h.getLevel().dimension(), origin, m.sizeX(), m.sizeZ(), origin.getY(), origin.getY() + m.height() - 1);
        MatchRuntime rt = MatchFixture.create(
                h,
                space,
                MatchFixture.options(SimHarness.DEFAULT_SEED, h)
                        .withMap(
                                FIRST_SKIRMISH,
                                origin.getY() + m.startSlots().get(0).y()));
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "importing"))
                .thenExecute(() -> {
                    h.assertTrue(
                            rt.lifecycle() == MatchLifecycle.RUNNING,
                            "the match is " + rt.lifecycle() + ": " + rt.faultMessage());
                    h.assertTrue(
                            m.terrainHash().equals(rt.importedHash()),
                            "terrain " + rt.importedHash() + ", the manifest " + m.terrainHash());
                    LOG.info("MAP-02.5: the first skirmish map imported in {} ms", rt.importMillis());
                })
                .thenSucceed();
    }

    /**
     * M12 T5: a generated 256x256 2-player Mainland arena imports via the budgeted importer, populates its 4 deposits
     * durably on tick 1 before {@code RUNNING}, restores cleanly from its snapshot with zero respawn, and a standalone
     * {@link MapImporter} over another lane imports terrain only and spawns 0 entities.
     */
    @StrategosTest(batch = "map_generated", solo = true, timeoutTicks = 40_000)
    public static void generatedArenaImportsAndPopulatesDurably(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        StrategosServer server = StrategosServer.get();
        MapGenerationRequest request = new MapGenerationRequest(MapGenerationRequest.Script.MAINLAND, 256, 17L, 2);
        GeneratedMap generated = GeneratedMapPackage.generate(
                request, server.templates().set(), server.blockClasses(), server.materials(), server.economy());
        MapManifest manifest = generated.manifest();
        MapPackage standalonePkg = GeneratedMapPackage.create(generated);
        BlockPos corner = h.absolutePos(BlockPos.ZERO);
        BlockPos origin = new BlockPos(corner.getX() + GENERATED_LANE * FAR, corner.getY(), corner.getZ());
        MatchSpace space = new MatchSpace(
                level.dimension(),
                origin,
                manifest.sizeX(),
                manifest.sizeZ(),
                origin.getY(),
                origin.getY() + manifest.height() - 1);
        try {
            server.matches()
                    .createGenerated(
                            level,
                            space,
                            new MapGenerationRequest(request.script(), request.size(), request.seed(), 4),
                            MatchFixture.options(SimHarness.DEFAULT_SEED, h));
            throw new AssertionError("accepted a four-player generation request for two match factions");
        } catch (MatchRefusedException expected) {
            h.assertTrue(expected.getMessage().contains("faction"), "unexpected refusal: " + expected.getMessage());
        }
        MatchRuntime rt = server.matches()
                .createGenerated(level, space, request, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        var state = new Object() {
            long populatedTick = -1;

            @Nullable MatchLifecycle populatedLifecycle;

            @Nullable MatchSnapshot populatedSnapshot;

            List<NodeView> populatedDeposits = List.of();

            @Nullable MapImporter standalone;

            final List<ChunkPos> standaloneChunks = new ArrayList<>();

            @Nullable BlockPos standaloneOrigin;
        };
        rt.addListener(out -> {
            if (state.populatedTick < 0) {
                state.populatedTick = rt.tick();
                state.populatedLifecycle = rt.lifecycle();
                MatchCore core = core(rt);
                state.populatedSnapshot = core.snapshot();
                state.populatedDeposits = depositNodes(core);
            }
        });
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "importing"))
                .thenExecute(() -> {
                    h.assertTrue(
                            rt.lifecycle() == MatchLifecycle.RUNNING,
                            "the match is " + rt.lifecycle() + ": " + rt.faultMessage());
                    h.assertTrue(
                            manifest.terrainHash().equals(rt.importedHash()),
                            "terrain " + rt.importedHash() + ", the manifest " + manifest.terrainHash());
                    h.assertTrue(
                            state.populatedTick == 1, "population ran at tick " + state.populatedTick + ", expected 1");
                    h.assertTrue(
                            state.populatedLifecycle == MatchLifecycle.PREPARING,
                            "population lifecycle was " + state.populatedLifecycle + ", expected PREPARING");
                    h.assertTrue(rt.tick() >= 1, "running match tick is " + rt.tick());
                    MatchCore core = core(rt);
                    TemplateSet templates = core.queries().templates();
                    verifyGeneratedDeposits(h, manifest, templates, state.populatedDeposits);
                    verifyGeneratedDeposits(h, manifest, templates, depositNodes(core));

                    MatchSnapshot snapshot = Objects.requireNonNull(state.populatedSnapshot);
                    h.assertTrue(snapshot.tick() == 1, "snapshot tick was " + snapshot.tick());
                    MatchCore restored = MatchCore.restore(snapshot, templates, CorePorts.of(System::nanoTime));
                    h.assertTrue(
                            restored.queries().tick() == 1,
                            "restored tick was " + restored.queries().tick());
                    List<NodeView> restoredDeposits = depositNodes(restored);
                    h.assertTrue(
                            restoredDeposits.equals(state.populatedDeposits),
                            "restored deposits differ: " + restoredDeposits);
                    restored.step(new TickInputs(2, List.of()));
                    h.assertTrue(
                            depositNodes(restored).equals(state.populatedDeposits),
                            "restored step changed deposits: " + depositNodes(restored));

                    server.matches().dispose(rt.id());

                    BlockPos standaloneOrigin =
                            new BlockPos(corner.getX() + GENERATED_STANDALONE_LANE * FAR, corner.getY(), corner.getZ());
                    state.standaloneOrigin = standaloneOrigin;
                    for (int x = standaloneOrigin.getX() >> 4;
                            x <= (standaloneOrigin.getX() + manifest.sizeX() - 1) >> 4;
                            x++) {
                        for (int z = standaloneOrigin.getZ() >> 4;
                                z <= (standaloneOrigin.getZ() + manifest.sizeZ() - 1) >> 4;
                                z++) {
                            ChunkPos chunk = new ChunkPos(x, z);
                            state.standaloneChunks.add(chunk);
                            GameTestTickets.force(level, chunk);
                        }
                    }
                    state.standalone = server.mapImports()
                            .start(new MapImporter(level, standalonePkg, standaloneOrigin, 0, server.writer()));
                })
                .thenWaitUntil(() -> h.assertTrue(
                        state.standalone != null && state.standalone.hash() != null, "standalone importing"))
                .thenExecute(() -> {
                    state.standaloneChunks.forEach(c -> GameTestTickets.release(level, c));
                    MapImporter standalone = Objects.requireNonNull(state.standalone);
                    BlockPos standaloneOrigin = Objects.requireNonNull(state.standaloneOrigin);
                    h.assertTrue(
                            manifest.terrainHash().equals(standalone.hash()),
                            "standalone terrain " + standalone.hash() + ", the manifest " + manifest.terrainHash());
                    AABB standaloneBox = new AABB(
                            standaloneOrigin.getX(),
                            standaloneOrigin.getY(),
                            standaloneOrigin.getZ(),
                            standaloneOrigin.getX() + manifest.sizeX(),
                            standaloneOrigin.getY() + manifest.height(),
                            standaloneOrigin.getZ() + manifest.sizeZ());
                    h.assertTrue(
                            level.getEntities((Entity) null, standaloneBox, e -> true)
                                    .isEmpty(),
                            "standalone MapImporter spawned entities in the imported region");
                    h.assertTrue(
                            level.getEntities(EntityTypeTest.forClass(UnitEntity.class), e -> true)
                                    .isEmpty(),
                            "standalone MapImporter spawned unit entities");
                    for (MapObject node : manifest.population().nodes()) {
                        BlockPos pos = standaloneOrigin.offset(node.x(), node.y(), node.z());
                        h.assertTrue(
                                level.getBlockState(pos).isAir(),
                                "standalone MapImporter placed a deposit block at " + pos);
                    }
                })
                .thenSucceed();
    }

    @StrategosTest(batch = "map_full_population", solo = true, timeoutTicks = 40_000)
    public static void fullPopulationAndSetupCompleteBeforeRunning(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var registry = StrategosServer.get().matches();
        MatchSpace space = startupSpace(h, 41, 33);
        List<MapObject> piles = new ArrayList<>();
        TemplateId ironCache = new TemplateId("strategos:treasure/iron_cache");
        for (int i = 0; i < MapPopulation.MAX_OBJECTS; i++) {
            piles.add(new MapObject(ironCache, i / 32, 1, i % 32));
        }
        MatchOptions options = MatchOptions.gameTest(SimHarness.DEFAULT_SEED, space.minY() + 1);
        MatchRuntime rt =
                registry.create(level, space, options, flatStartupMap(33, new MapPopulation(List.of(), piles)));
        rt.initializeDiplomacy(
                new DiplomacySetup(new DiplomacyState(2).lockTeams().snapshot()));
        var setupReplies = new Object() {
            int accepted;
        };
        rt.submit(PlayerSlot.ADMIN, new RuleChange("populationMax", "200"), result -> {
            if (result.outcome() == CommandOutcome.ACCEPTED) setupReplies.accepted++;
        });
        List<Integer> preparingServerTicks = new ArrayList<>();
        rt.addListener(out -> {
            if (rt.lifecycle() == MatchLifecycle.PREPARING) {
                preparingServerTicks.add(level.getServer().getTickCount());
            }
        });

        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "preparing"))
                .thenExecute(() -> {
                    h.assertTrue(rt.lifecycle() == MatchLifecycle.RUNNING, "launch fault: " + rt.faultMessage());
                    h.assertTrue(setupReplies.accepted == 1, "setup command did not finish once before RUNNING");
                    h.assertTrue(
                            core(rt).queries().treasures().size() == MapPopulation.MAX_OBJECTS,
                            "missing or duplicated treasure piles");
                    int budget = core(rt).queries().config().rules().commandsPerTick();
                    int ticks = (MapPopulation.MAX_OBJECTS + budget) / budget;
                    h.assertTrue(
                            preparingServerTicks.size() == ticks
                                    && preparingServerTicks.stream().distinct().count() == ticks,
                            "expected " + ticks + " separate startup ticks: " + preparingServerTicks);
                })
                .thenSucceed();
    }

    @StrategosTest(batch = "map_startup_snapshot_floor", solo = true, timeoutTicks = 40_000)
    public static void runningRegistryRejectsPreLaunchBlob(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var registry = StrategosServer.get().matches();
        MatchSpace space = startupSpace(h, 44, 16);
        MapObject pile = new MapObject(new TemplateId("strategos:treasure/iron_cache"), 8, 1, 8);
        MatchOptions options =
                MatchOptions.gameTest(SimHarness.DEFAULT_SEED, space.minY() + 1).withPersistent(true);
        MatchRuntime rt =
                registry.create(level, space, options, flatStartupMap(16, new MapPopulation(List.of(), List.of(pile))));
        MatchData data = Objects.requireNonNull(rt.data());
        var registries = level.registryAccess();
        CompoundTag beforeLaunch = data.save(new CompoundTag(), registries);

        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "preparing"))
                .thenExecute(() -> {
                    h.assertTrue(rt.lifecycle() == MatchLifecycle.RUNNING, "launch fault: " + rt.faultMessage());
                    CompoundTag registryTag =
                            Objects.requireNonNull(registry.persisted()).save(new CompoundTag(), registries);
                    MatchRecord decoded = Objects.requireNonNull(
                            RegistryData.load(registryTag, registries).record(rt.id()));
                    CompoundTag afterLaunch = data.save(new CompoundTag(), registries);
                    registry.unload(rt.id());

                    MatchRuntime back = registry.restore(level, decoded, MatchData.load(rt.id(), afterLaunch));
                    h.assertTrue(
                            back.lifecycle() == MatchLifecycle.PAUSED
                                    && core(back).queries().treasures().size() == 1,
                            "completed startup snapshot did not restore its population");
                    registry.unload(rt.id());

                    MatchRuntime refused = registry.restore(level, decoded, MatchData.load(rt.id(), beforeLaunch));
                    h.assertTrue(
                            refused.lifecycle() == MatchLifecycle.FAULTED
                                    && refused.core() == null
                                    && refused.reconciled() == null,
                            "running record accepted a pre-launch snapshot");
                })
                .thenSucceed();
    }

    @StrategosTest(batch = "map_deposit_height", solo = true, timeoutTicks = 40_000)
    public static void depositRejectsMismatchedDeclaredHeight(GameTestHelper h) {
        MatchSpace space = startupSpace(h, 42, 16);
        MapObject node = new MapObject(MapPopulation.DEFAULT_QUARRY, 8, 2, 8);
        MapPackage map = flatStartupMap(16, new MapPopulation(List.of(node), List.of()));
        MatchRuntime rt = StrategosServer.get()
                .matches()
                .create(h.getLevel(), space, MatchOptions.gameTest(SimHarness.DEFAULT_SEED, space.minY() + 1), map);
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "preparing"))
                .thenExecute(() -> {
                    h.assertTrue(rt.lifecycle() == MatchLifecycle.FAULTED, "mismatched deposit height was accepted");
                    h.assertTrue(depositNodes(core(rt)).isEmpty(), "unsupported deposit entered the core");
                })
                .thenSucceed();
    }

    @StrategosTest(batch = "map_generated_factions", solo = true)
    public static void generatedMatchRejectsMismatchedFactionCount(GameTestHelper h) {
        MatchSpace space = startupSpace(h, 43, 256);
        var request = new MapGenerationRequest(MapGenerationRequest.Script.MAINLAND, 256, 17L, 4);
        var registry = StrategosServer.get().matches();
        int matches = registry.all().size();
        try {
            registry.createGenerated(
                    h.getLevel(), space, request, MatchOptions.gameTest(SimHarness.DEFAULT_SEED, space.minY() + 1));
            h.assertTrue(false, "four generated starts were accepted for two factions");
        } catch (MatchRefusedException expected) {
            h.assertTrue(String.valueOf(expected.getMessage()).contains("faction"), "wrong refusal: " + expected);
        }
        h.assertTrue(registry.all().size() == matches, "mismatched launch allocated a match");
        h.succeed();
    }

    static MatchSpace startupSpace(GameTestHelper h, int lane, int size) {
        BlockPos origin = h.absolutePos(BlockPos.ZERO).offset(lane * FAR, 0, 0);
        return new MatchSpace(h.getLevel().dimension(), origin, size, size, origin.getY(), origin.getY() + 7);
    }

    static MapPackage flatStartupMap(int size, MapPopulation population) {
        int height = 8;
        var stone = Blocks.STONE.defaultBlockState();
        var air = Blocks.AIR.defaultBlockState();
        List<MapTile.Placed> blocks = new ArrayList<>();
        for (int x = 0; x < size; x++) {
            for (int z = 0; z < size; z++) {
                blocks.add(new MapTile.Placed(x, 0, z, stone));
            }
        }
        var manifest = new MapManifest(
                "strategos:startup_test",
                size,
                size,
                0,
                height,
                "minecraft:air",
                size,
                List.of("minecraft:stone", "minecraft:air"),
                List.of(),
                Map.of(),
                1,
                TerrainHash.of(size, size, height, (x, y, z) -> y == 0 ? 0 : 1),
                List.of(),
                List.of(),
                population,
                Optional.empty());
        return new MapPackage(manifest, List.of(blocks), air, List.of(stone, air));
    }

    private static List<NodeView> depositNodes(MatchCore core) {
        return core.queries().nodes().stream()
                .filter(n -> n.kind() == MaterialKind.DEPOSIT)
                .toList();
    }

    private static void verifyGeneratedDeposits(
            GameTestHelper h, MapManifest manifest, TemplateSet templates, List<NodeView> deposits) {
        List<MapObject> expectedNodes = manifest.population().nodes();
        h.assertTrue(expectedNodes.size() == 4, "expected 4 deposit nodes in manifest, got " + expectedNodes.size());
        h.assertTrue(deposits.size() == 4, "expected 4 deposit nodes in core, got " + deposits.size());
        ValuePath amountPath = Objects.requireNonNull(templates.valuePaths().byPath("Deposit/amount"));
        ValuePath resourcePath = Objects.requireNonNull(templates.tokenPaths().byPath("Deposit/resource"));
        int quarries = 0;
        int mines = 0;
        for (MapObject node : expectedNodes) {
            if (MapPopulation.DEFAULT_QUARRY.equals(node.template())) {
                quarries++;
            } else if (MapPopulation.DEFAULT_IRON_MINE.equals(node.template())) {
                mines++;
            }
            UnitTemplate template = Objects.requireNonNull(templates.byId(node.template()));
            Blueprint blueprint = Objects.requireNonNull(templates.blueprint(template.netIndex()));
            Footprint probe = Footprint.of(blueprint, 0, 0, 0);
            double expectedX = (node.x() - probe.spanX() / 2) + probe.spanX() / 2.0;
            double expectedZ = (node.z() - probe.spanZ() / 2) + probe.spanZ() / 2.0;
            long expectedAmount = Amount.of(templates.value(template.netIndex(), amountPath.id()));
            String expectedResource = Objects.requireNonNull(templates.text(template.netIndex(), resourcePath.id()));
            boolean found = deposits.stream()
                    .anyMatch(d -> d.template() == template.netIndex()
                            && d.resource().equals(expectedResource)
                            && d.amount() == expectedAmount
                            && d.most() == expectedAmount
                            && d.blocks() == blueprint.count()
                            && d.gone() == 0
                            && Math.abs(d.anchorX() - expectedX) < 1e-9
                            && Math.abs(d.anchorZ() - expectedZ) < 1e-9);
            h.assertTrue(
                    found,
                    "missing deposit " + node.template().value() + " at (" + expectedX + ", " + expectedZ + ") with "
                            + expectedResource + "=" + expectedAmount + " in " + deposits);
        }
        h.assertTrue(
                quarries == 2 && mines == 2, "expected 2 quarries and 2 iron mines, got " + quarries + "/" + mines);
    }

    /**
     * MAP-01.2: two imports of the same package, outside any match, give equal terrain hashes. They are compared with
     * each other only: a tile that disagrees with the manifest still imports the same twice, and the manifest's hash is
     * {@link #provingGroundImportsWithin30s}'s to check.
     */
    @StrategosTest(batch = "map_twice", solo = true, timeoutTicks = 60_000)
    public static void twoImportsEqualHashes(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        MapPackage pkg = MapPackageLoader.load(level.getServer(), PROVING_GROUND);
        BlockPos corner = h.absolutePos(BlockPos.ZERO);
        List<ChunkPos> chunks = new ArrayList<>();
        List<MapImporter> imports = new ArrayList<>();
        for (int dz : new int[] {0, 512}) {
            BlockPos origin = new BlockPos(corner.getX() + TWICE_LANE * FAR, corner.getY(), corner.getZ() + dz);
            for (int x = origin.getX() >> 4;
                    x <= (origin.getX() + pkg.manifest().sizeX() - 1) >> 4;
                    x++) {
                for (int z = origin.getZ() >> 4;
                        z <= (origin.getZ() + pkg.manifest().sizeZ() - 1) >> 4;
                        z++) {
                    chunks.add(new ChunkPos(x, z));
                    GameTestTickets.force(level, new ChunkPos(x, z));
                }
            }
            imports.add(StrategosServer.get()
                    .mapImports()
                    .start(new MapImporter(
                            level, pkg, origin, 0, StrategosServer.get().writer())));
        }
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(
                        imports.get(0).hash() != null && imports.get(1).hash() != null, "importing"))
                .thenExecute(() -> {
                    chunks.forEach(c -> GameTestTickets.release(level, c));
                    h.assertTrue(
                            String.valueOf(imports.get(0).hash())
                                    .equals(imports.get(1).hash()),
                            "terrain " + imports.get(0).hash() + " and "
                                    + imports.get(1).hash());
                })
                .thenSucceed();
    }

    /**
     * MAP-01.2: a region written through the block writer, exported as a package and imported elsewhere, round-trips:
     * the import hashes to the export's terrain hash, and block for block the two regions match.
     */
    @StrategosTest(batch = "map_roundtrip", solo = true, timeoutTicks = 20_000)
    public static void exportImportRoundTrip(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockWriter writer = StrategosServer.get().writer();
        BlockPos from = h.absolutePos(new BlockPos(4, 1, 4));
        BlockPos to = from.offset(15, 7, 15);
        BlockPos target = from.offset(ROUNDTRIP_LANE * FAR, 0, 0);
        List<ChunkPos> chunks = new ArrayList<>();
        for (int x = target.getX() >> 4; x <= (target.getX() + 15) >> 4; x++) {
            for (int z = target.getZ() >> 4; z <= (target.getZ() + 15) >> 4; z++) {
                chunks.add(new ChunkPos(x, z));
                GameTestTickets.force(level, new ChunkPos(x, z));
            }
        }
        WriteSite site = new WriteSite(0, 7);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                writer.enqueue(level, site, WritePriority.CONSTRUCTION, from.offset(x, 0, z), stone(), 0);
                if (x == 0 || x == 15 || z == 0 || z == 15) {
                    for (int y = 1; y <= 3; y++) {
                        writer.enqueue(level, site, WritePriority.CONSTRUCTION, from.offset(x, y, z), planks(), 0);
                    }
                } else if (z == 8 && x > 1 && x < 14) {
                    writer.enqueue(level, site, WritePriority.CONSTRUCTION, from.offset(x, 1, z), fence(x), 0);
                } else if ((x + z) % 5 == 0) {
                    writer.enqueue(
                            level,
                            site,
                            WritePriority.CONSTRUCTION,
                            from.offset(x, 4, z),
                            Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true),
                            0);
                }
            }
        }
        var state = new Object() {
            MapManifest exported;
            MapImporter importer;
        };
        ResourceLocation id = Ids.id("roundtrip_" + Math.abs(from.getX() % 10_000));
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(writer.pending(level) == 0, "writing the region"))
                .thenIdle(10) // the shape pass's scheduled ticks settle the leaves before the export
                .thenExecute(() -> {
                    state.exported = MapExporter.export(level, id, from, to);
                    MapPackage pkg = MapPackageLoader.load(level.getServer(), id);
                    state.importer =
                            StrategosServer.get().mapImports().start(new MapImporter(level, pkg, target, 0, writer));
                })
                .thenWaitUntil(() -> h.assertTrue(state.importer.hash() != null, "importing"))
                .thenExecute(() -> {
                    try {
                        h.assertTrue(
                                state.exported.terrainHash().equals(state.importer.hash()),
                                "exported " + state.exported.terrainHash() + ", imported " + state.importer.hash());
                        for (int x = 0; x < 16; x++) {
                            for (int y = 0; y < 8; y++) {
                                for (int z = 0; z < 16; z++) {
                                    BlockState a = level.getBlockState(from.offset(x, y, z));
                                    BlockState b = level.getBlockState(target.offset(x, y, z));
                                    h.assertTrue(a.equals(b), "at " + x + ", " + y + ", " + z + ": " + a + " vs " + b);
                                }
                            }
                        }
                    } finally {
                        chunks.forEach(c -> GameTestTickets.release(level, c));
                    }
                })
                .thenSucceed();
    }

    /**
     * Slice 1A's demo (PATH-05, spec §1.2): one unit walks the imported proving ground from its west start to its east
     * start, over its hills, steps and ramps and across the river; it arrives on the target, and the match's journal,
     * replayed in L1 from its start (the pages' slices included), reaches the live match's hash.
     */
    @StrategosTest(batch = "map_cross", solo = true, timeoutTicks = 60_000)
    public static void unitCrossesProvingGround(GameTestHelper h) {
        MatchRuntime rt = provingGround(h, CROSS_LANE, 0);
        crossing(h, rt, (unit, core) -> {}, core -> {
            ReplayResult replay = ReplayDriver.replay(core.journal(), TemplateSet.builtin());
            check(replay.matches(), "the journal does not replay: " + replay);
            check(replay.finalHash() == core.stateHash(), "the replay ends on another hash: " + replay);
        });
    }

    /**
     * PATH-05.2: along the same crossing, every tick the unit has a body, the body's Y is the core's Y within 1/16
     * block; and the core's Y did follow the terrain, more than two blocks up and down.
     */
    @StrategosTest(batch = "map_body", solo = true, timeoutTicks = 60_000)
    public static void bodyYFollowsCoreFloor(GameTestHelper h) {
        MatchRuntime rt = provingGround(h, BODY_LANE, 0);
        var seen = new Object() {
            int bodies;
            double low = Double.POSITIVE_INFINITY;
            double high = Double.NEGATIVE_INFINITY;
        };
        crossing(
                h,
                rt,
                (unit, core) -> {
                    UnitEntity body = rt.bodies().get(unit.handle());
                    seen.low = Math.min(seen.low, unit.y());
                    seen.high = Math.max(seen.high, unit.y());
                    if (body != null) {
                        seen.bodies++;
                        check(
                                Math.abs(body.getY() - unit.y()) <= 1 / 16.0,
                                "body Y " + body.getY() + ", core Y " + unit.y() + " at tick "
                                        + core.queries().tick());
                    }
                },
                core -> {
                    check(seen.bodies > 500, "the unit had a body on " + seen.bodies + " ticks");
                    check(seen.high - seen.low > 2, "the walk stayed between Y " + seen.low + " and " + seen.high);
                });
    }

    /**
     * PATH-05.3 (spec §1.6 B row 5): 50 units spawned at the west start are ordered one by one, ten ticks apart, each
     * to its own point by the east start. Each arrives within 1.5 times its ideal time, the time a walker at its speed
     * needs along a cheapest path (slowed in water and on slow ground), plus ten ticks for the request; and no unit
     * goes 100 ticks without progress.
     */
    @StrategosTest(batch = "map_fifty", solo = true, timeoutTicks = 120_000)
    public static void fiftyUnitsOneByOne(GameTestHelper h) {
        MatchRuntime rt = provingGround(h, FIFTY_LANE, 0);
        MapManifest m = manifest(h);
        StartSlot west = m.startSlots().get(0);
        StartSlot east = m.startSlots().get(1);
        var state = new Object() {
            boolean spawned;
            int[] units;
            int ordered;
            long nextOrder;
            final long[] orderedAt = new long[FIFTY];
            final double[] ideal = new double[FIFTY];
            final long[] arrivedAt = new long[FIFTY];
            int arrived;
            int mostStuck;
            String worst = "";
            double slowest; // the largest ratio of a unit's time to its ideal
        };
        h.onEachTick(() -> {
            if (rt.lifecycle() == MatchLifecycle.PREPARING) {
                return;
            }
            check(rt.lifecycle() == MatchLifecycle.RUNNING, "the match is " + rt.lifecycle());
            MatchCore core = core(rt);
            if (!state.spawned) {
                state.spawned = true;
                spawn(rt, west.x() + 0.5, west.z() + 0.5, FIFTY, 6);
                return;
            }
            if (state.units == null) {
                int[] handles = core.queries().unitHandles();
                if (handles.length < FIFTY) {
                    return;
                }
                state.units = handles;
                state.nextOrder = core.queries().tick();
            }
            long tick = core.queries().tick();
            if (state.ordered < FIFTY && tick >= state.nextOrder) {
                int k = state.ordered++;
                double tx = east.x() + 0.5 - (k % 5) * 2;
                double tz = east.z() + 0.5 + (k / 5 - 5) * 2;
                UnitView u = unit(rt, state.units[k]);
                state.ideal[k] = idealTicks(core, u, tx, tz);
                state.orderedAt[k] = tick;
                state.nextOrder = tick + 10;
                move(rt, state.units[k], tx, tz);
            }
            for (int k = 0; k < state.ordered; k++) {
                if (state.arrivedAt[k] != 0) {
                    continue;
                }
                MotionStore.Extra motion = core.queries().motion(state.units[k]);
                if (motion != null && motion.stuck() > state.mostStuck) {
                    state.mostStuck = motion.stuck();
                    UnitView stuck = unit(rt, state.units[k]);
                    state.worst = "unit " + k + " at " + stuck.x() + ", " + stuck.y() + ", " + stuck.z() + " aiming at "
                            + motion.aimX() + ", " + motion.aimZ() + ", path "
                            + core.queries().path(state.units[k]);
                }
                UnitView u = unit(rt, state.units[k]);
                if (u.state() == UnitState.IDLE && u.target() == null && tick > state.orderedAt[k] + 2) {
                    state.arrivedAt[k] = tick;
                    state.arrived++;
                    long took = tick - state.orderedAt[k];
                    state.slowest = Math.max(state.slowest, took / state.ideal[k]);
                    check(
                            took <= 1.5 * state.ideal[k] + 10,
                            "unit " + k + " took " + took + " ticks, ideal " + state.ideal[k]);
                }
            }
            check(state.mostStuck < 100, "a unit went " + state.mostStuck + " ticks without progress: " + state.worst);
            if (state.arrived == FIFTY) {
                LOG.info(
                        "fifty_units_one_by_one: the slowest unit took {} times its ideal time; at most {} ticks"
                                + " without progress",
                        String.format(Locale.ROOT, "%.2f", state.slowest),
                        state.mostStuck);
                h.succeed();
            }
        });
    }

    /**
     * Walks one unit from the proving ground's west start to its east start, calling {@code eachTick} every tick it is
     * on its way and {@code atTheEnd} once it stands on the target.
     */
    private static void crossing(
            GameTestHelper h, MatchRuntime rt, BiConsumer<UnitView, MatchCore> eachTick, Consumer<MatchCore> atTheEnd) {
        MapManifest m = manifest(h);
        StartSlot west = m.startSlots().get(0);
        StartSlot east = m.startSlots().get(1);
        double tx = east.x() + 0.5;
        double tz = east.z() + 0.5;
        var state = new Object() {
            boolean spawned;
            boolean ordered;
        };
        h.onEachTick(() -> {
            if (rt.lifecycle() == MatchLifecycle.PREPARING) {
                return;
            }
            check(rt.lifecycle() == MatchLifecycle.RUNNING, "the match is " + rt.lifecycle());
            MatchCore core = core(rt);
            if (!state.spawned) {
                state.spawned = true;
                spawn(rt, west.x() + 0.5, west.z() + 0.5, 1, 0);
                return;
            }
            if (core.queries().unitCount() == 0) {
                return;
            }
            int handle = onlyUnit(rt);
            if (!state.ordered) {
                state.ordered = true;
                move(rt, handle, tx, tz);
                return;
            }
            UnitView u = unit(rt, handle);
            eachTick.accept(u, core);
            if (u.state() == UnitState.IDLE && u.target() == null) {
                check(u.x() == tx && u.z() == tz, "stopped at " + u.x() + ", " + u.z());
                atTheEnd.accept(core);
                h.succeed();
            }
        });
    }

    /**
     * PATH-09.2: 200 units spawned round the west start, ordered as one group to the east start, all arrive at their
     * places within 1.5 times each one's ideal time (and 10 ticks), with no ladder rung above the repath: no unit goes
     * 100 ticks without progress. The group's paths are one request.
     */
    @StrategosTest(batch = "map_crowd", solo = true, timeoutTicks = 120_000)
    public static void twoHundredCross(GameTestHelper h) {
        MatchRuntime rt = provingGround(h, CROWD_LANE, 0);
        MapManifest m = manifest(h);
        StartSlot west = m.startSlots().get(0);
        StartSlot east = m.startSlots().get(1);
        var state = new Object() {
            boolean spawned;
            int[] units;
            long orderedAt = -1;
            double[] ideal;
            int arrived;
            boolean[] in;
            int mostStuck;
            String worst = "";
            double slowest;
        };
        h.onEachTick(() -> {
            if (rt.lifecycle() == MatchLifecycle.PREPARING) {
                return;
            }
            check(rt.lifecycle() == MatchLifecycle.RUNNING, "the match is " + rt.lifecycle());
            MatchCore core = core(rt);
            if (!state.spawned) {
                state.spawned = true;
                spawn(rt, west.x() + 0.5, west.z() + 0.5, CROWD, 12);
                return;
            }
            if (state.units == null) {
                int[] handles = core.queries().unitHandles();
                if (handles.length < CROWD) {
                    return;
                }
                state.units = handles;
                state.in = new boolean[CROWD];
                rt.submit(
                        PlayerSlot.ADMIN, Move.replace(UnitSet.of(handles), new Vec2d(east.x() + 0.5, east.z() + 0.5)));
                return;
            }
            long tick = core.queries().tick();
            if (state.ideal == null) {
                state.ideal = new double[CROWD];
                for (int k = 0; k < CROWD; k++) {
                    var orders = core.queries().orders(state.units[k]);
                    check(!orders.isEmpty(), "a unit got no order");
                    state.ideal[k] = idealTicks(
                            core,
                            unit(rt, state.units[k]),
                            orders.get(0).x(),
                            orders.get(0).z());
                }
                state.orderedAt = tick - 1;
                return;
            }
            for (int k = 0; k < CROWD; k++) {
                if (state.in[k]) {
                    continue;
                }
                MotionStore.Extra motion = core.queries().motion(state.units[k]);
                if (motion != null && motion.stuck() > state.mostStuck) {
                    state.mostStuck = motion.stuck();
                    UnitView stuck = unit(rt, state.units[k]);
                    state.worst = "unit " + k + " at " + stuck.x() + ", " + stuck.y() + ", " + stuck.z();
                }
                UnitView u = unit(rt, state.units[k]);
                if (u.state() == UnitState.IDLE && u.target() == null) {
                    state.in[k] = true;
                    state.arrived++;
                    long took = tick - state.orderedAt;
                    state.slowest = Math.max(state.slowest, took / state.ideal[k]);
                    check(
                            took <= 1.5 * state.ideal[k] + 10,
                            "unit " + k + " took " + took + " ticks, ideal " + state.ideal[k]);
                }
            }
            check(state.mostStuck < 100, "a unit went " + state.mostStuck + " ticks without progress: " + state.worst);
            if (state.arrived == CROWD) {
                PathService.Stats paths = core.queries().pathStats();
                LOG.info(
                        "two_hundred_cross: the slowest unit took {} times its ideal time; at most {} ticks without"
                                + " progress; {} requests, {} for the group; rungs {}",
                        String.format(Locale.ROOT, "%.2f", state.slowest),
                        state.mostStuck,
                        paths.requests(),
                        paths.groupRequests(),
                        Arrays.toString(core.queries().ladderRungs()));
                check(paths.groupRequests() == 1, "the group asked " + paths.groupRequests() + " times");
                h.succeed();
            }
        });
    }

    /**
     * PATH-11.3 (spec §1.6 C row 3): 30 horsemen spawned round the west start, ordered as one group to the east start,
     * all arrive at their places over the proving ground's hills, steps, ramps and river with no ladder rung above
     * the repath (no rung 2 to 5 reached, no horseman 100 ticks without progress); each is one mounted body.
     */
    @StrategosTest(batch = "map_horsemen", solo = true, timeoutTicks = 60_000)
    public static void thirtyHorsemenCross(GameTestHelper h) {
        MatchRuntime rt = provingGround(h, HORSEMEN_LANE, 0);
        MapManifest m = manifest(h);
        StartSlot west = m.startSlots().get(0);
        StartSlot east = m.startSlots().get(1);
        var state = new Object() {
            boolean spawned;
            int[] units;
            boolean[] in;
            int arrived;
            int mostStuck;
            String worst = "";
            long orderedAt;
        };
        h.onEachTick(() -> {
            if (rt.lifecycle() == MatchLifecycle.PREPARING) {
                return;
            }
            check(rt.lifecycle() == MatchLifecycle.RUNNING, "the match is " + rt.lifecycle());
            MatchCore core = core(rt);
            if (!state.spawned) {
                state.spawned = true;
                rt.submit(
                        PlayerSlot.ADMIN,
                        new SpawnUnits(
                                new TemplateId("strategos:unit/horseman"),
                                new FactionSlot(0),
                                new Vec2d(west.x() + 0.5, west.z() + 0.5),
                                HORSEMEN,
                                6));
                return;
            }
            if (state.units == null) {
                int[] handles = core.queries().unitHandles();
                if (handles.length < HORSEMEN) {
                    return;
                }
                state.units = handles;
                state.in = new boolean[HORSEMEN];
                state.orderedAt = core.queries().tick();
                rt.submit(
                        PlayerSlot.ADMIN, Move.replace(UnitSet.of(handles), new Vec2d(east.x() + 0.5, east.z() + 0.5)));
                return;
            }
            long tick = core.queries().tick();
            for (int k = 0; k < HORSEMEN; k++) {
                if (state.in[k]) {
                    continue;
                }
                MotionStore.Extra motion = core.queries().motion(state.units[k]);
                if (motion != null && motion.stuck() > state.mostStuck) {
                    state.mostStuck = motion.stuck();
                    UnitView stuck = unit(rt, state.units[k]);
                    state.worst = "horseman " + k + " at " + stuck.x() + ", " + stuck.y() + ", " + stuck.z();
                }
                UnitView u = unit(rt, state.units[k]);
                if (u.state() == UnitState.IDLE && u.target() == null && tick > state.orderedAt + 2) {
                    state.in[k] = true;
                    state.arrived++;
                }
            }
            check(
                    state.mostStuck < 100,
                    "a horseman went " + state.mostStuck + " ticks without progress: " + state.worst);
            long[] rungs = core.queries().ladderRungs();
            for (int rung = 2; rung < rungs.length; rung++) {
                check(rungs[rung] == 0, "the stuck ladder reached rung " + rung + ": " + Arrays.toString(rungs));
            }
            if (state.arrived == HORSEMEN) {
                LOG.info(
                        "thirty_horsemen_cross: all arrived in {} ticks; at most {} ticks without progress; rungs {}",
                        tick - state.orderedAt,
                        state.mostStuck,
                        Arrays.toString(rungs));
                for (int handle : state.units) {
                    UnitEntity body = rt.bodies().get(handle);
                    check(body != null && body.getPassengers().isEmpty(), "a horseman has no single mounted body");
                }
                h.succeed();
            }
        });
    }

    /**
     * The ticks a walker at the unit's speed needs along a cheapest path from where it stands to (tx, tz): each step's
     * length, slowed to half in shallow water and to six tenths on slow ground.
     */
    private static double idealTicks(MatchCore core, UnitView unit, double tx, double tz) {
        SurfaceGrid grid = core.queries().surfaces();
        double speed = core.queries().templates().byIndex(unit.templateIndex()).walkSpeed();
        int from = PathService.startNode(
                grid,
                unit.x(),
                unit.y(),
                unit.z(),
                core.queries().config().bounds().minY());
        GridAStar.Result path =
                new GridAStar().search(grid, from, (int) Math.floor(tx), (int) Math.floor(tz), 1_000_000);
        check(path.status() == PathStatus.OK, "no path from the west start: " + path.status());
        int[] nodes = path.nodes();
        double ticks = 0;
        for (int i = 1; i < nodes.length; i++) {
            int x = grid.nodeX(nodes[i]);
            int z = grid.nodeZ(nodes[i]);
            double length = x != grid.nodeX(nodes[i - 1]) && z != grid.nodeZ(nodes[i - 1]) ? Math.sqrt(2) : 1;
            int kind = Surface.kind(grid.surface(x, z, SurfaceGrid.nodeLayer(nodes[i])));
            double factor = kind == Surface.SHALLOW_WATER ? 0.5 : kind == Surface.SLOW ? 0.6 : 1;
            ticks += length / (speed * factor);
        }
        return ticks;
    }

    /**
     * PERF-05.2's correctness checks in {@code verifySlow} (M1 spec §1.6 D row 10): the crowd soak of 600 units without
     * budgets, its first {@code strategos.soak.ticks} ticks (all 12,000 by default): no failed order, at most 1 nudge
     * per 1,000 unit orders, no unit more than 400 ticks without progress.
     */
    @StrategosTest(batch = "map_soak", solo = true, timeoutTicks = 80_000)
    public static void crowdSoakOrders(GameTestHelper h) {
        int ticks = Integer.getInteger("strategos.soak.ticks", 12_000);
        CrowdSoak.start(
                h,
                new CrowdSoak.Config("crowd_soak_orders", 0, 300, ticks, false, 0, SOAK_LANE),
                r -> {
                    LOG.info(
                            "crowd soak: {} unit orders in {} groups, rungs {}, stuck histogram {}, most stuck {} ({})",
                            r.unitOrders(),
                            r.groupOrders(),
                            Arrays.toString(r.rungs()),
                            Arrays.toString(r.stuck()),
                            r.mostStuck(),
                            r.worst());
                    List<String> failures = r.failures();
                    if (failures.isEmpty()) {
                        h.succeed();
                    } else {
                        h.fail(String.join("; ", failures));
                    }
                },
                () -> {},
                () -> {});
    }

    /**
     * QA-11.5: {@code /strategos skirmish strategos:proving_ground observe seed=3} makes the match with seed 3; once it
     * has imported, the first-loop scenario runs bot against bot and the player is seated as its observer.
     */
    @StrategosTest(batch = "map_skirmish", solo = true, timeoutTicks = 40_000)
    public static void skirmishObserveSeatsTheObserver(GameTestHelper h) {
        BlockPos corner = h.absolutePos(BlockPos.ZERO);
        double x = corner.getX() + SKIRMISH_LANE * FAR;
        double z = corner.getZ() + 192;
        dev.strategos.gametest.net.MockViewer viewer = dev.strategos.gametest.net.MockViewer.join(
                h.getLevel(), "strategos-skirm", x, corner.getY() + 16, z, 2);
        var server = h.getLevel().getServer();
        server.getCommands()
                .performPrefixedCommand(
                        viewer.player()
                                .createCommandSourceStack()
                                .withPermission(4)
                                .withPosition(new net.minecraft.world.phys.Vec3(x, corner.getY() + 16, z)),
                        "strategos skirmish strategos:proving_ground observe seed=3");
        var registry = StrategosServer.get().matches();
        var state = new Object() {
            MatchRuntime match;
            int ai;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    var seat = registry.seatOf(viewer.player().getUUID());
                    if (seat == null) {
                        viewer.poll();
                        StringBuilder said = new StringBuilder();
                        for (var p : viewer.capture()
                                .of(net.minecraft.network.protocol.game.ClientboundSystemChatPacket.class)) {
                            said.append(p.content().getString()).append("; ");
                        }
                        check(
                                false,
                                "not seated yet; the command said: " + said
                                        + registry.all().size() + " matches");
                    }
                    state.match = seat.match();
                    check(seat.slot().isAdmin(), "seated in slot " + seat.slot() + ", not as the observer");
                    check(state.match.core().queries().config().seed() == 3, "the seed is not 3");
                    state.match.addListener(out -> out.events().forEach(e -> {
                        if (e instanceof dev.strategos.core.sim.CommandResult r
                                && !r.issuer().isAdmin()) {
                            state.ai++;
                        }
                    }));
                })
                .thenWaitUntil(() -> check(state.ai > 0, "no computer player commanded yet"))
                .thenExecute(() -> {
                    check(
                            core(state.match).queries().buildings().stream()
                                            .filter(b -> b.template().value().equals("strategos:building/civic_centre"))
                                            .count()
                                    == 2,
                            "the scenario's two centres");
                    var counters = StrategosServer.get().net().counters();
                    int before = counters.violations("strategos-skirm");
                    int[] units = core(state.match).queries().unitHandles();
                    viewer.send(dev.strategos.mod.server.net.payload.CommandsPayload.of(
                            new dev.strategos.core.protocol.CommandBatch(
                                    1,
                                    java.util.List.of(new dev.strategos.core.protocol.Move(
                                            dev.strategos.core.protocol.UnitSet.of(units[0]),
                                            new dev.strategos.core.shared.Vec2d(8.5, 8.5),
                                            dev.strategos.core.protocol.QueueMode.REPLACE,
                                            0)))));
                    check(
                            counters.violations("strategos-skirm") == before + 1 && !viewer.disconnected(),
                            "the observer's command was not dropped as one violation");
                    viewer.close();
                    registry.dispose(state.match.id());
                })
                .thenSucceed();
    }

    /**
     * M5 T15: {@code strategos:battle_at_the_ford} set up on the proving ground leaves each faction its centre, barracks
     * and five workers, 24 spearmen, 20 archers and 16 horsemen (60 soldiers), the second faction seated with the battle
     * bot, which commands within 300 ticks.
     */
    @StrategosTest(batch = "map_battle", solo = true, timeoutTicks = 40_000)
    public static void battleAtTheFordLoads(GameTestHelper h) {
        MatchRuntime rt = provingGround(h, BATTLE_LANE, 0);
        MapManifest m = manifest(h);
        var state = new Object() {
            boolean applied;
            boolean botSeated;
            int botCommands;
        };
        rt.addListener(out -> out.events().forEach(e -> {
            if (e instanceof dev.strategos.core.sim.CommandResult r
                    && !r.issuer().isAdmin()
                    && r.issuer().value() == 1) {
                state.botCommands++;
            }
        }));
        h.onEachTick(() -> {
            if (rt.lifecycle() == MatchLifecycle.PREPARING || state.applied) {
                return;
            }
            check(rt.lifecycle() == MatchLifecycle.RUNNING, "the match is " + rt.lifecycle());
            state.applied = true;
            var server = h.getLevel().getServer();
            var id = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("strategos", "battle_at_the_ford");
            check(
                    dev.strategos.mod.server.content.Scenarios.list(server).contains(id),
                    "the scenario is not listed for /strategos match scenario");
            state.botSeated = dev.strategos.mod.server.content.Scenarios.apply(
                            server,
                            rt,
                            dev.strategos.mod.server.content.Scenarios.load(server, id),
                            m.startSlots(),
                            core(rt).queries().templates())
                    .stream()
                    .anyMatch(c -> c instanceof dev.strategos.core.protocol.SetAi ai
                            && ai.faction().value() == 1
                            && ai.profile().equals("battle"));
        });
        h.startSequence()
                .thenWaitUntil(() -> check(state.applied, "the scenario is not applied yet"))
                .thenExecuteAfter(10, () -> {
                    var q = core(rt).queries();
                    check(state.botSeated, "the battle bot is not seated in slot 1");
                    for (int f = 0; f < 2; f++) {
                        int faction = f;
                        java.util.Map<String, Integer> census = new java.util.TreeMap<>();
                        for (int handle : q.unitHandlesOf(new FactionSlot(faction))) {
                            census.merge(
                                    Objects.requireNonNull(q.unit(handle))
                                            .template()
                                            .value(),
                                    1,
                                    Integer::sum);
                        }
                        check(
                                census.equals(java.util.Map.of(
                                        "strategos:unit/infantry", 24,
                                        "strategos:unit/archer", 20,
                                        "strategos:unit/horseman", 16,
                                        "strategos:unit/worker", 5)),
                                "faction " + f + " holds " + census);
                        check(
                                q.buildings().stream()
                                                .filter(b -> b.faction() == faction)
                                                .count()
                                        == 2,
                                "faction " + f + " has no centre and barracks");
                    }
                })
                .thenWaitUntil(() -> check(state.botCommands > 0, "the bot has commanded nothing yet"))
                .thenExecute(() -> StrategosServer.get().matches().dispose(rt.id()))
                .thenSucceed();
    }

    /** A proving-ground match in the test's lane east of it, {@code dz} blocks along Z, its band from the test's floor. */
    static MatchRuntime provingGround(GameTestHelper h, int lane, int dz) {
        return provingGround(h, lane, dz, false);
    }

    /** As {@link #provingGround(GameTestHelper, int, int)}, with a saved blob if {@code persistent}. */
    static MatchRuntime provingGround(GameTestHelper h, int lane, int dz, boolean persistent) {
        return provingGround(h, lane, dz, persistent, PROVING_GROUND);
    }

    /** As {@link #provingGround(GameTestHelper, int, int, boolean)} for the map package {@code map}, a proving ground's. */
    static MatchRuntime provingGround(GameTestHelper h, int lane, int dz, boolean persistent, ResourceLocation map) {
        MapManifest m = MapPackageLoader.load(h.getLevel().getServer(), map).manifest();
        BlockPos corner = h.absolutePos(BlockPos.ZERO);
        BlockPos origin = new BlockPos(corner.getX() + lane * FAR, corner.getY(), corner.getZ() + dz);
        MatchSpace space = new MatchSpace(
                h.getLevel().dimension(), origin, m.sizeX(), m.sizeZ(), origin.getY(), origin.getY() + m.height() - 1);
        MatchOptions options = MatchFixture.options(SimHarness.DEFAULT_SEED, h)
                .withMap(map, origin.getY() + m.startSlots().get(0).y())
                .withPersistent(persistent);
        return MatchFixture.create(h, space, options);
    }

    /** A four-faction proving ground for PERF-10, under fog and with save costs enabled. */
    static MatchRuntime multiplayerPerfGround(GameTestHelper h, int lane, int factions) {
        MapManifest m = manifest(h);
        BlockPos corner = h.absolutePos(BlockPos.ZERO);
        var origin = new BlockPos(corner.getX() + lane * FAR, corner.getY(), corner.getZ());
        var space = new MatchSpace(
                h.getLevel().dimension(), origin, m.sizeX(), m.sizeZ(), origin.getY(), origin.getY() + m.height() - 1);
        var play = MatchFixture.fogOptions(SimHarness.DEFAULT_SEED, h)
                .withMap(
                        PROVING_GROUND,
                        origin.getY() + m.startSlots().getFirst().y())
                .withPersistent(true);
        return MatchFixture.create(
                h,
                space,
                new MatchOptions(
                        play.seed(),
                        factions,
                        play.persistent(),
                        play.source(),
                        play.faultPolicy(),
                        play.metrics(),
                        play.flatFloorY(),
                        play.map(),
                        play.play()));
    }

    static MapManifest manifest(GameTestHelper h) {
        return MapPackageLoader.load(h.getLevel().getServer(), PROVING_GROUND).manifest();
    }

    /**
     * A first-skirmish match (MAP-02) in the test's lane east of it, a skirmish's rules: fog and no victory rule, so it
     * cannot end by itself, with a saved blob if {@code persistent}.
     */
    static MatchRuntime firstSkirmish(GameTestHelper h, int lane, boolean persistent) {
        return firstSkirmish(h, lane, persistent, 2);
    }

    /** MAP-02 with {@code factions} seated: PERF-16's four sit two on the map's starts and two beside them. */
    static MatchRuntime firstSkirmish(GameTestHelper h, int lane, boolean persistent, int factions) {
        return skirmish(h, FIRST_SKIRMISH, lane, persistent, factions);
    }

    /** MAP-03 with its four seats (PERF-11), under a skirmish's rules as above. */
    static MatchRuntime teamSkirmish(GameTestHelper h, int lane, boolean persistent) {
        return skirmish(h, TEAM_SKIRMISH, lane, persistent, 4);
    }

    /** The lake map with its four seats (PERF-18), under a skirmish's rules as above. */
    static MatchRuntime lakeside(GameTestHelper h, int lane, boolean persistent) {
        return skirmish(h, NavalPathTests.LAKESIDE, lane, persistent, 4);
    }

    static MapManifest lakesideManifest(GameTestHelper h) {
        return MapPackageLoader.load(h.getLevel().getServer(), NavalPathTests.LAKESIDE)
                .manifest();
    }

    private static MatchRuntime skirmish(
            GameTestHelper h, ResourceLocation map, int lane, boolean persistent, int factions) {
        MapManifest m = MapPackageLoader.load(h.getLevel().getServer(), map).manifest();
        BlockPos corner = h.absolutePos(BlockPos.ZERO);
        BlockPos origin = new BlockPos(corner.getX() + lane * FAR, corner.getY(), corner.getZ());
        MatchSpace space = new MatchSpace(
                h.getLevel().dimension(), origin, m.sizeX(), m.sizeZ(), origin.getY(), origin.getY() + m.height() - 1);
        MatchOptions options = MatchFixture.fogOptions(SimHarness.DEFAULT_SEED, h)
                .withMap(map, origin.getY() + m.startSlots().get(0).y())
                .withPersistent(persistent);
        if (factions != options.factions()) {
            options = new MatchOptions(
                    options.seed(),
                    factions,
                    options.persistent(),
                    options.source(),
                    options.faultPolicy(),
                    options.metrics(),
                    options.flatFloorY(),
                    options.map(),
                    options.play());
        }
        return MatchFixture.create(h, space, options);
    }

    static MapManifest teamSkirmishManifest(GameTestHelper h) {
        return MapPackageLoader.load(h.getLevel().getServer(), TEAM_SKIRMISH).manifest();
    }

    static MapManifest firstSkirmishManifest(GameTestHelper h) {
        return MapPackageLoader.load(h.getLevel().getServer(), FIRST_SKIRMISH).manifest();
    }

    @StrategosTest(batch = "map_generated_dense_population", solo = true, timeoutTicks = 10_000)
    public static void densePopulationDrainsBeforeRunningAndRequiresItsLaunchSnapshot(GameTestHelper h) {
        var registry = StrategosServer.get().matches();
        List<MapObject> treasures = new ArrayList<>();
        TemplateId cache = new TemplateId("strategos:treasure/iron_cache");
        for (int i = 0; i < 257; i++) {
            treasures.add(new MapObject(cache, 2 + i % 16, 1, 2 + i / 16));
        }
        MatchRuntime rt = populationFixture(h, POPULATION_LANE, new MapPopulation(List.of(), treasures), true);
        CompoundTag tickZero = Objects.requireNonNull(rt.data())
                .save(new CompoundTag(), h.getLevel().registryAccess());
        List<Integer> populations = new ArrayList<>();
        rt.addListener(out -> {
            if (rt.lifecycle() == MatchLifecycle.PREPARING) {
                populations.add(core(rt).queries().treasures().size());
            }
        });
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "populating"))
                .thenExecute(() -> {
                    h.assertTrue(rt.lifecycle() == MatchLifecycle.RUNNING, "population failed: " + rt.faultMessage());
                    h.assertTrue(populations.equals(List.of(256, 257)), "unexpected population steps: " + populations);
                    MatchRecord running = Objects.requireNonNull(registry.record(rt.id()));
                    h.assertTrue(
                            running.minimumSnapshotTick() == 2,
                            "registry launch tick: " + running.minimumSnapshotTick());
                    registry.unload(rt.id());
                    MatchRuntime stale = registry.restore(h.getLevel(), running, MatchData.load(rt.id(), tickZero));
                    h.assertTrue(stale.lifecycle() == MatchLifecycle.FAULTED, "restored a pre-launch tick-zero blob");
                    h.assertTrue(stale.core() == null, "the stale snapshot acquired a live core");
                    registry.dispose(stale.id());
                })
                .thenSucceed();
    }

    @StrategosTest(batch = "map_generated_deposit_height", solo = true, timeoutTicks = 10_000)
    public static void depositWithIncorrectManifestHeightFailsBeforePopulationEffects(GameTestHelper h) {
        MapObject deposit = new MapObject(MapPopulation.DEFAULT_QUARRY, 16, 2, 16);
        MatchRuntime rt =
                populationFixture(h, POPULATION_BAD_Y_LANE, new MapPopulation(List.of(deposit), List.of()), false);
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "importing"))
                .thenExecute(() -> {
                    h.assertTrue(rt.lifecycle() == MatchLifecycle.FAULTED, "the deposit moved to the terrain's height");
                    h.assertTrue(rt.tick() == 0, "incorrect support reached the core command phase");
                    h.assertTrue(depositNodes(core(rt)).isEmpty(), "invalid height created a deposit");
                    StrategosServer.get().matches().dispose(rt.id());
                })
                .thenSucceed();
    }

    private static MatchRuntime populationFixture(
            GameTestHelper h, int lane, MapPopulation population, boolean persistent) {
        ServerLevel level = h.getLevel();
        BlockPos origin = h.absolutePos(BlockPos.ZERO).offset(FAR * lane, 24, 0);
        int size = 32;
        int height = 12;
        List<MapTile.Placed> blocks = new ArrayList<>();
        for (int x = 0; x < size; x++) {
            for (int z = 0; z < size; z++) {
                blocks.add(new MapTile.Placed(x, 0, z, stone()));
            }
        }
        var id = Ids.id("test_population_" + lane);
        MapManifest manifest = new MapManifest(
                id.toString(),
                size,
                size,
                origin.getY(),
                height,
                "minecraft:air",
                size,
                List.of("minecraft:air", "minecraft:stone"),
                List.of(new StartSlot(1, 1, 1, 0), new StartSlot(30, 1, 30, 0)),
                Map.of(),
                1,
                TerrainHash.of(size, size, height, (x, y, z) -> y == 0 ? 1 : 0),
                List.of(),
                List.of(),
                population,
                Optional.empty());
        MapPackage map = new MapPackage(
                manifest,
                List.of(blocks),
                Blocks.AIR.defaultBlockState(),
                List.of(Blocks.AIR.defaultBlockState(), stone()));
        MatchSpace space =
                new MatchSpace(level.dimension(), origin, size, size, origin.getY(), origin.getY() + height - 1);
        MatchOptions options = MatchFixture.options(SimHarness.DEFAULT_SEED, h)
                .withPersistent(persistent)
                .withMap(id, origin.getY() + 1);
        return StrategosServer.get().matches().create(level, space, options, map);
    }

    private static BlockState stone() {
        return Blocks.STONE.defaultBlockState();
    }

    private static BlockState planks() {
        return Blocks.OAK_PLANKS.defaultBlockState();
    }

    private static BlockState fence(int x) {
        return Blocks.OAK_FENCE
                .defaultBlockState()
                .setValue(FenceBlock.WEST, x > 2)
                .setValue(FenceBlock.EAST, x < 13);
    }
}
