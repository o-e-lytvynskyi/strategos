package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;

import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.TerrainHash;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.gametest.GameTestTickets;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.gametest.net.MockViewer;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.content.MapPackage;
import dev.strategos.mod.server.content.MapTile;
import dev.strategos.mod.server.match.MapImporter;
import dev.strategos.mod.server.match.MapImports;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.world.BlockWriter;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.server.level.Ticket;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * MAP-08 (M14 T3): verifies that {@link MapImporter} writes chunk sections directly, routes block-entity and POI cells
 * through the per-block {@link BlockWriter} path, respects the writer/import budgets, waits for unloaded chunks under
 * {@code MapImports} region tickets, lights each chunk once, and resends chunks to tracking viewers.
 */
public final class MapImportLightTests {
    private static final int FAR = 2_048;
    private static final int END_LIT_LANE = 60;
    private static final int WRITES_LANE = 61;
    private static final int BE_POI_LANE = 62;
    private static final int BUDGET_LANE = 63;
    private static final int UNLOADED_LANE = 64;
    private static final int OVERLAP_LANE = 65;
    private static final int FAIL_LANE = 66;
    private static final int SIZE = 48;
    private static final int HEIGHT = 24;
    private static final int TILE_SIZE = 16;

    private MapImportLightTests() {}

    @StrategosTest(batch = "default", timeoutTicks = 2_000)
    public static void importEndsLit(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        StrategosServer server = StrategosServer.get();
        BlockPos origin = h.absolutePos(BlockPos.ZERO).offset(END_LIT_LANE * FAR, 0, 0);
        MapPackage pkg = litTestPackage();
        List<BlockPos> samples = sampleCells(origin);
        check(samples.size() >= 50, "expected ~50 sample cells, got " + samples.size());

        List<ChunkPos> chunks = chunksFor(origin, SIZE, SIZE);
        var state = new Object() {
            @Nullable MockViewer viewer;

            @Nullable MapImporter importer;

            int packetsBefore;
            final int[] skyAfterImport = new int[samples.size()];
            final int[] blockAfterImport = new int[samples.size()];
            final List<CompletableFuture<?>> relightWaits = new ArrayList<>();
        };
        onEnd(h, () -> {
            if (state.viewer != null) {
                state.viewer.close();
                state.viewer = null;
            }
            chunks.forEach(c -> GameTestTickets.release(level, c));
        });

        chunks.forEach(c -> GameTestTickets.force(level, c));
        state.viewer =
                MockViewer.join(level, "maplight", origin.getX() + 24.0, origin.getY() + 8.0, origin.getZ() + 24.0, 3);

        h.startSequence()
                .thenWaitUntil(() -> {
                    MockViewer viewer = Objects.requireNonNull(state.viewer);
                    viewer.poll();
                    check(viewer.chunks().containsAll(chunks), "waiting for viewer to receive initial chunks");
                })
                .thenExecute(() -> {
                    MockViewer viewer = Objects.requireNonNull(state.viewer);
                    state.packetsBefore = viewer.capture()
                            .of(ClientboundLevelChunkWithLightPacket.class)
                            .size();
                    state.importer = new MapImporter(level, pkg, origin, 0, server.writer());
                })
                .thenWaitUntil(() -> {
                    MockViewer viewer = Objects.requireNonNull(state.viewer);
                    viewer.poll();
                    MapImporter importer = Objects.requireNonNull(state.importer);
                    check(importer.step(), "waiting for map import and light");
                })
                .thenWaitUntil(() -> {
                    MockViewer viewer = Objects.requireNonNull(state.viewer);
                    viewer.poll();
                    check(!level.getLightEngine().hasLightWork(), "waiting for level light work to settle");
                })
                .thenExecute(() -> {
                    MapImporter importer = Objects.requireNonNull(state.importer);
                    check(
                            pkg.manifest().terrainHash().equals(importer.hash()),
                            "imported terrain hash " + importer.hash() + " != "
                                    + pkg.manifest().terrainHash());
                    // Absolute light anchors: under roofed room, at glowstone, and next to glowstone.
                    int roofSky = level.getBrightness(LightLayer.SKY, origin.offset(9, 4, 9));
                    check(roofSky < 15, "expected sky < 15 under roof, got " + roofSky);
                    int atGlowstone = level.getBrightness(LightLayer.BLOCK, origin.offset(24, 3, 12));
                    check(atGlowstone == 15, "expected block light 15 at glowstone, got " + atGlowstone);
                    int nextGlowstone = level.getBrightness(LightLayer.BLOCK, origin.offset(25, 3, 12));
                    check(nextGlowstone == 14, "expected block light 14 next to glowstone, got " + nextGlowstone);

                    for (int i = 0; i < samples.size(); i++) {
                        BlockPos pos = samples.get(i);
                        state.skyAfterImport[i] = level.getBrightness(LightLayer.SKY, pos);
                        state.blockAfterImport[i] = level.getBrightness(LightLayer.BLOCK, pos);
                    }
                    // Force a vanilla per-block relight across the imported box as the ground-truth oracle.
                    ThreadedLevelLightEngine light = level.getChunkSource().getLightEngine();
                    for (int x = 0; x < SIZE; x++) {
                        for (int z = 0; z < SIZE; z++) {
                            for (int y = 0; y < HEIGHT; y++) {
                                light.checkBlock(origin.offset(x, y, z));
                            }
                        }
                    }
                    for (ChunkPos chunk : chunks) {
                        state.relightWaits.add(light.waitForPendingTasks(chunk.x, chunk.z));
                    }
                    light.tryScheduleUpdate();
                })
                .thenWaitUntil(() -> {
                    MockViewer viewer = Objects.requireNonNull(state.viewer);
                    viewer.poll();
                    level.getChunkSource().getLightEngine().tryScheduleUpdate();
                    check(
                            state.relightWaits.stream().allMatch(CompletableFuture::isDone)
                                    && !level.getLightEngine().hasLightWork(),
                            "waiting for vanilla relight");
                    int packetsAfter = viewer.capture()
                            .of(ClientboundLevelChunkWithLightPacket.class)
                            .size();
                    check(
                            packetsAfter > state.packetsBefore,
                            "expected resent chunk packets after import, before=" + state.packetsBefore + ", after="
                                    + packetsAfter);
                })
                .thenExecute(() -> {
                    try {
                        for (int i = 0; i < samples.size(); i++) {
                            BlockPos pos = samples.get(i);
                            int vanillaSky = level.getBrightness(LightLayer.SKY, pos);
                            int vanillaBlock = level.getBrightness(LightLayer.BLOCK, pos);
                            check(
                                    state.skyAfterImport[i] == vanillaSky,
                                    "sky light mismatch at " + pos + ": imported=" + state.skyAfterImport[i]
                                            + ", vanilla=" + vanillaSky);
                            check(
                                    state.blockAfterImport[i] == vanillaBlock,
                                    "block light mismatch at " + pos + ": imported=" + state.blockAfterImport[i]
                                            + ", vanilla=" + vanillaBlock);
                        }
                    } finally {
                        if (state.viewer != null) {
                            state.viewer.close();
                            state.viewer = null;
                        }
                        chunks.forEach(c -> GameTestTickets.release(level, c));
                    }
                })
                .thenSucceed();
    }

