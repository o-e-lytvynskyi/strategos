package dev.strategos.gametest;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.Seeds;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.registry.ModTickets;
import dev.strategos.mod.server.area.AreaData;
import dev.strategos.mod.server.area.AreaRecord;
import dev.strategos.mod.server.area.AreaRegistry;
import dev.strategos.mod.server.area.AreaShape;
import dev.strategos.mod.server.area.AreaShapes;
import dev.strategos.mod.server.area.AreaState;
import dev.strategos.mod.server.area.Pregeneration;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRecord;
import dev.strategos.mod.server.match.MatchRegionIndex;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.persist.AreaTerrainStore;
import dev.strategos.mod.server.persist.MatchData;
import dev.strategos.mod.server.world.ArenaTickets;
import dev.strategos.mod.server.world.OpenWorldPolicy;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ForcedChunksSavedData;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;
import net.neoforged.neoforge.event.level.ChunkTicketLevelUpdatedEvent;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * M13 T9 (MAP-06 1): claiming a masked open-world area via {@code /strategos area claim} pregenerates every chunk in
 * its mask, captures every page, releases all pregen tickets, advances the cursor to the end, and resumes from the
 * saved cursor after a simulated restart.
 */
public final class AreaClaimTests {
    private static final Logger LOG = LoggerFactory.getLogger(AreaClaimTests.class);
    private static final int WHITE = 0xFFFFFFFF;
    private static final int BLACK = 0xFF000000;
    private static final String MASK_NAME = "gametest_lshape";

    /**
     * The timeout of a test that waits for pregeneration: chunk generation runs in real time while the GameTest server
     * ticks without pauses (docs/kb/minecraft-mod-gametest.md, "a timeout in ticks is seconds"), so it is counted in
     * seconds of a loaded machine, not in game ticks. 2,000 ticks ran out in about a second in a full suite beside a soak.
     */
    static final int PREGEN_TIMEOUT_TICKS = 20_000;

    private static final Set<String> TEST_AREAS = Set.of(
            "test_valley",
            "restart_valley",
            "indep_a",
            "indep_b",
            "release_valley",
            "match_restart_valley",
            "faulted_restart_valley");

    private static @Nullable Consumer<ChunkTicketLevelUpdatedEvent> activeTicketListener;

    private AreaClaimTests() {}

