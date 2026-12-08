package dev.strategos.gametest;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.Seeds;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.area.AreaRecord;
import dev.strategos.mod.server.area.AreaShape;
import dev.strategos.mod.server.area.AreaState;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.world.FollowTickets;
import dev.strategos.mod.server.world.PageJobs;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.Ticket;
import net.minecraft.world.level.ChunkPos;
import org.jspecify.annotations.Nullable;

/**
 * M13 T11 (CORE-09, §2.6): the follow tickets of a match on an area whose pages are mostly summaries. Three groups march
 * east across the area's evicted pages; the core wants the next page of the first {@code followTickets} of them, the
 * adapter holds a ticket for the 3 x 3 chunks of each, and the live {@code strategos:follow} tickets of the level
 * never exceed {@code followTickets} pages of nine chunks at any tick. When the match ends none remains.
 */
public final class FollowTicketTests {
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final String AREA = "follow_valley";
    private static final int SIDE = 12;
    private static final int CAP = 2;
    private static final int CHUNKS_PER_PAGE = 9;
    private static final int[] ROWS = {1, 2, 3};
    private static final double GOAL_X = 9 * 16 + 8.5;

    private FollowTicketTests() {}

    /** Batch cleanup: the area and its match. */
    public static void cleanup(ServerLevel level) {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null) {
            return;
        }
        GameTestTickets.releaseAll(level);
        server.pregeneration().cancelAll(server.server());
        for (AreaRecord r : List.copyOf(server.areas().all())) {
            if (AREA.equals(r.name())) {
                server.matches().disposeAreaMatch(r.id());
                server.areas().removeForTest(r.id());
            }
        }
    }

    /**
     * Three groups of 3, 2 and 1 march east across summary pages with {@code followTickets} = 2: at every tick the live
     * follow tickets are at most two pages' chunks, some are placed, the groups arrive, and when the match ends none is
     * left.
     */
    @StrategosTest(batch = "follow_tickets", solo = true, timeoutTicks = AreaClaimTests.PREGEN_TIMEOUT_TICKS)
    public static void followTicketsNeverExceedTheCapAndEndWithTheMatch(GameTestHelper h) {
        StrategosServer server = StrategosServer.get();
        ServerLevel level = h.getLevel();
        AreaRecord claimed =
                server.areas().claim(level.dimension(), AREA, new AreaShape(704, 640, ChunkMask.full(SIDE, SIDE)));
        var state = new Object() {
            @Nullable MatchRuntime rt;

            int maxTickets;

            int ticketsSeen;

            int settle;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    AreaRecord rec = server.areas().byId(claimed.id());
                    check(rec != null && rec.state() == AreaState.READY, "waiting for area READY");
                })
                .thenExecute(() -> {
                    AreaRecord ready = Objects.requireNonNull(server.areas().byId(claimed.id()));
                    long seed = Seeds.set("skeleton-20").skip(4).findFirst().orElseThrow();
                    MatchRuntime rt = server.matches().create(level, ready, MatchOptions.gameTest(seed, 64));
                    state.rt = rt;
                    for (int g = 0; g < ROWS.length; g++) {
                        rt.submit(
                                PlayerSlot.ADMIN,
                                new SpawnUnits(
                                        TemplateSet.DEBUG_WALKER,
                                        F0,
                                        new Vec2d(8.5, ROWS[g] * 16 + 8.5),
                                        ROWS.length - g,
                                        1.0));
                    }
                    rt.submit(PlayerSlot.ADMIN, new RuleChange("residentPages", "64")); // 144 pages: 80 are evicted
                    rt.submit(PlayerSlot.ADMIN, new RuleChange("followTickets", String.valueOf(CAP)));
                })
                .thenWaitUntil(() -> {
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    check(rt.core() != null && rt.core().queries().unitHandles().length == 6, "waiting for the units");
                    MatchQueries q = rt.core().queries();
                    check(q.config().rules().residentPages() == 64, "waiting for the rule");
                    for (int row : ROWS) {
                        for (int px = 2; px <= 8; px++) {
                            check(
                                    q.pageState(row * SIDE + px) == MatchQueries.PageState.SUMMARY,
                                    "waiting for page (" + px + ", " + row + ") to be evicted");
                        }
                    }
                })
                .thenExecute(() -> {
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    int[] handles = rt.core().queries().unitHandles();
                    for (int g = 0; g < ROWS.length; g++) {
                        List<Integer> group = new java.util.ArrayList<>();
                        for (int handle : handles) {
                            UnitView v = rt.core().queries().unit(handle);
                            if (v != null && (int) (v.z() / 16) == ROWS[g]) {
                                group.add(handle);
                            }
                        }
                        check(group.size() == ROWS.length - g, "group " + g + " has " + group.size() + " units");
                        rt.submit(
                                PlayerSlot.ADMIN,
                                Move.replace(
                                        UnitSet.of(group.stream()
                                                .mapToInt(Integer::intValue)
                                                .toArray()),
                                        new Vec2d(GOAL_X, ROWS[g] * 16 + 8.5)));
                    }
                })
                .thenWaitUntil(() -> {
                    int live = followTickets(level);
                    state.maxTickets = Math.max(state.maxTickets, live);
                    state.ticketsSeen += live > 0 ? 1 : 0;
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    for (int handle : rt.core().queries().unitHandles()) {
                        UnitView v = Objects.requireNonNull(rt.core().queries().unit(handle));
                        check(v.x() > GOAL_X - 6, "unit at x=" + v.x() + " has not arrived (tickets " + live + ")");
                    }
                })
                .thenExecute(() -> {
                    check(state.ticketsSeen > 0, "no follow ticket was ever placed");
                    check(
                            state.maxTickets <= CAP * CHUNKS_PER_PAGE,
                            "up to " + state.maxTickets + " follow tickets live; cap " + CAP + " pages x 9 chunks");
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    server.matches().end(rt.id());
                })
                .thenWaitUntil(() -> {
                    state.settle++;
                    check(state.settle >= 3, "waiting for the distance manager to settle");
                })
                .thenExecute(() -> {
                    MatchRuntime rt = Objects.requireNonNull(state.rt);
                    check(followTickets(level) == 0, followTickets(level) + " follow tickets after the match ended");
                    check(rt.existingFollowTickets().held() == 0, "the match still holds its follow tickets");
                })
                .thenSucceed();
    }

    /**
     * Two adjacent pages are wanted: the chunks their 3 x 3 squares share are ticketed once, and when one page's want
     * ends they stay loaded while the other stands (a ticket the distance manager keeps once per chunk must not go with
     * the first page). Drives {@link FollowTickets} directly, without a match.
     */
    @StrategosTest(batch = "follow_tickets_shared", solo = true, timeoutTicks = AreaClaimTests.PREGEN_TIMEOUT_TICKS)
    public static void adjacentPagesKeepTheirSharedChunksWhileEitherWantStands(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        int originX = 760;
        int originZ = 760;
        MatchSpace space = new MatchSpace(
                level.dimension(),
                new BlockPos(originX * 16, level.getMinBuildHeight(), originZ * 16),
                8 * 16,
                8 * 16,
                level.getMinBuildHeight(),
                level.getMaxBuildHeight() - 1);
        FollowTickets tickets = new FollowTickets(level, space, new PageJobs(space, 4));
        var state = new Object() {
            long tick;

            int settle;
        };
        h.startSequence()
                .thenExecute(() -> {
                    tickets.want(3, 3);
                    tickets.want(4, 3);
                    tickets.endTick(++state.tick, 8);
                })
                .thenWaitUntil(() -> {
                    tickets.want(3, 3);
                    tickets.want(4, 3);
                    tickets.endTick(++state.tick, 8);
                    Set<Long> live = followChunks(level);
                    check(
                            live.size() == 12,
                            "waiting for the 12 chunks of two adjacent pages (6 shared): " + live.size());
                    for (int x = originX + 2; x <= originX + 5; x++) {
                        for (int z = originZ + 2; z <= originZ + 4; z++) {
                            check(level.getChunkSource().getChunkNow(x, z) != null, "chunk " + x + "," + z + " loads");
                        }
                    }
                })
                .thenExecute(() -> {
                    // page 3's want ends, page 4's stands: only the chunks of page 3 alone go
                    tickets.want(4, 3);
                    tickets.endTick(++state.tick, 8);
                })
                .thenWaitUntil(() -> {
                    tickets.want(4, 3);
                    tickets.endTick(++state.tick, 8);
                    state.settle++;
                    check(state.settle >= 3, "waiting for the distance manager to settle");
                    Set<Long> live = followChunks(level);
                    Set<Long> expected = new HashSet<>();
                    for (int x = originX + 3; x <= originX + 5; x++) {
                        for (int z = originZ + 2; z <= originZ + 4; z++) {
                            expected.add(ChunkPos.asLong(x, z));
                        }
                    }
                    check(live.equals(expected), "page 4's nine chunks stay, and only they: " + live.size());
                    for (long chunk : expected) {
                        check(
                                level.getChunkSource().getChunkNow(ChunkPos.getX(chunk), ChunkPos.getZ(chunk)) != null,
                                "a shared chunk was unloaded");
                    }
                })
                .thenExecute(tickets::release)
                .thenWaitUntil(() -> {
                    check(followChunks(level).isEmpty(), "waiting for the release");
                })
                .thenSucceed();
    }

    /** The chunks that hold a {@link FollowTickets#TICKET} (see {@link #followTickets}). */
    private static Set<Long> followChunks(ServerLevel level) {
        Set<Long> chunks = new HashSet<>();
        try {
            DistanceManager manager = level.getChunkSource().chunkMap.getDistanceManager();
            java.lang.reflect.Field field = DistanceManager.class.getDeclaredField("tickets");
            field.setAccessible(true);
            for (Map.Entry<?, ?> e : ((Map<?, ?>) field.get(manager)).entrySet()) {
                for (Object ticket : (Iterable<?>) e.getValue()) {
                    if (FollowTickets.TICKET.equals(((Ticket<?>) ticket).getType())) {
                        chunks.add((Long) e.getKey());
                    }
                }
            }
            return chunks;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot read the distance manager's tickets", e);
        }
    }

    /**
     * The tickets of {@link FollowTickets#TICKET} the level's distance manager holds. Its {@code tickets} map
     * (DistanceManager.java:43, package-private, reached through ChunkMap.getDistanceManager) is the only place that
     * lists every ticket of a chunk (as AreaClaimTests reads the pregeneration's).
     */
    private static int followTickets(ServerLevel level) {
        try {
            DistanceManager manager = level.getChunkSource().chunkMap.getDistanceManager();
            java.lang.reflect.Field field = DistanceManager.class.getDeclaredField("tickets");
            field.setAccessible(true);
            int count = 0;
            for (Object set : ((Map<?, ?>) field.get(manager)).values()) {
                for (Object ticket : (Iterable<?>) set) {
                    if (FollowTickets.TICKET.equals(((Ticket<?>) ticket).getType())) {
                        count++;
                    }
                }
            }
            return count;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot read the distance manager's tickets", e);
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            throw new GameTestAssertException(message);
        }
    }
}