    /**
     * Runs in its own GameTest batch so no concurrent test's light work interferes with the assertion right after
     * section writes. True contract: every chunk written through sections gets no per-block light work on its writes,
     * receives exactly one {@code lightChunk} request after its writes, and keeps total reset/status/light requests
     * within {@code <= 2 * sections + 3}; chunks written only per-block (BE/POI cells, zero section cells) receive
     * zero {@code lightChunk} requests and are lit by vanilla's per-block {@code setBlock}/{@code checkBlock} path.
     */
    @StrategosTest(batch = "import_light_writes", solo = true, timeoutTicks = 2_000)
    public static void writesPerChunk(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockWriter writer = StrategosServer.get().writer();
        BlockPos origin = h.absolutePos(BlockPos.ZERO).offset(WRITES_LANE * FAR, 0, 0);
        MapPackage pkg = litTestPackage();
        List<ChunkPos> chunks = chunksFor(origin, SIZE, SIZE);

        BlockPos rawPerBlockOrigin = h.absolutePos(BlockPos.ZERO).offset(WRITES_LANE * FAR, 0, 128);
        BlockPos perBlockOrigin =
                new BlockPos(rawPerBlockOrigin.getX() & ~15, rawPerBlockOrigin.getY(), rawPerBlockOrigin.getZ() & ~15);
        ChunkPos sectionChunk = new ChunkPos(perBlockOrigin);
        ChunkPos perBlockChunk = new ChunkPos(sectionChunk.x + 1, sectionChunk.z);
        List<ChunkPos> perBlockChunks = List.of(sectionChunk, perBlockChunk);
        MapPackage perBlockPkg = perBlockOnlyPackage();

        List<ChunkPos> allChunks = new ArrayList<>(chunks.size() + perBlockChunks.size());
        allChunks.addAll(chunks);
        allChunks.addAll(perBlockChunks);

        Set<ChunkPos> tracked = new HashSet<>(chunks);
        Set<ChunkPos> sectionWritten = new HashSet<>();
        Map<ChunkPos, Integer> requests = new HashMap<>();
        Map<ChunkPos, Integer> lightChunkRequests = new HashMap<>();
        List<String> observerErrors = new ArrayList<>();

        Runnable cleanup = () -> {
            writer.sections().observeSectionWrites(null);
            writer.sections().observeLightRequests(null);
            allChunks.forEach(c -> GameTestTickets.release(level, c));
        };
        onEnd(h, cleanup);

        allChunks.forEach(c -> GameTestTickets.force(level, c));
        var state = new Object() {
            @Nullable MapImporter importer;

            @Nullable MapImporter perBlockImporter;

            boolean checkFirstSectionLightClean = true;
        };

        h.startSequence()
                .thenWaitUntil(() -> {
                    for (ChunkPos cp : allChunks) {
                        check(
                                level.getChunkSource().getChunkNow(cp.x, cp.z) != null,
                                "waiting for forced chunk " + cp + " to load");
                    }
                    check(!level.getLightEngine().hasLightWork(), "waiting for initial chunk light to settle");
                })
                .thenExecute(() -> {
                    // Never throw GameTestAssertException from observers invoked inside thenWaitUntil:
                    // GameTestSequence catches it as "not ready" and would skip a popped PendingChunk.
                    writer.sections().observeSectionWrites(chunk -> {
                        if (!tracked.contains(chunk)) {
                            return;
                        }
                        boolean first = state.checkFirstSectionLightClean && sectionWritten.isEmpty();
                        sectionWritten.add(chunk);
                        if (first && level.getLightEngine().hasLightWork()) {
                            observerErrors.add(
                                    "light engine had pending per-block work after section writes for " + chunk);
                        }
                    });
                    writer.sections().observeLightRequests((chunk, kind) -> {
                        if (!tracked.contains(chunk)) {
                            return;
                        }
                        requests.merge(chunk, 1, Integer::sum);
                        if ("lightChunk".equals(kind)) {
                            if (!sectionWritten.contains(chunk)) {
                                observerErrors.add("lightChunk requested before section writes for " + chunk);
                            }
                            lightChunkRequests.merge(chunk, 1, Integer::sum);
                        }
                    });
                    state.importer = new MapImporter(level, pkg, origin, 0, writer);
                })
                .thenWaitUntil(
                        () -> check(Objects.requireNonNull(state.importer).step(), "waiting for section map import"))
                .thenExecute(() -> {
                    check(observerErrors.isEmpty(), "observer errors: " + observerErrors);
                    for (ChunkPos pos : chunks) {
                        check(sectionWritten.contains(pos), "expected section writes for imported chunk " + pos);
                        int lightCount = lightChunkRequests.getOrDefault(pos, 0);
                        check(
                                lightCount == 1,
                                "expected exactly 1 lightChunk request for section-written chunk " + pos + ", got "
                                        + lightCount);
                        int sections = level.getChunk(pos.x, pos.z).getSectionsCount();
                        int count = requests.getOrDefault(pos, 0);
                        // <= 2 * sections + 3 requests per chunk (reset per section, disable, wait, light).
                        int bound = 2 * sections + 3;
                        check(
                                count <= bound,
                                "chunk " + pos + " queued " + count + " light requests (limit " + bound + ")");
                    }
                })
                .thenWaitUntil(
                        () -> check(!level.getLightEngine().hasLightWork(), "waiting for light settle before BE test"))
                .thenExecute(() -> {
                    tracked.clear();
                    tracked.addAll(perBlockChunks);
                    sectionWritten.clear();
                    requests.clear();
                    lightChunkRequests.clear();
                    observerErrors.clear();
                    state.checkFirstSectionLightClean = true;
                    state.perBlockImporter = new MapImporter(level, perBlockPkg, perBlockOrigin, 0, writer);
                })
                .thenWaitUntil(() -> check(
                        Objects.requireNonNull(state.perBlockImporter).step(), "waiting for per-block-only map import"))
                .thenWaitUntil(() ->
                        check(!level.getLightEngine().hasLightWork(), "waiting for vanilla per-block light to settle"))
                .thenExecute(() -> {
                    try {
                        check(observerErrors.isEmpty(), "observer errors: " + observerErrors);
                        check(sectionWritten.contains(sectionChunk), "expected section writes for " + sectionChunk);
                        check(
                                lightChunkRequests.getOrDefault(sectionChunk, 0) == 1,
                                "expected 1 lightChunk request for " + sectionChunk + ", got "
                                        + lightChunkRequests.getOrDefault(sectionChunk, 0));
                        int sections =
                                level.getChunk(sectionChunk.x, sectionChunk.z).getSectionsCount();
                        int sectionBound = 2 * sections + 3;
                        int sectionTotal = requests.getOrDefault(sectionChunk, 0);
                        check(
                                sectionTotal <= sectionBound,
                                "chunk " + sectionChunk + " queued " + sectionTotal + " light requests (limit "
                                        + sectionBound + ")");

                        // Chunks written only per-block (BE/POI cells, 0 section cells) skip lightChunk and are lit
                        // by vanilla's per-block path (BlockWriter.enqueue -> level.setBlock -> checkBlock).
                        check(
                                !sectionWritten.contains(perBlockChunk),
                                "per-block-only chunk " + perBlockChunk + " must not run section write observer");
                        check(
                                lightChunkRequests.getOrDefault(perBlockChunk, 0) == 0,
                                "per-block-only chunk " + perBlockChunk + " must not queue lightChunk");
                        check(
                                requests.getOrDefault(perBlockChunk, 0) == 0,
                                "per-block-only chunk " + perBlockChunk + " queued section light requests: "
                                        + requests.getOrDefault(perBlockChunk, 0));
                        BlockPos beaconPos = perBlockOrigin.offset(16, 2, 0);
                        check(
                                blockEntityAt(level, beaconPos) instanceof BeaconBlockEntity,
                                "per-block beacon entity missing at " + beaconPos);
                        int atBeacon = level.getBrightness(LightLayer.BLOCK, beaconPos);
                        check(atBeacon == 15, "expected vanilla per-block light 15 at beacon, got " + atBeacon);
                        int nextBeacon = level.getBrightness(LightLayer.BLOCK, beaconPos.east());
                        check(
                                nextBeacon == 14,
                                "expected vanilla per-block light 14 next to beacon, got " + nextBeacon);
                    } finally {
                        cleanup.run();
                    }
                })
                .thenSucceed();
    }

