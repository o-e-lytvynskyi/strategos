package dev.strategos.gametest;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.sim.world.WritePriority;
import dev.strategos.core.sim.world.WriteSite;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.area.AreaRecord;
import dev.strategos.mod.server.area.AreaShape;
import dev.strategos.mod.server.area.AreaState;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.world.BlockWriter;
import dev.strategos.mod.server.world.OpenWorldPolicy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import org.jspecify.annotations.Nullable;

/**
 * M13 T7/T9 (PATH-13): an open-world area match whose far chunks are unloaded never loads a chunk during capture,
 * block writing or 200 path requests.
 */
public final class NoChunkLoadTests {
    private static final int UNITS = 20;
    private static final int ROUNDS = 10;
    private static final int EXTENT_Z = 480;
    private static final String AREA_NAME = "ncl_valley";

    /**
     * The one allowance: OpenWorldPolicy's level-alive forced chunk (ticket level 31) fully loads its anchor chunk and
     * the chunks within this Chebyshev distance of it (a ticket's level grows by one per chunk, and a chunk at level
     * 33 or lower is FULL), and nothing else.
     */
    private static final int HALO_RADIUS = 2;

    private static @Nullable Consumer<ChunkEvent.Load> activeListener;

    private NoChunkLoadTests() {}

    /** Cleans up any event listener and test area if a test failed before its cleanup step. */
    public static void cleanupListener() {
        unregisterListener();
        StrategosServer server = StrategosServer.getOrNull();
        if (server != null) {
            server.pregeneration().cancelAll(server.server());
            for (AreaRecord r : List.copyOf(server.areas().all())) {
                if (AREA_NAME.equals(r.name())) {
                    server.matches().disposeAreaMatch(r.id());
                    server.areas().removeForTest(r.id());
                }
            }
        }
    }

    private static void unregisterListener() {
        Consumer<ChunkEvent.Load> listener = activeListener;
        if (listener != null) {
            NeoForge.EVENT_BUS.unregister(listener);
            activeListener = null;
        }
    }

