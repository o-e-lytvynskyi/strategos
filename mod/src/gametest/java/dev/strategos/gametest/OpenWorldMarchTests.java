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
import dev.strategos.mod.server.body.BodyInvariant;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRuntime;
import java.util.List;
import java.util.Objects;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import org.jspecify.annotations.Nullable;

/**
 * M13 T12 (CORE-09, §1.4): an army crosses an area whose far part is not loaded. No player is near and the area's only
 * forced chunk is its corner, so the chunks the army walks through are unloaded; the core still holds their pages
 * (full simulation, the default {@code residentPages}) or only their summaries (a cap of 64: abstract travel and follow
 * tickets). The march over summaries takes as long as the march over resident pages, within 10 %; no unit ever has two
 * bodies, and none is lost. The scene's helpers also serve {@link MaterialiseOnceTests}.
 */
public final class OpenWorldMarchTests {
    private static final FactionSlot F0 = new FactionSlot(0);

    /**
     * The area's box in chunks (an area is at least 8 chunks each way); its mask keeps rows 1 to 4: 120 pages, 56 of them
     * over a cap of 64.
     */
    static final int PAGES_X = 30;

    static final int PAGES_Z = 8;

    /** The army's row of pages; it walks east along it. */
    static final int ROW = 2;

    static final int ARMY = 20;
    static final int CAP = 64;
    static final double START_X = 8.5;
    static final double GOAL_X = (PAGES_X - 2) * 16 + 8.5;
    static final double ROW_Z = ROW * 16 + 8.5;
    private static final double ARRIVED_WITHIN = 10;
    private static final double TOLERANCE = 0.10;
    private static final String AREA = "march_valley";

    private OpenWorldMarchTests() {}

    /** Batch cleanup: the area, its match and the invariant switch. */
    public static void cleanup(ServerLevel level) {
        cleanup(level, AREA);
    }