    @StrategosTest(batch = "default", timeoutTicks = 2_000)
    public static void importOverBlockEntityAndPoi(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockWriter writer = StrategosServer.get().writer();
        BlockPos rawOrigin = h.absolutePos(BlockPos.ZERO).offset(BE_POI_LANE * FAR, 0, 0);
        BlockPos origin = new BlockPos(rawOrigin.getX() & ~15, rawOrigin.getY(), rawOrigin.getZ() & ~15);
        List<ChunkPos> chunks = chunksFor(origin, TILE_SIZE, TILE_SIZE);

        onEnd(h, () -> chunks.forEach(c -> GameTestTickets.release(level, c)));
        chunks.forEach(c -> GameTestTickets.force(level, c));

        BlockPos oldChest = origin.offset(2, 2, 2);
        BlockPos oldBedFoot = origin.offset(4, 2, 2);
        BlockPos oldBedHead = origin.offset(4, 2, 3);
        BlockPos newChest = origin.offset(8, 2, 8);

        level.setBlock(oldChest, Blocks.CHEST.defaultBlockState(), 3);
        level.setBlock(
                oldBedFoot,
                Blocks.RED_BED
                        .defaultBlockState()
                        .setValue(BedBlock.FACING, Direction.SOUTH)
                        .setValue(BedBlock.PART, BedPart.FOOT),
                3);
        level.setBlock(
                oldBedHead,
                Blocks.RED_BED
                        .defaultBlockState()
                        .setValue(BedBlock.FACING, Direction.SOUTH)
                        .setValue(BedBlock.PART, BedPart.HEAD),
                3);

        check(blockEntityAt(level, oldChest) instanceof ChestBlockEntity, "setup chest block entity missing");
        check(blockEntityAt(level, oldBedFoot) != null, "setup bed foot block entity missing");
        check(blockEntityAt(level, oldBedHead) != null, "setup bed head block entity missing");
        check(level.getPoiManager().getType(oldBedHead).isPresent(), "setup bed POI missing");

        MapPackage pkg = chestOverwritePackage(newChest.getX() - origin.getX(), 2, newChest.getZ() - origin.getZ());
        MapImporter importer = new MapImporter(level, pkg, origin, 0, writer);

        h.startSequence()
                .thenWaitUntil(() -> check(importer.step(), "waiting for block entity / POI import"))
                .thenExecute(() -> {
                    try {
                        check(blockEntityAt(level, oldChest) == null, "orphan chest block entity left at " + oldChest);
                        check(
                                blockEntityAt(level, oldBedFoot) == null,
                                "orphan bed foot block entity left at " + oldBedFoot);
                        check(
                                blockEntityAt(level, oldBedHead) == null,
                                "orphan bed head block entity left at " + oldBedHead);
                        check(
                                level.getPoiManager().getType(oldBedHead).isEmpty(),
                                "orphan bed POI left at " + oldBedHead);
                        check(level.getBlockState(newChest).is(Blocks.CHEST), "imported chest block missing");
                        check(
                                blockEntityAt(level, newChest) instanceof ChestBlockEntity,
                                "imported chest block entity missing at " + newChest);
                        check(
                                pkg.manifest().terrainHash().equals(importer.hash()),
                                "imported terrain hash mismatch: " + importer.hash());
                    } finally {
                        chunks.forEach(c -> GameTestTickets.release(level, c));
                    }
                })
                .thenSucceed();
    }