    /**
     * PATH-13 1: an open-world area match over an 8 × 8 chunk area whose far chunks are unloaded receives 200 path
     * requests across its space; {@code ChunkEvent.Load} inside the area stays 0, and the far chunk remains unloaded.
     */
    @StrategosTest(batch = "no_chunk_load", solo = true, timeoutTicks = AreaClaimTests.PREGEN_TIMEOUT_TICKS)
    public static void twoHundredPathRequestsLoadZeroChunks(GameTestHelper h) {
        StrategosServer server = StrategosServer.get();
        ServerLevel level = h.getLevel();
        int ox = 128;
        int oz = 64;
        int side = 8;
        AreaShape shape = new AreaShape(ox, oz, ChunkMask.full(side, side));
        ChunkPos far = new ChunkPos(ox + side - 1, oz + side - 1);
        check(level.getChunkSource().getChunkNow(far.x, far.z) == null, "far chunk was already loaded before claim");

        AreaRecord claimed = server.areas().claim(level.dimension(), AREA_NAME, shape);
        AtomicInteger loads = new AtomicInteger();
        List<ChunkPos> loadedChunks = new ArrayList<>();

        var state = new Object() {
            @Nullable MatchRuntime match;

            long requestsBefore = -1;
            int round;
            int settle;
        };

        h.startSequence()
                .thenWaitUntil(() -> {
                    AreaRecord rec = server.areas().byId(claimed.id());
                    check(rec != null && rec.state() == AreaState.READY, "waiting for area READY");
                })
                .thenWaitUntil(() -> check(
                        level.getChunkSource().getChunkNow(far.x, far.z) == null,
                        "waiting for pregen far chunk " + far + " to unload"))
                .thenExecute(() -> {
                    AreaRecord ready = server.areas().byId(claimed.id());
                    check(ready != null, "ready area missing");
                    // the counter goes in before the match exists: creation and prewarm are counted too
                    MatchSpace space = ready.shape()
                            .toMatchSpace(level.dimension(), level.getMinBuildHeight(), level.getMaxBuildHeight() - 1);
                    registerLoadCounter(level, space, loads, loadedChunks);
                    MatchRuntime rt =
                            server.matches().create(level, ready, MatchOptions.gameTest(SimHarness.DEFAULT_SEED, 64));
                    state.match = rt;
                    rt.submit(
                            PlayerSlot.ADMIN,
                            new SpawnUnits(
                                    TemplateSet.DEBUG_WALKER, new FactionSlot(0), new Vec2d(16.5, 16.5), UNITS, 6));
                })
                .thenWaitUntil(() -> {
                    MatchRuntime rt = state.match;
                    check(rt != null && core(rt).queries().unitCount() == UNITS, "waiting for units to spawn");
                })
                .thenExecute(() -> {
                    MatchRuntime rt = state.match;
                    check(rt != null, "match missing");
                    check(
                            loads.get() == 0,
                            "match creation and prewarm loaded chunks beyond the level-alive anchor's "
                                    + HALO_RADIUS
                                    + "-chunk halo: "
                                    + loadedChunks);
                    state.requestsBefore = core(rt).queries().pathStats().requests();
                })
                .thenWaitUntil(() -> {
                    MatchRuntime rt = state.match;
                    check(rt != null, "match missing");
                    int[] handles = core(rt).queries().unitHandles();
                    if (state.round < ROUNDS) {
                        for (int i = 0; i < handles.length; i++) {
                            double tx = 20.5 + ((i + state.round) % 12) * 8.0;
                            double tz = 24.5 + state.round * 9.5;
                            rt.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(handles[i]), new Vec2d(tx, tz)));
                        }
                        state.round++;
                        throw new GameTestAssertException("issuing path round " + state.round);
                    }
                    state.settle++;
                    check(state.settle >= 10, "waiting for path requests to process");
                })
                .thenExecute(() -> {
                    try {
                        MatchRuntime rt = state.match;
                        check(rt != null, "match missing");
                        long asked = core(rt).queries().pathStats().requests() - state.requestsBefore;
                        check(asked >= 200, "expected >= 200 path requests, got " + asked);
                        check(
                                loads.get() == 0,
                                "match creation and 200 path requests loaded " + loads.get()
                                        + " chunks beyond the level-alive anchor's halo: " + loadedChunks);
                        check(
                                level.getChunkSource().getChunkNow(far.x, far.z) == null,
                                "far chunk " + far + " was loaded during path requests");
                    } finally {
                        cleanupListener();
                    }
                })
                .thenSucceed();
    }

    /**
     * M13 §2.5: queued writes for an unloaded chunk wait in {@link BlockWriter}'s per-chunk queue without loading the
     * chunk (a later write replacing an earlier one at the same position), then move into the budgeted path and are
     * applied when {@code ChunkEvent.Load} brings the chunk in, and the overlapping pages capture.
     */
    @StrategosTest(batch = "no_chunk_load_reconcile", solo = true, timeoutTicks = 400)
    public static void chunkLoadFlushesQueuedWritesAndRecaptures(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        AABB arena = h.getBounds();
        MatchSpace space = new MatchSpace(
                level.dimension(),
                new BlockPos((int) arena.minX, (int) arena.minY, (int) arena.minZ),
                32,
                EXTENT_Z,
                (int) arena.minY,
                (int) arena.maxY - 1);
        BlockPos farPos = BlockPos.containing(space.worldX(16), space.minY() + 2, space.worldZ(EXTENT_Z - 8));
        ChunkPos far = new ChunkPos(farPos);
        int farPx = 16 / 16;
        int farPz = (EXTENT_Z - 8) / 16;
        int pageX0 = space.origin().getX() + farPx * 16;
        int pageZ0 = space.origin().getZ() + farPz * 16;
        int minCx = pageX0 >> 4;
        int maxCx = (pageX0 + 15) >> 4;
        int minCz = pageZ0 >> 4;
        int maxCz = (pageZ0 + 15) >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                check(level.getChunkSource().getChunkNow(cx, cz) == null, "far chunk (" + cx + "," + cz + ") loaded");
            }
        }

        MatchRuntime rt = MatchFixture.create(h, space, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        BlockWriter writer = StrategosServer.get().writer();
        WriteSite site = new WriteSite(rt.id().value(), 1);
        int dirtyBeforeLoad = rt.pages().dirtyPages();
        check(dirtyBeforeLoad > 0, "expected unloaded pages to be dirty");

        writer.enqueue(level, site, WritePriority.CONSTRUCTION, farPos, Blocks.OAK_PLANKS.defaultBlockState(), 0);
        writer.enqueue(level, site, WritePriority.CONSTRUCTION, farPos, Blocks.GOLD_BLOCK.defaultBlockState(), 0);

        h.startSequence()
                .thenIdle(5)
                .thenExecute(() -> {
                    check(
                            level.getChunkSource().getChunkNow(far.x, far.z) == null,
                            "writer loaded far chunk while flushing");
                    check(
                            writer.pending(level, site) == 1,
                            "expected 1 replaced write queued, got " + writer.pending(level, site));
                    for (int cx = minCx; cx <= maxCx; cx++) {
                        for (int cz = minCz; cz <= maxCz; cz++) {
                            GameTestTickets.forceTicking(level, new ChunkPos(cx, cz));
                        }
                    }
                })
                .thenWaitUntil(() -> {
                    check(level.getChunkSource().getChunkNow(far.x, far.z) != null, "far chunk not loaded yet");
                    check(writer.pending(level, site) == 0, "queued write not flushed yet");
                    check(rt.pages().dirtyPages() < dirtyBeforeLoad, "loaded chunk's page not captured yet");
                })
                .thenExecute(() -> {
                    try {
                        check(
                                level.getChunkSource()
                                        .getChunkNow(far.x, far.z)
                                        .getBlockState(farPos)
                                        .is(Blocks.GOLD_BLOCK),
                                "replaced write did not leave GOLD_BLOCK at " + farPos);
                    } finally {
                        for (int cx = minCx; cx <= maxCx; cx++) {
                            for (int cz = minCz; cz <= maxCz; cz++) {
                                GameTestTickets.release(level, new ChunkPos(cx, cz));
                            }
                        }
                    }
                })
                .thenSucceed();
    }

    /** Counts {@code ChunkEvent.Load}s inside {@code space} beyond the level-alive anchor's {@link #HALO_RADIUS} halo. */
    private static void registerLoadCounter(
            ServerLevel level, MatchSpace space, AtomicInteger loads, List<ChunkPos> loadedChunks) {
        unregisterListener();
        ChunkPos min = space.minChunk();
        ChunkPos max = space.maxChunk();
        ChunkPos anchor = OpenWorldPolicy.anchorChunk(space);
        Consumer<ChunkEvent.Load> listener = event -> {
            if (event.getLevel() instanceof ServerLevel evLevel
                    && evLevel.dimension().equals(level.dimension())) {
                ChunkPos cp = event.getChunk().getPos();
                boolean inside = cp.x >= min.x && cp.x <= max.x && cp.z >= min.z && cp.z <= max.z;
                boolean inHalo = Math.abs(cp.x - anchor.x) <= HALO_RADIUS && Math.abs(cp.z - anchor.z) <= HALO_RADIUS;
                if (inside && !inHalo) {
                    loads.incrementAndGet();
                    loadedChunks.add(cp);
                }
            }
        };
        activeListener = listener;
        NeoForge.EVENT_BUS.addListener(ChunkEvent.Load.class, listener);
    }

    private static MatchCore core(MatchRuntime rt) {
        MatchCore core = rt.core();
        check(core != null, "match " + rt.id() + " has no core");
        return core;
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            throw new GameTestAssertException(message);
        }
    }
}