    static void cleanup(ServerLevel level, String area) {
        BodyInvariant.enableChecks(false);
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null) {
            return;
        }
        GameTestTickets.releaseAll(level);
        server.pregeneration().cancelAll(server.server());
        for (AreaRecord r : List.copyOf(server.areas().all())) {
            if (area.equals(r.name())) {
                server.matches().disposeAreaMatch(r.id());
                server.areas().removeForTest(r.id());
            }
        }
    }

    /** The state of one march. */
    static final class March {
        @Nullable MatchRuntime rt;

        int[] handles = new int[0];
        long orderedAt;
        long arrivedAt = -1;
        long nextCheck;
        int maxBodies;
    }

    static AreaRecord claim(StrategosServer server, ServerLevel level, String name, int originX, int originZ) {
        return server.areas()
                .claim(
                        level.dimension(),
                        name,
                        new AreaShape(
                                originX, originZ, ChunkMask.of(PAGES_X, PAGES_Z, (cx, cz) -> cz >= 1 && cz <= 4)));
    }

    static void areaReady(StrategosServer server, AreaRecord claimed) {
        AreaRecord rec = server.areas().byId(claimed.id());
        check(rec != null && rec.state() == AreaState.READY, "waiting for area READY");
    }

    /** A match on the area with an army at the west end; {@code cap} 0 keeps the default {@code residentPages}. */
    static void startMatch(
            StrategosServer server, ServerLevel level, AreaRecord claimed, March m, int cap, boolean persistent) {
        AreaRecord ready = Objects.requireNonNull(server.areas().byId(claimed.id()));
        long seed = Seeds.set("skeleton-20").skip(5).findFirst().orElseThrow();
        MatchRuntime rt = server.matches()
                .create(level, ready, MatchOptions.gameTest(seed, 64).withPersistent(persistent));
        m.rt = rt;
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, F0, new Vec2d(START_X, ROW_Z), ARMY, 1.0));
        if (cap > 0) {
            rt.submit(PlayerSlot.ADMIN, new RuleChange("residentPages", String.valueOf(cap)));
        }
    }

    /** The army exists and the pages along its row are as the cap says: resident, or (a cap) summaries. */
    static void armyAndPagesSettled(March m, int cap, ServerLevel level, AreaRecord claimed) {
        MatchRuntime rt = Objects.requireNonNull(m.rt);
        check(rt.core() != null && rt.core().queries().unitHandles().length == ARMY, "waiting for the army");
        MatchQueries q = rt.core().queries();
        for (int px = 4; px < PAGES_X - 3; px++) {
            MatchQueries.PageState want = cap > 0 ? MatchQueries.PageState.SUMMARY : MatchQueries.PageState.RESIDENT;
            check(q.pageState(ROW * PAGES_X + px) == want, "waiting for page " + px + " of the row to be " + want);
        }
        AreaShape shape = claimed.shape();
        for (int px = PAGES_X - 6; px < PAGES_X; px++) {
            check(
                    level.getChunkSource().getChunkNow(shape.originChunkX() + px, shape.originChunkZ() + ROW) == null,
                    "waiting for the chunk " + px + " of the row to unload");
        }
    }

    /** Orders the whole army east to the far end. */
    static void order(March m) {
        MatchRuntime rt = Objects.requireNonNull(m.rt);
        m.handles = rt.core().queries().unitHandles();
        m.orderedAt = rt.core().queries().tick();
        m.nextCheck = m.orderedAt;
        m.arrivedAt = -1;
        rt.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(m.handles), new Vec2d(GOAL_X, ROW_Z)));
    }

    /**
     * One step of watching a march: every 20 ticks the unit count is constant and no unit has two bodies; notes the
     * arrival tick. Returns whether the whole army is at the goal.
     */
    static boolean watch(March m, ServerLevel level) {
        MatchRuntime rt = Objects.requireNonNull(m.rt);
        MatchQueries q = Objects.requireNonNull(rt.core()).queries();
        long tick = q.tick();
        if (tick >= m.nextCheck) {
            m.nextCheck = tick + 20;
            invariants(m, level);
        }
        if (m.arrivedAt < 0 && atGoal(q)) {
            m.arrivedAt = tick;
        }
        return m.arrivedAt >= 0;
    }

    /** The unit count is {@link #ARMY} and the level holds at most one body per handle. */
    static void invariants(March m, ServerLevel level) {
        MatchRuntime rt = Objects.requireNonNull(m.rt);
        int units = Objects.requireNonNull(rt.core()).queries().unitHandles().length;
        check(units == ARMY, "the army has " + units + " units");
        BodyInvariant.onePerHandle(rt.id(), rt.bodies(), level);
        m.maxBodies = Math.max(m.maxBodies, rt.bodies().count());
    }

    private static boolean atGoal(MatchQueries q) {
        for (int handle : q.unitHandles()) {
            UnitView v = Objects.requireNonNull(q.unit(handle));
            if (Math.abs(v.x() - GOAL_X) > ARRIVED_WITHIN || Math.abs(v.z() - ROW_Z) > ARRIVED_WITHIN) {
                return false;
            }
        }
        return true;
    }

    /**
     * 20 walkers cross a 30 x 4-page area along its row, first with every page resident (the default cap), then with a
     * cap of 64 pages, which leaves the row's pages as summaries. The far chunks are unloaded before each march. Both
     * arrive; the capped march takes within 10 % of the resident one; one body per handle at the end and every 20 ticks.
     */
    @StrategosTest(batch = "march_cross", solo = true, timeoutTicks = 2 * AreaClaimTests.PREGEN_TIMEOUT_TICKS)
    public static void armyCrossesUnloadedChunks(GameTestHelper h) {
        StrategosServer server = StrategosServer.get();
        ServerLevel level = h.getLevel();
        BodyInvariant.enableChecks(true);
        AreaRecord claimed = claim(server, level, AREA, 900, 640);
        March resident = new March();
        March capped = new March();
        var seq = h.startSequence().thenWaitUntil(() -> areaReady(server, claimed));
        for (March m : List.of(resident, capped)) {
            int cap = m == resident ? 0 : CAP;
            seq = seq.thenExecute(() -> startMatch(server, level, claimed, m, cap, false))
                    .thenWaitUntil(() -> armyAndPagesSettled(m, cap, level, claimed))
                    .thenExecute(() -> order(m))
                    .thenWaitUntil(() -> {
                        boolean arrived = watch(m, level);
                        check(
                                arrived,
                                "the army has not arrived, tick "
                                        + Objects.requireNonNull(m.rt)
                                                .core()
                                                .queries()
                                                .tick());
                    })
                    .thenExecute(() -> {
                        invariants(m, level);
                        server.matches().dispose(Objects.requireNonNull(m.rt).id());
                    });
        }
        seq.thenExecute(() -> {
                    long a = resident.arrivedAt - resident.orderedAt;
                    long b = capped.arrivedAt - capped.orderedAt;
                    System.out.println(
                            "[OpenWorldMarchTests] arrival ticks: all resident " + a + ", cap " + CAP + " " + b);
                    check(
                            Math.abs(b - a) <= TOLERANCE * a,
                            "the capped march took " + b + " ticks, the resident one " + a + ": more than 10 % apart");
                })
                .thenSucceed();
    }

    static void check(boolean ok, String message) {
        if (!ok) {
            throw new GameTestAssertException(message);
        }
    }
}