    @StrategosTest(batch = "default", timeoutTicks = 2_000)
    public static void importWithRunningMatchPacedBySharedBudget(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        StrategosServer server = StrategosServer.get();
        BlockWriter writer = server.writer();
        BlockPos rawOrigin = h.absolutePos(BlockPos.ZERO).offset(BUDGET_LANE * FAR, 0, 0);
        BlockPos origin = new BlockPos(rawOrigin.getX() & ~15, rawOrigin.getY(), rawOrigin.getZ() & ~15);
        int size = 32; // 2 x 2 = 4 chunks
        List<ChunkPos> chunks = chunksFor(origin, size, size);
        Set<ChunkPos> tracked = new HashSet<>(chunks);
        Map<Long, Set<ChunkPos>> chunksPerTick = new HashMap<>();

        MatchRuntime match = MatchFixture.create(h, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        var state = new Object() {
            @Nullable MapImporter importer;
        };
        onEnd(h, () -> {
            writer.observe(null);
            chunks.forEach(c -> GameTestTickets.release(level, c));
        });

        chunks.forEach(c -> GameTestTickets.force(level, c));
        MapPackage pkg = uniformPackage("strategos:import_budget_test", size, 8);

        h.startSequence()
                .thenWaitUntil(() ->
                        check(match.lifecycle() == MatchLifecycle.RUNNING, "waiting for running match before import"))
                .thenExecute(() -> {
                    writer.observe((lvl, tick, site, pos, writtenState) -> {
                        if (lvl.equals(level) && site.match() == 0 && site.site() >= MapImporter.SITE_BASE) {
                            ChunkPos cp = new ChunkPos(pos);
                            if (tracked.contains(cp)) {
                                chunksPerTick
                                        .computeIfAbsent(tick, k -> new HashSet<>())
                                        .add(cp);
                            }
                        }
                    });
                    state.importer = new MapImporter(level, pkg, origin, 0, writer);
                })
                .thenWaitUntil(
                        () -> check(Objects.requireNonNull(state.importer).step(), "waiting for budget-paced import"))
                .thenExecute(() -> {
                    try {
                        MapImporter importer = Objects.requireNonNull(state.importer);
                        check(
                                pkg.manifest().terrainHash().equals(importer.hash()),
                                "budget-paced import hash mismatch: " + importer.hash());
                        // With writerBudget (64) < cells per chunk (512+), each write tick writes 1 chunk (one chunk
                        // min).
                        check(
                                chunksPerTick.size() == chunks.size(),
                                "expected " + chunks.size() + " ticks, got " + chunksPerTick.size());
                        for (Map.Entry<Long, Set<ChunkPos>> e : chunksPerTick.entrySet()) {
                            check(
                                    e.getValue().size() <= 1,
                                    "tick " + e.getKey() + " wrote "
                                            + e.getValue().size() + " chunks under shared budget");
                        }
                    } finally {
                        writer.observe(null);
                        chunks.forEach(c -> GameTestTickets.release(level, c));
                    }
                })
                .thenSucceed();
    }

    @StrategosTest(batch = "default", timeoutTicks = 2_000)
    public static void importIntoUnloadedChunksViaMapImports(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        StrategosServer server = StrategosServer.get();
        BlockPos rawOrigin = h.absolutePos(BlockPos.ZERO).offset(UNLOADED_LANE * FAR, 0, 0);
        BlockPos origin = new BlockPos(rawOrigin.getX() & ~15, rawOrigin.getY(), rawOrigin.getZ() & ~15);
        int size = 32;
        List<ChunkPos> chunks = chunksFor(origin, size, size);
        for (ChunkPos cp : chunks) {
            check(
                    level.getChunkSource().getChunkNow(cp.x, cp.z) == null,
                    "expected chunk " + cp + " to start unloaded");
        }

        MapPackage pkg = uniformPackage("strategos:import_unloaded_test", size, 6);
        var state = new Object() {
            @Nullable MapImporter importer;
        };
        onEnd(h, () -> server.mapImports().cancel(state.importer));

        h.startSequence()
                .thenExecute(() -> state.importer =
                        server.mapImports().start(new MapImporter(level, pkg, origin, 0, server.writer())))
                .thenWaitUntil(() -> {
                    MapImporter importer = Objects.requireNonNull(state.importer);
                    check(importer.hash() != null, "waiting for unloaded-chunk import via MapImports");
                })
                .thenExecute(() -> {
                    MapImporter importer = Objects.requireNonNull(state.importer);
                    check(
                            !server.mapImports().running().contains(importer),
                            "completed import still registered in MapImports");
                    for (ChunkPos cp : chunks) {
                        check(
                                !hasMapImportTicket(level, cp),
                                "strategos:map_import ticket remained on " + cp + " after import");
                    }
                    check(
                            pkg.manifest().terrainHash().equals(importer.hash()),
                            "unloaded-chunk import hash mismatch: " + importer.hash());
                    for (int x = 0; x < size; x++) {
                        for (int z = 0; z < size; z++) {
                            for (int y = 0; y < 4; y++) {
                                BlockState at = level.getBlockState(origin.offset(x, y, z));
                                check(
                                        at.is(Blocks.STONE),
                                        "expected stone at (" + x + "," + y + "," + z + "), got " + at);
                            }
                        }
                    }
                })
                .thenSucceed();
    }

    @StrategosTest(batch = "default", timeoutTicks = 2_000)
    public static void overlappingImportsKeepAndReleaseTickets(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        StrategosServer server = StrategosServer.get();
        BlockPos rawOrigin = h.absolutePos(BlockPos.ZERO).offset(OVERLAP_LANE * FAR, 0, 0);
        BlockPos origin = new BlockPos(rawOrigin.getX() & ~15, rawOrigin.getY(), rawOrigin.getZ() & ~15);
        ChunkPos sharedChunk = new ChunkPos(origin);
        List<ChunkPos> largeChunks = chunksFor(origin, 64, 64);

        MapPackage smallPkg = uniformPackage("strategos:import_overlap_small", 16, 6, 4);
        MapPackage largePkg = uniformPackage("strategos:import_overlap_large", 64, 10, 8);

        var state = new Object() {
            @Nullable MapImporter small;

            @Nullable MapImporter large;
        };
        onEnd(h, () -> {
            server.mapImports().cancel(state.small);
            server.mapImports().cancel(state.large);
        });

        h.startSequence()
                .thenExecute(() -> {
                    state.small =
                            server.mapImports().start(new MapImporter(level, smallPkg, origin, 0, server.writer()));
                    state.large =
                            server.mapImports().start(new MapImporter(level, largePkg, origin, 0, server.writer()));
                    check(hasMapImportTicket(level, sharedChunk), "missing initial strategos:map_import ticket");
                })
                .thenWaitUntil(() -> {
                    MapImporter small = Objects.requireNonNull(state.small);
                    check(small.hash() != null, "waiting for small overlapping import to finish");
                })
                .thenExecute(() -> {
                    MapImporter small = Objects.requireNonNull(state.small);
                    MapImporter large = Objects.requireNonNull(state.large);
                    check(
                            !server.mapImports().running().contains(small),
                            "finished small import still registered in MapImports");
                    check(
                            large.hash() == null
                                    && server.mapImports().running().contains(large),
                            "expected large overlapping import to still be running when small finished");
                    check(
                            hasMapImportTicket(level, sharedChunk),
                            "strategos:map_import ticket dropped on shared chunk " + sharedChunk
                                    + " while overlapping import still running");
                })
                .thenWaitUntil(() -> {
                    MapImporter large = Objects.requireNonNull(state.large);
                    check(large.hash() != null, "waiting for large overlapping import to finish");
                })
                .thenExecute(() -> {
                    MapImporter large = Objects.requireNonNull(state.large);
                    check(
                            !server.mapImports().running().contains(large),
                            "finished large import still registered in MapImports");
                    check(
                            largePkg.manifest().terrainHash().equals(large.hash()),
                            "large overlapping import hash mismatch: " + large.hash());
                    for (ChunkPos cp : largeChunks) {
                        check(
                                !hasMapImportTicket(level, cp),
                                "strategos:map_import ticket remained on " + cp + " after overlapping imports");
                    }
                })
                .thenSucceed();
    }

    @StrategosTest(batch = "default", timeoutTicks = 2_000)
    public static void failedImportReportsFailureReleasesTicketsAndContinuesOtherImports(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        StrategosServer server = StrategosServer.get();
        BlockWriter writer = server.writer();
        BlockPos rawOrigin = h.absolutePos(BlockPos.ZERO).offset(FAIL_LANE * FAR, 0, 0);
        BlockPos failOrigin = new BlockPos(rawOrigin.getX() & ~15, rawOrigin.getY(), rawOrigin.getZ() & ~15);
        BlockPos okOrigin = failOrigin.offset(64, 0, 0);
        BlockPos directOrigin = failOrigin.offset(0, 0, 64);

        ChunkPos failChunk = new ChunkPos(failOrigin);
        ChunkPos directChunk = new ChunkPos(directOrigin);
        List<ChunkPos> okChunks = chunksFor(okOrigin, 32, 32);

        MapPackage failPkg = uniformPackage("strategos:import_fail_test", 16, 6, 4);
        MapPackage okPkg = uniformPackage("strategos:import_ok_sibling", 32, 6, 4);
        MapPackage directPkg = uniformPackage("strategos:import_direct_latch_test", 16, 6, 4);

        List<String> recordedFailures = new ArrayList<>();
        CommandSource recorder = new CommandSource() {
            @Override
            public void sendSystemMessage(Component component) {
                recordedFailures.add(component.getString());
            }

            @Override
            public boolean acceptsSuccess() {
                return false;
            }

            @Override
            public boolean acceptsFailure() {
                return true;
            }

            @Override
            public boolean shouldInformAdmins() {
                return false;
            }
        };
        CommandSourceStack source = new CommandSourceStack(
                recorder,
                Vec3.atCenterOf(failOrigin),
                Vec2.ZERO,
                level,
                2,
                "map-import-test",
                Component.literal("map-import-test"),
                level.getServer(),
                null);

        var state = new Object() {
            @Nullable MapImporter failing;

            @Nullable MapImporter healthy;
        };
        onEnd(h, () -> {
            writer.sections().observeSectionWrites(null);
            GameTestTickets.release(level, directChunk);
            server.mapImports().cancel(state.failing);
            server.mapImports().cancel(state.healthy);
        });

        GameTestTickets.force(level, directChunk);

        h.startSequence()
                .thenWaitUntil(() -> check(
                        level.getChunkSource().getChunkNow(directChunk.x, directChunk.z) != null,
                        "waiting for direct latch chunk " + directChunk))
                .thenExecute(() -> {
                    writer.sections().observeSectionWrites(pos -> {
                        if (pos.equals(directChunk)) {
                            throw new IllegalStateException("injected direct failure");
                        }
                        if (pos.equals(failChunk)) {
                            throw new IllegalStateException("injected map import failure");
                        }
                    });
                    // Verify MapImporter latches the RuntimeException and never reports done on a later step().
                    MapImporter direct = new MapImporter(level, directPkg, directOrigin, 0, writer);
                    boolean firstThrew = false;
                    try {
                        direct.step();
                    } catch (IllegalStateException e) {
                        firstThrew = "injected direct failure".equals(e.getMessage());
                    }
                    check(firstThrew, "expected direct MapImporter.step() to throw injected failure");

                    boolean secondThrew = false;
                    try {
                        direct.step();
                    } catch (IllegalStateException e) {
                        secondThrew = "injected direct failure".equals(e.getMessage());
                    }
                    check(secondThrew, "expected subsequent MapImporter.step() to rethrow latched failure");
                    check(direct.hash() == null, "failed MapImporter must never produce a hash");
                    GameTestTickets.release(level, directChunk);

                    state.failing =
                            server.mapImports().start(new MapImporter(level, failPkg, failOrigin, 0, writer), source);
                    state.healthy = server.mapImports().start(new MapImporter(level, okPkg, okOrigin, 0, writer));
                    check(
                            hasMapImportTicket(level, failChunk),
                            "expected strategos:map_import ticket while failing import is active");
                })
                .thenWaitUntil(() -> {
                    MapImporter healthy = Objects.requireNonNull(state.healthy);
                    check(healthy.hash() != null, "waiting for healthy sibling import to complete");
                })
                .thenExecute(() -> {
                    try {
                        MapImporter failing = Objects.requireNonNull(state.failing);
                        MapImporter healthy = Objects.requireNonNull(state.healthy);
                        check(failing.hash() == null, "failed import unexpectedly reported hash " + failing.hash());
                        check(
                                !server.mapImports().running().contains(failing),
                                "failed import still registered in MapImports");
                        check(
                                !server.mapImports().running().contains(healthy),
                                "completed sibling import still registered in MapImports");
                        check(
                                okPkg.manifest().terrainHash().equals(healthy.hash()),
                                "healthy sibling import hash mismatch: " + healthy.hash());
                        check(
                                !hasMapImportTicket(level, failChunk),
                                "strategos:map_import ticket remained on failed chunk " + failChunk);
                        for (ChunkPos cp : okChunks) {
                            check(
                                    !hasMapImportTicket(level, cp),
                                    "strategos:map_import ticket remained on healthy chunk " + cp);
                        }
                        check(
                                recordedFailures.stream()
                                        .anyMatch(msg ->
                                                msg.contains(failPkg.manifest().id())
                                                        && msg.contains("injected map import failure")),
                                "expected command source failure report with map id and message, got "
                                        + recordedFailures);
                    } finally {
                        writer.sections().observeSectionWrites(null);
                    }
                })
                .thenSucceed();
    }

    private static @Nullable BlockEntity blockEntityAt(ServerLevel level, BlockPos pos) {
        return Objects.requireNonNull(level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4))
                .getBlockEntities()
                .get(pos);
    }

