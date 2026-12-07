package dev.strategos.gametest;

import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.area.AreaData;
import dev.strategos.mod.server.area.AreaRecord;
import dev.strategos.mod.server.area.AreaRegistry;
import dev.strategos.mod.server.area.AreaShape;
import dev.strategos.mod.server.area.AreaShapes;
import dev.strategos.mod.server.area.AreaState;
import dev.strategos.mod.server.area.Pregeneration;
import dev.strategos.mod.server.match.MatchRegionIndex;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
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

    private static @Nullable Consumer<ChunkTicketLevelUpdatedEvent> activeTicketListener;

    private AreaClaimTests() {}

    /** Batch cleanup for {@code area_claim} and {@code area_claim_restart}. */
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
            if (r.name().equals("test_valley") || r.name().equals("restart_valley")) {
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
    @StrategosTest(batch = "area_claim", solo = true, timeoutTicks = 2_000)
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
    @StrategosTest(batch = "area_claim_restart", solo = true, timeoutTicks = 3_000)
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
                    AreaData data = server.areas().persisted();
                    check(data != null, "persisted AreaData missing");
                    state.savedTag =
                            data.save(new CompoundTag(), server.server().registryAccess());

                    // Simulate server stop: drop live tickets & remove test area from live server.
                    server.pregeneration().cancelAll(server.server());
                    server.areas().removeForTest(claimed.id());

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
                    state.reloadedRegistry = registryFromLoadedData(reloadedData, freshIndices);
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
                                reg.capturedPageCount(claimed.id()) == total - state.savedCursor,
                                "expected " + (total - state.savedCursor) + " resumed pages, got "
                                        + reg.capturedPageCount(claimed.id()));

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
                        if (activeTicketListener != null) {
                            NeoForge.EVENT_BUS.unregister(activeTicketListener);
                            activeTicketListener = null;
                        }
                    }
                })
                .thenSucceed();
    }

    private static AreaRegistry registryFromLoadedData(
            AreaData loadedData, Map<ResourceKey<Level>, MatchRegionIndex> indices) {
        return AreaRegistry.fromData(loadedData, l -> indices.computeIfAbsent(l, k -> new MatchRegionIndex()));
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