    /** Batch cleanup for {@code area_claim}, {@code area_claim_restart}, {@code area_two_independent}, and {@code area_release}. */
    public static void cleanup(ServerLevel level) {
        Consumer<ChunkTicketLevelUpdatedEvent> listener = activeTicketListener;
        if (listener != null) {
            NeoForge.EVENT_BUS.unregister(listener);
            activeTicketListener = null;
        }
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null) {
            return;
        }
        server.pregeneration().cancelAll(server.server());
        for (AreaRecord r : List.copyOf(server.areas().all())) {
            if (TEST_AREAS.contains(r.name())) {
                server.matches().disposeAreaMatch(r.id());
                server.areas().removeForTest(r.id());
            }
        }
        Path maskFile = AreaShapes.masksDirectory(server.server()).resolve(MASK_NAME + ".png");
        try {
            Files.deleteIfExists(maskFile);
        } catch (IOException ignored) {
            // Best-effort cleanup of temporary mask file.
        }
    }

    /**
     * MAP-06 1: claims an 8 × 8 chunk L-shaped masked area beyond the GameTest structures, runs until {@link
     * AreaState#READY}, verifies all 39 mask chunks generated, all 39 pages captured, zero pregen tickets remain,
     * cursor at the end, and {@code list}/{@code info}/{@code release} behave properly.
     */
    @StrategosTest(batch = "area_claim", solo = true, timeoutTicks = PREGEN_TIMEOUT_TICKS)
    public static void claimPregeneratesAndPrewarms(GameTestHelper h) {
        StrategosServer server = StrategosServer.get();
        ServerLevel level = h.getLevel();
        int ox = 64;
        int oz = 64;
        int side = 8;
        int expectedChunks = 39; // cx < 3 || cz < 3 in 8x8: 64 - 25 = 39

        for (int cx = 0; cx < side; cx++) {
            for (int cz = 0; cz < side; cz++) {
                check(
                        level.getChunkSource().getChunkNow(ox + cx, oz + cz) == null,
                        "chunk (" + (ox + cx) + ", " + (oz + cz) + ") was already loaded before claim");
            }
        }

        writeLShapeMask(AreaShapes.masksDirectory(server.server()).resolve(MASK_NAME + ".png"), side);

        List<String> replies = new ArrayList<>();
        CommandSourceStack source = operatorSource(h, replies);
        int minX = ox << 4;
        int minZ = oz << 4;
        int maxX = ((ox + side) << 4) - 1;
        int maxZ = ((oz + side) << 4) - 1;
        long startNanos = System.nanoTime();
        perform(
                h,
                source,
                "strategos area claim test_valley " + minX + " 64 " + minZ + " " + maxX + " 64 " + maxZ + " mask "
                        + MASK_NAME);
        check(
                replies.stream().anyMatch(s -> s.contains("Area 'test_valley'") && s.contains("claimed")),
                "unexpected claim reply: " + replies);

        AreaRecord claimed = server.areas().byName("test_valley");
        check(claimed != null, "test_valley was not registered");
        check(claimed.state() == AreaState.CLAIMING, "expected CLAIMING, got " + claimed.state());
        check(
                claimed.shape().chunkCount() == expectedChunks,
                "expected 39 mask chunks, got " + claimed.shape().chunkCount());

        // Index checks: in-mask chunk indexed, hole chunk outside mask not indexed.
        MatchRegionIndex regionIndex = server.matches().regionsOf(level.dimension());
        check(Integer.valueOf(claimed.id()).equals(regionIndex.areaAt(ox, oz)), "in-mask chunk not indexed");
        check(regionIndex.areaAt(ox + 4, oz + 4) == null, "out-of-mask hole chunk should not be indexed");

        var state = new Object() {
            long readyNanos;
            int settleTicks;
        };

        h.startSequence()
                .thenWaitUntil(() -> {
                    check(
                            server.pregeneration().inFlightCount(claimed.id()) <= Pregeneration.MAX_IN_FLIGHT,
                            "in-flight tickets exceeded 128");
                    AreaRecord current = server.areas().byId(claimed.id());
                    check(current != null && current.state() == AreaState.READY, "waiting for area READY");
                    state.readyNanos = System.nanoTime();
                })
                .thenWaitUntil(() -> {
                    // Let DistanceManager settle removed tickets over 2 ticks.
                    state.settleTicks++;
                    check(state.settleTicks >= 2, "waiting for ticket levels to settle");
                })
                .thenExecute(() -> {
                    AreaRecord ready = server.areas().byId(claimed.id());
                    check(ready != null && ready.state() == AreaState.READY, "area no longer READY");
                    check(
                            ready.pregenCursor() == expectedChunks,
                            "expected cursor " + expectedChunks + ", got " + ready.pregenCursor());
                    check(
                            server.pregeneration().inFlightCount(claimed.id()) == 0,
                            "pregen in-flight count non-zero: "
                                    + server.pregeneration().inFlightCount(claimed.id()));
                    check(server.pregeneration().pendingPageCount(claimed.id()) == 0, "pending page jobs non-zero");

                    check(
                            server.areas().capturedPageCount(claimed.id()) == expectedChunks,
                            "expected " + expectedChunks + " captured pages, got "
                                    + server.areas().capturedPageCount(claimed.id()));

                    ServerChunkCache cache = level.getChunkSource();
                    for (int cx = 0; cx < side; cx++) {
                        for (int cz = 0; cz < side; cz++) {
                            int pageIndex = cz * side + cx;
                            TerrainPage page = server.areas().capturedPage(claimed.id(), pageIndex);
                            if (claimed.shape().mask().contains(cx, cz)) {
                                check(page != null, "missing captured page at (" + cx + ", " + cz + ")");
                                check(page.slice().length > 0, "empty encoded slice at (" + cx + ", " + cz + ")");
                                ChunkPos cp = new ChunkPos(ox + cx, oz + cz);
                                check(!hasFullTicket(cache, cp), "pregen ticket still holding chunk " + cp + " FULL");
                            } else {
                                check(
                                        page == null,
                                        "unexpected captured page outside mask at (" + cx + ", " + cz + ")");
                            }
                        }
                    }

                    replies.clear();
                    perform(h, source, "strategos area info test_valley");
                    perform(h, source, "strategos area list");
                    perform(h, source, "strategos area release test_valley");
                    check(
                            replies.stream().anyMatch(s -> s.contains("Area 'test_valley'") && s.contains("READY")),
                            "unexpected info reply: " + replies);
                    check(
                            replies.stream().anyMatch(s -> s.contains("test_valley") && s.contains("released")),
                            "unexpected release reply: " + replies);
                    check(server.areas().byName("test_valley") == null, "released area still returned by byName");
                    AreaRecord released = server.areas().byId(claimed.id());
                    check(released != null && released.state() == AreaState.RELEASED, "area not marked RELEASED");
                    check(regionIndex.areaAt(ox, oz) == null, "released area still in MatchRegionIndex");

                    double claimMs = (state.readyNanos - startNanos) / 1_000_000.0;
                    LOG.info("AREA_CLAIM_TEST_TIME_MS: {}", String.format(java.util.Locale.ROOT, "%.2f", claimMs));
                })
                .thenSucceed();
    }

    /**
     * Simulates a server restart mid-claim: claims a 12 × 12 area (144 chunks > 128 in-flight cap), ticks until {@code
     * 0 < cursor < 144}, serializes {@link AreaData} to NBT, drops tickets, recreates {@link AreaRegistry} and {@link
     * Pregeneration} from the saved record, and verifies pregeneration resumes from the cursor without re-ticketing
     * chunks before it until {@link AreaState#READY}.
     */
    @StrategosTest(batch = "area_claim_restart", solo = true, timeoutTicks = PREGEN_TIMEOUT_TICKS)
    public static void restartMidClaimResumesFromCursor(GameTestHelper h) {
        StrategosServer server = StrategosServer.get();
        ServerLevel level = h.getLevel();
        int ox = 80;
        int oz = 64;
        int side = 12; // 144 chunks > MAX_IN_FLIGHT (128), guaranteeing mid-claim progress with remaining chunks
        int total = side * side;
        AreaShape shape = new AreaShape(ox, oz, ChunkMask.full(side, side));

        AreaRecord claimed = server.areas().claim(level.dimension(), "restart_valley", shape);

        var state = new Object() {
            int savedCursor;

            @Nullable CompoundTag savedTag;

            @Nullable AreaRegistry reloadedRegistry;

            @Nullable Pregeneration reloadedPregen;

            final Set<Long> ticketedAfterRestart = new HashSet<>();
            boolean resumed;
        };

        h.startSequence()
                .thenWaitUntil(() -> {
                    AreaRecord current = server.areas().byId(claimed.id());
                    check(current != null, "area disappeared mid-claim");
                    int cursor = current.pregenCursor();
                    check(cursor > 0 && cursor < total, "waiting for mid-claim cursor (currently " + cursor + ")");

                    state.savedCursor = cursor;
                    server.areas().flushStore(claimed.id());
                    AreaData data = server.areas().persisted();
                    check(data != null, "persisted AreaData missing");
                    state.savedTag =
                            data.save(new CompoundTag(), server.server().registryAccess());

                    // Simulate server stop: drop live tickets & detach test area while keeping its disk store.
                    server.pregeneration().cancelAll(server.server());
                    server.areas().removeForTest(claimed.id(), false);

                    // Simulate restart: reload AreaData from saved NBT into a fresh AreaRegistry + Pregeneration.
                    AreaData reloadedData =
                            AreaData.load(state.savedTag, server.server().registryAccess());
                    check(
                            reloadedData.quarantineReason() == null,
                            "reloaded AreaData quarantined: " + reloadedData.quarantineReason());
                    AreaRecord reloadedRec = reloadedData.record(claimed.id());
                    check(reloadedRec != null, "reloaded record missing");
                    check(
                            reloadedRec.pregenCursor() == state.savedCursor,
                            "cursor mismatch after reload: " + reloadedRec.pregenCursor() + " != " + state.savedCursor);
                    check(reloadedRec.state() == AreaState.CLAIMING, "expected CLAIMING after reload");

                    Map<ResourceKey<Level>, MatchRegionIndex> freshIndices = new HashMap<>();
                    state.reloadedRegistry = AreaRegistry.fromData(
                            reloadedData,
                            l -> freshIndices.computeIfAbsent(l, k -> new MatchRegionIndex()),
                            AreaRegistry.StoreAccess.forServer(server.server()));
                    state.reloadedPregen = new Pregeneration();

                    // Track every chunk ticketed by the reloaded Pregeneration.
                    Consumer<ChunkTicketLevelUpdatedEvent> listener = event -> {
                        if (event.getLevel().dimension().equals(level.dimension()) && event.getNewTicketLevel() <= 33) {
                            state.ticketedAfterRestart.add(event.getChunkPos());
                        }
                    };
                    activeTicketListener = listener;
                    NeoForge.EVENT_BUS.addListener(ChunkTicketLevelUpdatedEvent.class, listener);
                    state.resumed = true;
                })
                .thenWaitUntil(() -> {
                    check(state.resumed, "not resumed");
                    AreaRegistry reg = state.reloadedRegistry;
                    Pregeneration pregen = state.reloadedPregen;
                    check(reg != null && pregen != null, "reloaded state missing");

                    pregen.tick(server.server(), reg, server.blockClasses(), server.materials(), server.jobs());
                    AreaRecord current = reg.byId(claimed.id());
                    check(current != null && current.state() == AreaState.READY, "waiting for resumed area READY");
                })
                .thenExecute(() -> {
                    try {
                        AreaRegistry reg = state.reloadedRegistry;
                        Pregeneration pregen = state.reloadedPregen;
                        check(reg != null && pregen != null, "reloaded state missing");
                        AreaRecord done = reg.byId(claimed.id());
                        check(done != null && done.pregenCursor() == total, "cursor not at end: " + done);
                        check(pregen.inFlightCount(claimed.id()) == 0, "tickets left after resumed completion");
                        check(
                                reg.capturedPageCount(claimed.id()) == total,
                                "expected all " + total + " pre- and post-restart pages in store, got "
                                        + reg.capturedPageCount(claimed.id()));
                        for (int p = 0; p < total; p++) {
                            byte[] slice = reg.capturedSlice(claimed.id(), p);
                            check(slice != null && slice.length > 0, "missing slice in store for page " + p);
                        }

                        // Verify none of the chunks before savedCursor were re-ticketed after restart.
                        List<ChunkPos> ordered = shape.orderedChunks();
                        for (int i = 0; i < state.savedCursor; i++) {
                            ChunkPos before = ordered.get(i);
                            check(
                                    !state.ticketedAfterRestart.contains(before.toLong()),
                                    "chunk " + before + " (index " + i + " < cursor " + state.savedCursor
                                            + ") was re-ticketed after restart");
                        }
                    } finally {
                        if (state.reloadedPregen != null) {
                            state.reloadedPregen.cancelAll(server.server());
                        }
                        if (state.reloadedRegistry != null) {
                            state.reloadedRegistry.removeForTest(claimed.id());
                        }
                        if (activeTicketListener != null) {
                            NeoForge.EVENT_BUS.unregister(activeTicketListener);
                            activeTicketListener = null;
                        }
                    }
                })
                .thenSucceed();
    }

    /**
     * MAP-06 2: two areas with a match each run concurrently for 600 ticks; each match's state hash equals its own
     * solo baseline run over 600 ticks.
     */
    @StrategosTest(batch = "area_two_independent", solo = true, timeoutTicks = PREGEN_TIMEOUT_TICKS)
    public static void twoAreasRunIndependently(GameTestHelper h) {
        StrategosServer server = StrategosServer.get();
        ServerLevel level = h.getLevel();
        AreaShape shapeA = new AreaShape(160, 64, ChunkMask.full(8, 8));
        AreaShape shapeB = new AreaShape(172, 64, ChunkMask.full(8, 8));
        AreaRecord areaA = server.areas().claim(level.dimension(), "indep_a", shapeA);
        AreaRecord areaB = server.areas().claim(level.dimension(), "indep_b", shapeB);

        long seedA = Seeds.set("skeleton-20").findFirst().orElseThrow();
        long seedB = Seeds.set("skeleton-20").skip(1).findFirst().orElseThrow();
        int simTicks = 600;

        var state = new Object() {
            @Nullable MatchRuntime matchA1;

            @Nullable MatchRuntime matchB1;

            @Nullable MatchRuntime matchA2;

            @Nullable MatchRuntime matchB2;

            long hashA1 = Long.MIN_VALUE;
            long hashB1 = Long.MIN_VALUE;
            long hashA2 = Long.MIN_VALUE;
            long hashB2 = Long.MIN_VALUE;
            boolean issuedA1;
            boolean issuedB1;
            boolean issuedA2;
            boolean issuedB2;
        };

        h.startSequence()
                .thenWaitUntil(() -> {
                    AreaRecord a = server.areas().byId(areaA.id());
                    AreaRecord b = server.areas().byId(areaB.id());
                    check(
                            a != null && a.state() == AreaState.READY && b != null && b.state() == AreaState.READY,
                            "waiting for both areas READY");
                })
                .thenExecute(() -> {
                    AreaRecord readyA = server.areas().byId(areaA.id());
                    AreaRecord readyB = server.areas().byId(areaB.id());
                    check(readyA != null && readyB != null, "areas missing");
                    state.matchA1 = server.matches().create(level, readyA, MatchOptions.gameTest(seedA, 64));
                    state.matchB1 = server.matches().create(level, readyB, MatchOptions.gameTest(seedB, 64));
                    state.matchA1.submit(
                            PlayerSlot.ADMIN,
                            new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(0), new Vec2d(20.5, 20.5), 6, 3));
                    state.matchB1.submit(
                            PlayerSlot.ADMIN,
                            new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(0), new Vec2d(100.5, 20.5), 8, 4));
                })
                .thenWaitUntil(() -> {
                    MatchRuntime a1 = state.matchA1;
                    MatchRuntime b1 = state.matchB1;
                    check(a1 != null && b1 != null, "simultaneous matches missing");
                    MatchCore coreA = a1.core();
                    MatchCore coreB = b1.core();
                    check(coreA != null && coreB != null, "cores missing");
                    if (!state.issuedA1 && coreA.queries().unitCount() == 6) {
                        state.issuedA1 = true;
                        a1.submit(
                                PlayerSlot.ADMIN,
                                Move.replace(UnitSet.of(coreA.queries().unitHandles()), new Vec2d(100.5, 100.5)));
                    }
                    if (!state.issuedB1 && coreB.queries().unitCount() == 8) {
                        state.issuedB1 = true;
                        b1.submit(
                                PlayerSlot.ADMIN,
                                Move.replace(UnitSet.of(coreB.queries().unitHandles()), new Vec2d(20.5, 100.5)));
                    }
                    if (a1.tick() == simTicks && state.hashA1 == Long.MIN_VALUE) {
                        state.hashA1 = coreA.stateHash();
                    }
                    if (b1.tick() == simTicks && state.hashB1 == Long.MIN_VALUE) {
                        state.hashB1 = coreB.stateHash();
                    }
                    check(a1.tick() >= simTicks && b1.tick() >= simTicks, "waiting for 600 simultaneous ticks");
                })
                .thenExecute(() -> {
                    MatchRuntime a1 = state.matchA1;
                    MatchRuntime b1 = state.matchB1;
                    check(a1 != null && b1 != null, "matches missing");
                    server.matches().dispose(a1.id());
                    server.matches().dispose(b1.id());
                    AreaRecord readyA = server.areas().byId(areaA.id());
                    check(readyA != null && readyA.state() == AreaState.READY, "area A not returned to READY");
                    state.matchA2 = server.matches().create(level, readyA, MatchOptions.gameTest(seedA, 64));
                    state.matchA2.submit(
                            PlayerSlot.ADMIN,
                            new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(0), new Vec2d(20.5, 20.5), 6, 3));
                })
                .thenWaitUntil(() -> {
                    MatchRuntime a2 = state.matchA2;
                    check(a2 != null, "solo match A2 missing");
                    MatchCore coreA = a2.core();
                    check(coreA != null, "core missing");
                    if (!state.issuedA2 && coreA.queries().unitCount() == 6) {
                        state.issuedA2 = true;
                        a2.submit(
                                PlayerSlot.ADMIN,
                                Move.replace(UnitSet.of(coreA.queries().unitHandles()), new Vec2d(100.5, 100.5)));
                    }
                    if (a2.tick() == simTicks && state.hashA2 == Long.MIN_VALUE) {
                        state.hashA2 = coreA.stateHash();
                    }
                    check(a2.tick() >= simTicks, "waiting for 600 solo A ticks");
                })
                .thenExecute(() -> {
                    MatchRuntime a2 = state.matchA2;
                    check(a2 != null, "solo match A2 missing");
                    server.matches().dispose(a2.id());
                    AreaRecord readyB = server.areas().byId(areaB.id());
                    check(readyB != null && readyB.state() == AreaState.READY, "area B not returned to READY");
                    state.matchB2 = server.matches().create(level, readyB, MatchOptions.gameTest(seedB, 64));
                    state.matchB2.submit(
                            PlayerSlot.ADMIN,
                            new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(0), new Vec2d(100.5, 20.5), 8, 4));
                })
                .thenWaitUntil(() -> {
                    MatchRuntime b2 = state.matchB2;
                    check(b2 != null, "solo match B2 missing");
                    MatchCore coreB = b2.core();
                    check(coreB != null, "core missing");
                    if (!state.issuedB2 && coreB.queries().unitCount() == 8) {
                        state.issuedB2 = true;
                        b2.submit(
                                PlayerSlot.ADMIN,
                                Move.replace(UnitSet.of(coreB.queries().unitHandles()), new Vec2d(20.5, 100.5)));
                    }
                    if (b2.tick() == simTicks && state.hashB2 == Long.MIN_VALUE) {
                        state.hashB2 = coreB.stateHash();
                    }
                    check(b2.tick() >= simTicks, "waiting for 600 solo B ticks");
                })
                .thenExecute(() -> {
                    MatchRuntime b2 = state.matchB2;
                    check(b2 != null, "solo match B2 missing");
                    server.matches().dispose(b2.id());
                    check(state.issuedA1 && state.issuedB1, "simultaneous commands did not run");
                    check(
                            state.hashA1 == state.hashA2,
                            "area A simultaneous hash " + state.hashA1 + " != solo " + state.hashA2);
                    check(
                            state.hashB1 == state.hashB2,
                            "area B simultaneous hash " + state.hashB1 + " != solo " + state.hashB2);
                    server.areas().release("indep_a");
                    server.areas().release("indep_b");
                })
                .thenSucceed();
    }

    /**
     * MAP-06 3: releasing an {@link AreaState#IN_MATCH} area ends and disposes its match, drops every pregen and
     * level-alive ticket, removes protection, restores mob spawning, deletes the store, keeps built blocks, and leaves
     * {@code GameRules} serialized byte-equal.
     */
    @StrategosTest(batch = "area_release", solo = true, timeoutTicks = PREGEN_TIMEOUT_TICKS)
    public static void releaseRestoresNormalPlay(GameTestHelper h) {
        StrategosServer server = StrategosServer.get();
        ServerLevel level = h.getLevel();
        byte[] rulesBefore = serializeTag(server.server().getGameRules().createTag());
        Set<Long> forcedBefore = new HashSet<>(level.getForcedChunks());

        int ox = 192;
        int oz = 64;
        int side = 8;
        AreaShape shape = new AreaShape(ox, oz, ChunkMask.full(side, side));
        BlockPos probePos = new BlockPos((ox << 4) + 24, 65, (oz << 4) + 24);
        var zombie = EntityType.ZOMBIE.create(level);
        check(zombie != null, "failed to create probe zombie");
        zombie.setPos(probePos.getX() + 0.5, probePos.getY(), probePos.getZ() + 0.5);
        var spawnBefore = NeoForge.EVENT_BUS
                .post(new MobSpawnEvent.PositionCheck(zombie, level, MobSpawnType.NATURAL, null))
                .getResult();
        check(
                spawnBefore == MobSpawnEvent.PositionCheck.Result.DEFAULT,
                "unexpected spawn check before claim: " + spawnBefore);

        AreaRecord claimed = server.areas().claim(level.dimension(), "release_valley", shape);
        List<String> replies = new ArrayList<>();
        CommandSourceStack source = operatorSource(h, replies);

        var state = new Object() {
            @Nullable MatchRuntime match;

            @Nullable MatchId matchId;

            @Nullable BlockPos protectedPos;

            int settleTicks;
        };

        h.startSequence()
                .thenWaitUntil(() -> {
                    AreaRecord rec = server.areas().byId(claimed.id());
                    check(rec != null && rec.state() == AreaState.READY, "waiting for area READY");
                })
                .thenExecute(() -> {
                    AreaRecord ready = server.areas().byId(claimed.id());
                    check(ready != null, "area missing");
                    long seed = Seeds.set("skeleton-20").skip(2).findFirst().orElseThrow();
                    MatchRuntime rt = server.matches().create(level, ready, MatchOptions.gameTest(seed, 64));
                    state.match = rt;
                    state.matchId = rt.id();
                    ChunkPos anchor = OpenWorldPolicy.anchorChunk(rt.space());
                    check(
                            !ModTickets.MATCH.forceChunk(
                                    level, ArenaTickets.owner(rt.id()), anchor.x, anchor.z, true, false),
                            "level-alive forced chunk ticket was not placed on anchor " + anchor);
                    rt.submit(
                            PlayerSlot.ADMIN,
                            new SpawnBuilding(
                                    new TemplateId("strategos:building/house"), new FactionSlot(0), 24, 24, 0));
                })
                .thenWaitUntil(() -> {
                    MatchRuntime rt = state.match;
                    check(rt != null && rt.core() != null, "match missing");
                    List<BuildingView> buildings = rt.core().queries().buildings();
                    check(!buildings.isEmpty(), "waiting for building");
                    BuildingView b = buildings.getFirst();
                    BlockPos base = new BlockPos(
                            rt.space().origin().getX() + b.footprint().anchorX(),
                            b.baseY(),
                            rt.space().origin().getZ() + b.footprint().anchorZ());
                    for (int dy = 0; dy <= 3 && state.protectedPos == null; dy++) {
                        for (int dx = 0; dx < b.footprint().spanX() && state.protectedPos == null; dx++) {
                            for (int dz = 0; dz < b.footprint().spanZ(); dz++) {
                                BlockPos candidate = base.offset(dx, dy, dz);
                                if (server.writer().protectedBlocks(level).owner(candidate) != 0) {
                                    state.protectedPos = candidate;
                                    break;
                                }
                            }
                        }
                    }
                    check(state.protectedPos != null, "waiting for building blocks to be written and protected");
                })
                .thenExecute(() -> {
                    zombie.setPos(probePos.getX() + 0.5, probePos.getY(), probePos.getZ() + 0.5);
                    var during = NeoForge.EVENT_BUS
                            .post(new MobSpawnEvent.PositionCheck(zombie, level, MobSpawnType.NATURAL, null))
                            .getResult();
                    check(
                            during == MobSpawnEvent.PositionCheck.Result.FAIL,
                            "expected monster spawn blocked inside area match, got " + during);

                    perform(h, source, "strategos area release release_valley");
                    check(
                            replies.stream().anyMatch(s -> s.contains("release_valley") && s.contains("released")),
                            "unexpected release reply: " + replies);
                })
                .thenWaitUntil(() -> {
                    state.settleTicks++;
                    check(state.settleTicks >= 2, "waiting for DistanceManager ticket settlement");
                })
                .thenExecute(() -> {
                    try {
                        MatchId mid = state.matchId;
                        BlockPos builtPos = state.protectedPos;
                        check(mid != null && builtPos != null, "missing state");

                        AreaRecord released = server.areas().byId(claimed.id());
                        check(released != null && released.state() == AreaState.RELEASED, "area not RELEASED");
                        check(server.areas().byName("release_valley") == null, "released area still live");
                        check(server.matches().get(mid) == null, "area match not disposed on release");
                        check(server.matches().at(level, builtPos) == null, "match still indexed at built block");
                        check(
                                server.matches().regionsOf(level.dimension()).areaAt(ox, oz) == null,
                                "released area still in MatchRegionIndex");
                        check(
                                !Files.exists(AreaTerrainStore.directory(server.server(), claimed.id())),
                                "area store directory still exists after release");

                        check(server.pregeneration().inFlightCount(claimed.id()) == 0, "pregen tickets remain");
                        ChunkPos anchor = shape.anchorChunk();
                        check(
                                !ModTickets.MATCH.forceChunk(
                                        level, ArenaTickets.owner(mid), anchor.x, anchor.z, false, false),
                                "level-alive forced ticket still present after release");
                        ServerChunkCache cache = level.getChunkSource();
                        for (ChunkPos cp : shape.orderedChunks()) {
                            check(!hasFullTicket(cache, cp), "ticket still holding chunk " + cp + " FULL");
                        }
                        // The GameTest runner keeps chunks forced for its own structures, so "none" cannot be asserted:
                        // the set is what it was before the claim, and none of the area's chunks is in it.
                        // (ServerLevel.getForcedChunks, ServerLevel.java:1410: the vanilla /forceload set.)
                        check(
                                new HashSet<>(level.getForcedChunks()).equals(forcedBefore),
                                "forced chunks changed across claim and release: " + level.getForcedChunks());
                        for (ChunkPos cp : shape.orderedChunks()) {
                            check(!level.getForcedChunks().contains(cp.toLong()), "chunk " + cp + " is still forced");
                        }
                        check(
                                pregenTickets(level) == 0,
                                "strategos:pregen tickets remain after release: " + pregenTickets(level));

                        check(
                                server.writer().protectedBlocks(level).owner(builtPos) == 0,
                                "protection still active on " + builtPos + " after release");
                        check(
                                !level.getBlockState(builtPos).isAir(),
                                "built block removed instead of kept as ordinary block");

                        zombie.setPos(probePos.getX() + 0.5, probePos.getY(), probePos.getZ() + 0.5);
                        var after = NeoForge.EVENT_BUS
                                .post(new MobSpawnEvent.PositionCheck(zombie, level, MobSpawnType.NATURAL, null))
                                .getResult();
                        check(
                                after == MobSpawnEvent.PositionCheck.Result.DEFAULT,
                                "expected monster spawn restored after release, got " + after);

                        byte[] rulesAfter =
                                serializeTag(server.server().getGameRules().createTag());
                        check(
                                Arrays.equals(rulesBefore, rulesAfter),
                                "GameRules serialized bytes differed after release");
                    } finally {
                        zombie.discard();
                    }
                })
                .thenSucceed();
    }

    /**
     * M13 T9 (MAP-06 §2.7): an IN_MATCH area across a server restart. A persistent area match is saved, unloaded and
     * restored: the restore finds the area's store by area id (the match comes back PAUSED, not FAULTED, with every
     * mask page captured), the area stays IN_MATCH, the match runs a tick once resumed, and the level-alive forced chunk
     * follows the match's state: held while it runs, gone while it is paused, gone after dispose.
     */
    @StrategosTest(batch = "area_match_restart", solo = true, timeoutTicks = PREGEN_TIMEOUT_TICKS)
    public static void inMatchAreaSurvivesARestart(GameTestHelper h) {
        StrategosServer server = StrategosServer.get();
        ServerLevel level = h.getLevel();
        AreaShape shape = new AreaShape(256, 64, ChunkMask.full(8, 8));
        AreaRecord claimed = server.areas().claim(level.dimension(), "match_restart_valley", shape);
        ChunkPos anchor = shape.anchorChunk();

        var state = new Object() {
            @Nullable MatchId id;

            @Nullable MatchRuntime back;

            long tickBefore;
        };

        h.startSequence()
                .thenWaitUntil(() -> {
                    AreaRecord rec = server.areas().byId(claimed.id());
                    check(rec != null && rec.state() == AreaState.READY, "waiting for area READY");
                })
                .thenExecute(() -> {
                    AreaRecord ready = server.areas().byId(claimed.id());
                    check(ready != null, "ready area missing");
                    long seed = Seeds.set("skeleton-20").skip(3).findFirst().orElseThrow();
                    MatchRuntime rt = server.matches()
                            .create(
                                    level,
                                    ready,
                                    MatchOptions.gameTest(seed, 64).withPersistent(true));
                    state.id = rt.id();
                    check(levelAliveHeld(level, anchor), "no level-alive forced chunk while the match runs");
                    MatchData data = rt.data();
                    MatchRecord record = server.matches().record(rt.id());
                    check(data != null && record != null, "the persistent area match has no blob or record");
                    check(
                            record.areaId().isPresent() && record.areaId().get() == claimed.id(),
                            "record without areaId");
                    CompoundTag tag = data.save(new CompoundTag(), level.registryAccess());

                    server.matches().unload(rt.id());
                    state.back = server.matches().restore(level, record, MatchData.load(rt.id(), tag));
                })
                .thenExecute(() -> {
                    MatchRuntime back = state.back;
                    check(back != null, "no restored match");
                    check(
                            back.lifecycle() == MatchLifecycle.PAUSED,
                            "restored " + back.lifecycle() + ": " + back.faultMessage()
                                    + " (the area's store was not found by area id)");
                    check(
                            back.areaId() != null && back.areaId() == claimed.id(),
                            "the restored match lost its area id: " + back.areaId());
                    check(back.core() != null, "the restored match has no core");
                    check(
                            server.areas().capturedPageCount(claimed.id()) == shape.chunkCount(),
                            "the area's store lost pages: " + server.areas().capturedPageCount(claimed.id()));
                    AreaRecord area = server.areas().byId(claimed.id());
                    check(area != null && area.state() == AreaState.IN_MATCH, "the area is not IN_MATCH after restore");
                    check(!levelAliveHeld(level, anchor), "level-alive forced chunk held by a PAUSED match");
                    state.tickBefore = back.core().queries().tick();
                    server.matches().resume(back.id());
                    check(levelAliveHeld(level, anchor), "level-alive forced chunk missing after resume");
                })
                .thenWaitUntil(() -> {
                    MatchRuntime back = state.back;
                    check(back != null && back.core() != null, "no restored match");
                    check(back.core().queries().tick() > state.tickBefore, "the restored match has not run a tick");
                })
                .thenExecute(() -> {
                    MatchId id = state.id;
                    check(id != null, "no match id");
                    server.matches().dispose(id);
                    check(!levelAliveHeld(level, anchor), "level-alive forced chunk held after dispose");
                    AreaRecord area = server.areas().byId(claimed.id());
                    check(area != null && area.state() == AreaState.READY, "the area is not READY after dispose");
                })
                .thenSucceed();
    }

    /**
     * A restore that comes back FAULTED releases the level-alive forced chunk the saved level still held for the
     * match, and the area stays IN_MATCH until the faulted match is disposed.
     */
    @StrategosTest(batch = "area_faulted_restart", solo = true, timeoutTicks = PREGEN_TIMEOUT_TICKS)
    public static void aFaultedAreaRestoreReleasesTheLevelAliveTicket(GameTestHelper h) {
        StrategosServer server = StrategosServer.get();
        ServerLevel level = h.getLevel();
        AreaShape shape = new AreaShape(384, 64, ChunkMask.full(8, 8));
        AreaRecord claimed = server.areas().claim(level.dimension(), "faulted_restart_valley", shape);
        ChunkPos anchor = shape.anchorChunk();

        h.startSequence()
                .thenWaitUntil(() -> {
                    AreaRecord rec = server.areas().byId(claimed.id());
                    check(rec != null && rec.state() == AreaState.READY, "waiting for area READY");
                })
                .thenExecute(() -> {
                    AreaRecord ready = server.areas().byId(claimed.id());
                    check(ready != null, "ready area missing");
                    long seed = Seeds.set("skeleton-20").skip(4).findFirst().orElseThrow();
                    MatchRuntime rt = server.matches()
                            .create(
                                    level,
                                    ready,
                                    MatchOptions.gameTest(seed, 64).withPersistent(true));
                    check(levelAliveHeld(level, anchor), "no level-alive forced chunk while the match runs");
                    MatchData data = rt.data();
                    MatchRecord record = server.matches().record(rt.id());
                    check(data != null && record != null, "the persistent area match has no blob or record");
                    CompoundTag tag = data.save(new CompoundTag(), level.registryAccess());

                    server.matches().unload(rt.id()); // the saved level keeps the forced chunk, as at a stop
                    check(levelAliveHeld(level, anchor), "unload released the forced chunk: no restart to simulate");
                    MatchRuntime back = server.matches()
                            .restore(
                                    level,
                                    record.withLifecycle(
                                            MatchLifecycle.FAULTED, Optional.of("faulted before the save")),
                                    MatchData.load(rt.id(), tag));

                    check(back.lifecycle() == MatchLifecycle.FAULTED, "restored " + back.lifecycle());
                    check(!levelAliveHeld(level, anchor), "a FAULTED restore kept the level-alive forced chunk");
                    AreaRecord area = server.areas().byId(claimed.id());
                    check(area != null && area.state() == AreaState.IN_MATCH, "the area is not IN_MATCH");
                    server.matches().dispose(back.id());
                    area = server.areas().byId(claimed.id());
                    check(area != null && area.state() == AreaState.READY, "the area is not READY after dispose");
                })
                .thenSucceed();
    }

    /** Whether the level holds a non-ticking forced chunk of this mod on {@code anchor} (ForcedChunkManager's UUID-owner tracker: ArenaTickets.owner is a UUID). */
    private static boolean levelAliveHeld(ServerLevel level, ChunkPos anchor) {
        ForcedChunksSavedData data =
                level.getDataStorage().get(ForcedChunksSavedData.factory(), ForcedChunksSavedData.FILE_ID);
        if (data == null) {
            return false;
        }
        for (LongSet chunks : data.getEntityForcedChunks().getChunks().values()) {
            if (chunks.contains(anchor.toLong())) {
                return true;
            }
        }
        return false;
    }

    private static byte[] serializeTag(CompoundTag tag) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(baos)) {
                NbtIo.write(tag, out);
            }
            return baos.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Tickets of {@link Pregeneration#PREGEN_TICKET} the level's distance manager still holds. The manager's {@code
     * tickets} map (DistanceManager.java:43, package-private, reached through ChunkMap.getDistanceManager at
     * ChunkMap.java:871) is the only place that lists every ticket of a chunk; {@code getTicketDebugString}
     * (DistanceManager.java:264, protected) shows only the first.
     */
    private static int pregenTickets(ServerLevel level) {
        try {
            Object manager = level.getChunkSource().chunkMap.getDistanceManager();
            java.lang.reflect.Field field =
                    net.minecraft.server.level.DistanceManager.class.getDeclaredField("tickets");
            field.setAccessible(true);
            int count = 0;
            for (Object set : ((Map<?, ?>) field.get(manager)).values()) {
                for (Object ticket : (Iterable<?>) set) {
                    if (Pregeneration.PREGEN_TICKET.equals(((net.minecraft.server.level.Ticket<?>) ticket).getType())) {
                        count++;
                    }
                }
            }
            return count;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot read the distance manager's tickets", e);
        }
    }

    private static boolean hasFullTicket(ServerChunkCache cache, ChunkPos pos) {
        String debug = cache.getChunkDebugData(pos);
        if ("null".equals(debug)) {
            return false;
        }
        int nl = debug.indexOf('\n');
        String firstLine = nl < 0 ? debug : debug.substring(0, nl);
        try {
            return Integer.parseInt(firstLine.trim()) <= 33;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static void writeLShapeMask(Path file, int side) {
        BufferedImage img = new BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < side; x++) {
            for (int z = 0; z < side; z++) {
                img.setRGB(x, z, (x < 3 || z < 3) ? WHITE : BLACK);
            }
        }
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            ImageIO.write(img, "png", file.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException("failed to write test mask " + file, e);
        }
    }

    private static void perform(GameTestHelper h, CommandSourceStack source, String command) {
        h.getLevel().getServer().getCommands().performPrefixedCommand(source, command);
    }

    private static CommandSourceStack operatorSource(GameTestHelper h, List<String> replies) {
        CommandSource sink = new CommandSource() {
            @Override
            public void sendSystemMessage(Component component) {
                replies.add(component.getString());
            }

            @Override
            public boolean acceptsSuccess() {
                return true;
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
        return new CommandSourceStack(
                sink,
                new Vec3(1024.5, 64, 1024.5),
                Vec2.ZERO,
                h.getLevel(),
                2,
                "area-test",
                Component.literal("area-test"),
                h.getLevel().getServer(),
                null);
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            throw new GameTestAssertException(message);
        }
    }
}