    private static boolean hasMapImportTicket(ServerLevel level, ChunkPos pos) {
        try {
            Object manager = level.getChunkSource().chunkMap.getDistanceManager();
            Field field = DistanceManager.class.getDeclaredField("tickets");
            field.setAccessible(true);
            Object set = ((Map<?, ?>) field.get(manager)).get(pos.toLong());
            if (set == null) {
                return false;
            }
            for (Object ticket : (Iterable<?>) set) {
                if (MapImports.TICKET.equals(((Ticket<?>) ticket).getType())) {
                    return true;
                }
            }
            return false;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot read distance manager tickets", e);
        }
    }

    private static void onEnd(GameTestHelper h, Runnable cleanup) {
        h.testInfo.addListener(new GameTestListener() {
            @Override
            public void testStructureLoaded(GameTestInfo testInfo) {}

            @Override
            public void testPassed(GameTestInfo test, GameTestRunner runner) {
                cleanup.run();
            }

            @Override
            public void testFailed(GameTestInfo test, GameTestRunner runner) {
                cleanup.run();
            }

            @Override
            public void testAddedForRerun(GameTestInfo oldTest, GameTestInfo newTest, GameTestRunner runner) {}
        });
    }

    private static List<ChunkPos> chunksFor(BlockPos origin, int sizeX, int sizeZ) {
        List<ChunkPos> chunks = new ArrayList<>();
        int minX = origin.getX() >> 4;
        int maxX = (origin.getX() + sizeX - 1) >> 4;
        int minZ = origin.getZ() >> 4;
        int maxZ = (origin.getZ() + sizeZ - 1) >> 4;
        for (int cx = minX; cx <= maxX; cx++) {
            for (int cz = minZ; cz <= maxZ; cz++) {
                chunks.add(new ChunkPos(cx, cz));
            }
        }
        return chunks;
    }

    private static MapPackage chestOverwritePackage(int chestX, int chestY, int chestZ) {
        int size = TILE_SIZE;
        int height = 8;
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState chest = Blocks.CHEST.defaultBlockState();
        List<BlockState> palette = List.of(air, stone, chest);
        BlockState[][][] grid = new BlockState[size][height][size];
        List<MapTile.Placed> placed = new ArrayList<>();
        for (int x = 0; x < size; x++) {
            for (int z = 0; z < size; z++) {
                for (int y = 0; y < height; y++) {
                    BlockState s = y < 2 ? stone : air;
                    if (x == chestX && y == chestY && z == chestZ) {
                        s = chest;
                    }
                    grid[x][y][z] = s;
                    // Include y == 2 explicitly so pre-existing chests/beds at y == 2 are overwritten with air.
                    if (!s.isAir() || y == 2) {
                        placed.add(new MapTile.Placed(x, y, z, s));
                    }
                }
            }
        }
        String hash = TerrainHash.of(size, size, height, (x, y, z) -> {
            BlockState s = grid[x][y][z];
            return s.is(Blocks.CHEST) ? 2 : s.is(Blocks.STONE) ? 1 : 0;
        });
        MapManifest manifest = new MapManifest(
                "strategos:import_be_poi_test",
                size,
                size,
                0,
                height,
                "minecraft:stone",
                TILE_SIZE,
                List.of("minecraft:air", "minecraft:stone", "minecraft:chest"),
                List.of(),
                Map.of(),
                1,
                hash,
                List.of(),
                List.of(),
                MapPopulation.EMPTY,
                Optional.empty());
        return new MapPackage(manifest, List.of(placed), stone, palette);
    }

    private static MapPackage uniformPackage(String id, int size, int height) {
        return uniformPackage(id, size, height, 4);
    }

    private static MapPackage uniformPackage(String id, int size, int height, int stoneLayers) {
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        List<BlockState> palette = List.of(air, stone);
        int tilesX = size / TILE_SIZE;
        int tilesZ = size / TILE_SIZE;
        List<List<MapTile.Placed>> tiles = new ArrayList<>(tilesX * tilesZ);
        for (int j = 0; j < tilesZ; j++) {
            for (int i = 0; i < tilesX; i++) {
                List<MapTile.Placed> placed = new ArrayList<>();
                for (int lx = 0; lx < TILE_SIZE; lx++) {
                    for (int lz = 0; lz < TILE_SIZE; lz++) {
                        for (int y = 0; y < stoneLayers; y++) {
                            placed.add(new MapTile.Placed(lx, y, lz, stone));
                        }
                    }
                }
                tiles.add(placed);
            }
        }
        String hash = TerrainHash.of(size, size, height, (x, y, z) -> y < stoneLayers ? 1 : 0);
        MapManifest manifest = new MapManifest(
                id,
                size,
                size,
                0,
                height,
                "minecraft:stone",
                TILE_SIZE,
                List.of("minecraft:air", "minecraft:stone"),
                List.of(),
                Map.of(),
                1,
                hash,
                List.of(),
                List.of(),
                MapPopulation.EMPTY,
                Optional.empty());
        return new MapPackage(manifest, tiles, stone, palette);
    }

    /** 32x16 package with air base: tile (0,0) writes sections; tile (1,0) writes only a beacon via per-block path. */
    private static MapPackage perBlockOnlyPackage() {
        int sizeX = TILE_SIZE * 2;
        int sizeZ = TILE_SIZE;
        int height = 8;
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState beacon = Blocks.BEACON.defaultBlockState();
        List<BlockState> palette = List.of(air, stone, beacon);
        List<MapTile.Placed> sectionTile = new ArrayList<>();
        for (int lx = 0; lx < TILE_SIZE; lx++) {
            for (int lz = 0; lz < TILE_SIZE; lz++) {
                for (int y = 0; y < 2; y++) {
                    sectionTile.add(new MapTile.Placed(lx, y, lz, stone));
                }
            }
        }
        List<MapTile.Placed> perBlockTile = List.of(new MapTile.Placed(0, 2, 0, beacon));
        String hash = TerrainHash.of(sizeX, sizeZ, height, (x, y, z) -> {
            if (x < TILE_SIZE && y < 2) {
                return 1;
            }
            if (x == TILE_SIZE && y == 2 && z == 0) {
                return 2;
            }
            return 0;
        });
        MapManifest manifest = new MapManifest(
                "strategos:import_per_block_only_test",
                sizeX,
                sizeZ,
                0,
                height,
                "minecraft:air",
                TILE_SIZE,
                List.of("minecraft:air", "minecraft:stone", "minecraft:beacon"),
                List.of(),
                Map.of(),
                1,
                hash,
                List.of(),
                List.of(),
                MapPopulation.EMPTY,
                Optional.empty());
        return new MapPackage(manifest, List.of(sectionTile, perBlockTile), air, palette);
    }

    private static MapPackage litTestPackage() {
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
        BlockState planks = Blocks.OAK_PLANKS.defaultBlockState();
        BlockState leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
        BlockState water = Blocks.WATER.defaultBlockState();
        BlockState glowstone = Blocks.GLOWSTONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();

        BlockState[][][] grid = new BlockState[SIZE][HEIGHT][SIZE];
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                for (int y = 0; y < HEIGHT; y++) {
                    grid[x][y][z] = air;
                }
                int hill = (x >= 32 && z >= 32) ? 6 : 2;
                for (int y = 0; y < hill; y++) {
                    grid[x][y][z] = stone;
                }
                grid[x][hill][z] = grass;
            }
        }

        // Enclosed plank room with a doorway and a glowstone block inside (tests roof sky occlusion + block light).
        for (int x = 4; x <= 14; x++) {
            for (int z = 4; z <= 14; z++) {
                for (int y = 3; y <= 8; y++) {
                    boolean wall = x == 4 || x == 14 || z == 4 || z == 14;
                    boolean roof = y == 8;
                    if (roof || wall) {
                        grid[x][y][z] = planks;
                    }
                }
            }
        }
        grid[9][3][4] = air;
        grid[9][4][4] = air;
        grid[9][5][9] = glowstone;

        // Leaf canopy + overhang + outdoor emitter.
        for (int x = 20; x <= 28; x++) {
            for (int z = 20; z <= 28; z++) {
                grid[x][6][z] = leaves;
                grid[x][7][z] = leaves;
            }
        }
        grid[24][3][12] = glowstone;

        // Closed water basin.
        for (int x = 32; x <= 42; x++) {
            for (int z = 8; z <= 18; z++) {
                boolean rim = x == 32 || x == 42 || z == 8 || z == 18;
                grid[x][2][z] = rim ? stone : water;
            }
        }

        List<BlockState> paletteList = List.of(air, stone, grass, planks, leaves, water, glowstone);
        Map<BlockState, Integer> paletteIds = new HashMap<>();
        for (int i = 0; i < paletteList.size(); i++) {
            paletteIds.put(paletteList.get(i), i);
        }
        List<String> paletteNames = List.of(
                "minecraft:air",
                "minecraft:stone",
                "minecraft:grass_block",
                "minecraft:oak_planks",
                "minecraft:oak_leaves[persistent=true]",
                "minecraft:water",
                "minecraft:glowstone");

        int tilesX = SIZE / TILE_SIZE;
        int tilesZ = SIZE / TILE_SIZE;
        List<List<MapTile.Placed>> tiles = new ArrayList<>(tilesX * tilesZ);
        for (int j = 0; j < tilesZ; j++) {
            for (int i = 0; i < tilesX; i++) {
                List<MapTile.Placed> placed = new ArrayList<>();
                for (int lx = 0; lx < TILE_SIZE; lx++) {
                    for (int lz = 0; lz < TILE_SIZE; lz++) {
                        int gx = i * TILE_SIZE + lx;
                        int gz = j * TILE_SIZE + lz;
                        for (int y = 0; y < HEIGHT; y++) {
                            BlockState s = grid[gx][y][gz];
                            if (!s.isAir()
                                    || (gx >= 5 && gx <= 13 && gz >= 5 && gz <= 13 && y >= 3 && y <= 7)
                                    || (gx == 9 && gz == 4 && (y == 3 || y == 4))) {
                                placed.add(new MapTile.Placed(lx, y, lz, s));
                            }
                        }
                    }
                }
                tiles.add(placed);
            }
        }

        String hash =
                TerrainHash.of(SIZE, SIZE, HEIGHT, (x, y, z) -> Objects.requireNonNull(paletteIds.get(grid[x][y][z])));
        MapManifest manifest = new MapManifest(
                "strategos:import_light_test",
                SIZE,
                SIZE,
                0,
                HEIGHT,
                "minecraft:stone",
                TILE_SIZE,
                paletteNames,
                List.of(),
                Map.of(),
                1,
                hash,
                List.of(),
                List.of(),
                MapPopulation.EMPTY,
                Optional.empty());
        return new MapPackage(manifest, tiles, stone, paletteList);
    }

    private static List<BlockPos> sampleCells(BlockPos origin) {
        List<BlockPos> out = new ArrayList<>();
        // 1. Inside enclosed roofed room (varying distances from glowstone at (9, 5, 9))
        for (int x = 6; x <= 12; x += 2) {
            for (int z = 6; z <= 12; z += 2) {
                out.add(origin.offset(x, 4, z));
            }
        }
        out.add(origin.offset(9, 6, 9));
        out.add(origin.offset(9, 7, 9));
        // 2. Doorway / outside threshold
        out.add(origin.offset(9, 4, 4));
        out.add(origin.offset(9, 4, 3));
        out.add(origin.offset(9, 4, 2));
        // 3. Under oak leaves canopy
        for (int x = 21; x <= 27; x += 2) {
            for (int z = 21; z <= 27; z += 3) {
                out.add(origin.offset(x, 4, z));
            }
        }
        // 4. Around outdoor glowstone at (24, 3, 12)
        for (int dx = -4; dx <= 4; dx += 2) {
            out.add(origin.offset(24 + dx, 3, 12));
        }
        // 5. Over water basin and open sky hills
        for (int x = 34; x <= 40; x += 3) {
            out.add(origin.offset(x, 3, 13));
            out.add(origin.offset(x, 8, 36));
        }
        // 6. Solid interior stone (should be 0/0)
        for (int x = 35; x <= 39; x += 2) {
            out.add(origin.offset(x, 1, 35));
            out.add(origin.offset(x, 3, 38));
        }
        return out;
    }
}
