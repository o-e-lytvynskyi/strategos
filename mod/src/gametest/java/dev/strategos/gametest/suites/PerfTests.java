package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.PerfVerdicts.MS;
import static dev.strategos.gametest.suites.PerfVerdicts.gated;
import static dev.strategos.gametest.suites.PerfVerdicts.scaled;
import static dev.strategos.gametest.suites.PerfVerdicts.verdict;
import static dev.strategos.gametest.suites.PerfVerdicts.write;
import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import com.google.gson.JsonObject;
import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SetStance;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Stance;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.Phase;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.aura.AuraStore;
import dev.strategos.core.sim.stats.StatBreakdown;
import dev.strategos.core.sim.world.WritePriority;
import dev.strategos.core.sim.world.WriteSite;
import dev.strategos.core.testkit.BattleScene;
import dev.strategos.core.testkit.BudgetCheck;
import dev.strategos.core.testkit.EconomyScene;
import dev.strategos.core.testkit.FirstLoopScene;
import dev.strategos.core.testkit.M10Scene;
import dev.strategos.core.testkit.MvpScene;
import dev.strategos.core.testkit.Percentiles;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.TerritoryScene;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.PathLoad;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.gametest.TickPacer;
import dev.strategos.gametest.net.MockViewer;
import dev.strategos.gametest.suites.PerfVerdicts.Window;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.persist.MatchData;
import dev.strategos.mod.server.world.BlockChangeRouter;
import dev.strategos.mod.server.world.BlockWriter;
import dev.strategos.mod.server.world.PageJobs;
import dev.strategos.mod.server.world.ProtectedBlockIndex;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The L6 perf GameTests (spec 7.6), one per batch, in their own run ({@code runGameTestPerf}). Each samples the foreign
 * CPU load over its window and writes its JSON with the percentiles and a verdict: {@code pass} or {@code fail} for a
 * gate listed in {@code strategos.perf.gates}, {@code report-only} for one that is not, and {@code invalid} when the
 * mean foreign load is above 0.25, in which case the test asserts nothing and the Gradle guard stops the build.
 */
public final class PerfTests {
    private static final Vec2d WEST = new Vec2d(8.5, 8.5);
    private static final Vec2d EAST = new Vec2d(39.5, 39.5);
    private static final int WARM_UP = 200;
    private static final int SAMPLES = 600;
    private static final int NEIGHBOUR_OFFSET = 52;
    private static final int REORDER_EVERY = 120;
    private static final int MOUNTED = 200;
    private static final int WRITER_WARM_UP = 100;
    private static final int WRITES_PER_TICK = 64;
    private static final int GROUP_RESULTS_TICKS = 5;
    private static final int PATH_WARM_UP = 2;
    private static final int PATH_RUNS = 10;

    private PerfTests() {}

    /**
     * UNIT-05.5: 300 standing units cost at most 30 % of the same 300 walking, budget A's p50 each over {@value
     * #SAMPLES} ticks after {@value #WARM_UP} of warm-up. A standing and a walking match live side by side (the second
     * on a copy of the arena) and every server tick steps both, so the two modes share the JVM's profile and the
     * machine's background load. The match stepped first in a tick pays for the caches the rest of the tick left cold,
     * so two rounds swap the order, each contributing half the samples of each mode. The walking match is sent across
     * and back every {@value #REORDER_EVERY} ticks. Gated under {@code a}; writes {@code idle_300.json}.
     */
    @StrategosTest(batch = "perf_idle", arena = "arena_flat_48", timeoutTicks = 3_000)
    public static void idle300CostsAThird(GameTestHelper h) {
        Window window = new Window();
        var state = new Object() {
            final Pair[] pair = new Pair[1];
            final long[] idle = new long[SAMPLES];
            final long[] moving = new long[SAMPLES];
            final long[] idleAdapter = new long[SAMPLES];
            final long[] movingAdapter = new long[SAMPLES];
            final long[][] idlePhases = new long[dev.strategos.core.sim.Phase.values().length][SAMPLES];
            final long[][] movingPhases = new long[dev.strategos.core.sim.Phase.values().length][SAMPLES];
            List<String> phaseNames = List.of();
        };
        var sequence = h.startSequence().thenExecute(() -> TickPacer.pace(true));
        for (int round = 0; round < 2; round++) {
            boolean standingFirst = round == 0;
            int offset = round * (SAMPLES / 2);
            sequence = sequence.thenExecute(() -> state.pair[0] = Pair.spawn(h, standingFirst))
                    .thenWaitUntil(() -> check(state.pair[0].ready(), "the 600 units and bodies are not there yet"))
                    .thenWaitUntil(() -> {
                        Pair p = state.pair[0];
                        long tick = core(p.walking).queries().tick();
                        if (p.orderedAt < 0 || tick - p.orderedAt >= REORDER_EVERY) {
                            if (p.orderedAt < 0) {
                                p.from = tick;
                                window.start();
                            }
                            reorder(p.walking, p.toEast);
                            p.toEast = !p.toEast;
                            p.orderedAt = tick;
                        }
                        if (tick - p.from >= WARM_UP) {
                            int at = offset + p.samples++;
                            var standingTimers = core(p.standing).timers();
                            var walkingTimers = core(p.walking).timers();
                            state.idle[at] = standingTimers.lastTotalNanos();
                            state.moving[at] = walkingTimers.lastTotalNanos();
                            state.idleAdapter[at] = standingTimers.lastAdapterNanos();
                            state.movingAdapter[at] = walkingTimers.lastAdapterNanos();
                            samplePhases(state.idlePhases, at, standingTimers.lastPhaseNanos());
                            samplePhases(state.movingPhases, at, walkingTimers.lastPhaseNanos());
                            state.phaseNames = walkingTimers.phaseNames();
                            if (p.samples % 20 == 0) {
                                window.sampleForeignLoad();
                            }
                        }
                        check(p.samples >= SAMPLES / 2, "sampling: " + p.samples + " of " + SAMPLES / 2);
                    })
                    .thenExecute(() -> state.pair[0].dispose(h));
        }
        sequence.thenExecute(() -> {
                    TickPacer.pace(false);
                    long idle = Percentiles.percentile(state.idle, 0.50);
                    long moving = Percentiles.percentile(state.moving, 0.50);
                    double ratio = (double) idle / moving;
                    boolean over = ratio > 0.30;
                    String verdict =
                            window.gateInvalid() ? "invalid" : !gated("a") ? "report-only" : over ? "fail" : "pass";
                    JsonObject json = new JsonObject();
                    json.addProperty("test", "idle_300");
                    json.addProperty("gate", "a");
                    json.addProperty("idleP50", idle);
                    json.addProperty("movingP50", moving);
                    json.addProperty("ratio", ratio);
                    json.addProperty("limit", 0.30);
                    json.addProperty("interleaved", true);
                    json.addProperty("warmUpTicksPerMode", WARM_UP);
                    json.addProperty("samplesPerMode", SAMPLES);
                    json.addProperty("idleAdapterP50", Percentiles.percentile(state.idleAdapter, 0.5));
                    json.addProperty("movingAdapterP50", Percentiles.percentile(state.movingAdapter, 0.5));
                    json.add("idlePhaseP50Ns", phaseMedians(state.phaseNames, state.idlePhases));
                    json.add("movingPhaseP50Ns", phaseMedians(state.phaseNames, state.movingPhases));
                    window.addTo(json);
                    json.addProperty("verdict", verdict);
                    write("idle_300", json);
                    check(!verdict.equals("fail"), "300 standing units cost " + ratio + " of 300 walking, over 0.30");
                })
                .thenSucceed();
    }

    /** A standing and a walking match of one round of {@link #idle300CostsAThird}. */
    private static final class Pair {
        final MatchRuntime standing;
        final MatchRuntime walking;
        long from = -1;
        long orderedAt = -1;
        boolean toEast = true;
        int samples;

        private Pair(MatchRuntime standing, MatchRuntime walking) {
            this.standing = standing;
            this.walking = walking;
        }

        /** Creates both matches, the one stepped first in each tick first. */
        static Pair spawn(GameTestHelper h, boolean standingFirst) {
            if (standingFirst) {
                MatchRuntime standing = spawnArena(h, 0);
                return new Pair(standing, spawnArena(h, NEIGHBOUR_OFFSET));
            }
            MatchRuntime walking = spawnArena(h, NEIGHBOUR_OFFSET);
            return new Pair(spawnArena(h, 0), walking);
        }

        boolean ready() {
            return core(standing).queries().unitCount() == 300
                    && standing.bodies().count() == 300
                    && core(walking).queries().unitCount() == 300
                    && walking.bodies().count() == 300;
        }

        void dispose(GameTestHelper h) {
            StrategosServer.get().matches().dispose(standing.id());
            StrategosServer.get().matches().dispose(walking.id());
            unforceNeighbour(h, walking.space());
        }
    }

    /**
     * A match over a copy of the arena {@code offsetX} blocks east of it (floor and air laid, chunks kept loaded), 150
     * walkers in each corner as in the single-match test.
     */
    private static MatchRuntime spawnArena(GameTestHelper h, int offsetX) {
        BlockPos corner = h.absolutePos(BlockPos.ZERO);
        MatchSpace space = new MatchSpace(
                h.getLevel().dimension(), corner.offset(offsetX, 0, 0), 48, 48, corner.getY(), corner.getY() + 3);
        if (offsetX > 0) {
            for (int cx = space.minChunk().x; cx <= space.maxChunk().x; cx++) {
                for (int cz = space.minChunk().z; cz <= space.maxChunk().z; cz++) {
                    h.getLevel().setChunkForced(cx, cz, true);
                }
            }
            for (int x = 0; x < 48; x++) {
                for (int z = 0; z < 48; z++) {
                    BlockPos at = space.origin().offset(x, 0, z);
                    h.getLevel().setBlock(at, Blocks.SMOOTH_STONE.defaultBlockState(), 2);
                    for (int y = 1; y < 4; y++) {
                        h.getLevel().setBlock(at.above(y), Blocks.AIR.defaultBlockState(), 2);
                    }
                }
            }
        }
        MatchRuntime rt = MatchFixture.create(h, space, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(0), WEST, 150, 6));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(1), EAST, 150, 6));
        return rt;
    }

    private static void unforceNeighbour(GameTestHelper h, MatchSpace space) {
        for (int cx = space.minChunk().x; cx <= space.maxChunk().x; cx++) {
            for (int cz = space.minChunk().z; cz <= space.maxChunk().z; cz++) {
                h.getLevel().setChunkForced(cx, cz, false);
            }
        }
    }

    private static void samplePhases(long[][] samples, int at, long[] phases) {
        for (int p = 0; p < phases.length; p++) {
            samples[p][at] = phases[p];
        }
    }

    private static JsonObject phaseMedians(List<String> names, long[][] samples) {
        JsonObject json = new JsonObject();
        for (int p = 0; p < names.size(); p++) {
            json.addProperty(names.get(p), Percentiles.percentile(samples[p], 0.5));
        }
        return json;
    }

    /**
     * Budget A (PERF-01.1, QA-07.2): one match's tick with 600 walking units, p50 <= 5 ms and p99 <= 10 ms. Paced at
     * 20 ticks a second: unpaced, the {@value #SAMPLES} samples took about 0.4 s, shorter than the foreign-load
     * sampler's one-second interval (M10 follow-up 4); paced they span {@value #SAMPLES} x 50 ms = 30 s.
     */
    @StrategosTest(batch = "perf_walk", arena = "arena_flat_48", timeoutTicks = 1_200)
    public static void walk600BudgetA(GameTestHelper h) {
        MatchRuntime rt = MatchFixture.create(h, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(0), WEST, 300, 6));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(1), EAST, 300, 6));
        Window window = new Window();
        var state = new Object() {
            long firstOrderAt = -1;
            long orderedAt = -1;
            boolean toEast = true;
            int samples;
            long[] total = new long[SAMPLES];
        };
        h.startSequence()
                .thenExecute(() -> TickPacer.pace(true))
                .thenWaitUntil(() -> check(
                        core(rt).queries().unitCount() == 600 && rt.bodies().count() == 600,
                        "the 600 units and bodies are not there yet"))
                .thenWaitUntil(() -> {
                    long tick = core(rt).queries().tick();
                    if (state.orderedAt < 0 || tick - state.orderedAt >= REORDER_EVERY) {
                        reorder(rt, state.toEast);
                        state.toEast = !state.toEast;
                        state.orderedAt = tick;
                        if (state.firstOrderAt < 0) {
                            state.firstOrderAt = tick;
                        }
                    }
                    if (tick - state.firstOrderAt >= WARM_UP) {
                        if (state.samples == 0) {
                            window.start();
                        }
                        state.total[state.samples++] = core(rt).timers().lastTotalNanos();
                        if (state.samples % 20 == 0) {
                            window.sampleForeignLoad();
                        }
                    }
                    check(state.samples >= SAMPLES, "sampling: " + state.samples + " of " + SAMPLES);
                })
                .thenExecute(() -> {
                    TickPacer.pace(false);
                    long[] mspt = Arrays.stream(h.getLevel().getServer().getTickTimesNanos())
                            .filter(n -> n > 0)
                            .toArray();
                    JsonObject extra = new JsonObject();
                    extra.addProperty("mspt_p50_ns", Percentiles.percentile(mspt, 0.50));
                    extra.addProperty("mspt_p99_ns", Percentiles.percentile(mspt, 0.99));
                    verdict(
                            h,
                            "walk_600",
                            "a",
                            new BudgetCheck("budget A", scaled(5 * MS), scaled(10 * MS)),
                            state.total,
                            window,
                            extra);
                })
                .thenSucceed();
    }

    /**
     * UNIT-06.3: a mounted unit costs the server at most 20 % more than a foot unit. {@value #MOUNTED} spearmen walk
     * across the arena as in budget A (reordered every {@value #REORDER_EVERY} ticks), then the same number of
     * horsemen; each run's p50 of the core step plus the body adapter over {@value #SAMPLES} ticks follows {@value
     * #WARM_UP} of warm-up. Gated under {@code a}; writes {@code mounted_cost.json}.
     */
    @StrategosTest(batch = "perf_mounted", arena = "arena_flat_48", timeoutTicks = 4_000)
    public static void mountedCost(GameTestHelper h) {
        Window window = new Window();
        var foot = new Walkers(h, TemplateSet.INFANTRY);
        var mounted = new Walkers(h, new TemplateId("strategos:unit/horseman"));
        h.startSequence()
                .thenExecute(() -> TickPacer.pace(true))
                .thenExecute(foot::spawn)
                .thenWaitUntil(() -> foot.walk(window))
                .thenExecute(foot::dispose)
                .thenExecute(mounted::spawn)
                .thenWaitUntil(() -> mounted.walk(window))
                .thenExecute(() -> {
                    TickPacer.pace(false);
                    mounted.dispose();
                    long footP50 = Percentiles.percentile(foot.total, 0.50);
                    long mountedP50 = Percentiles.percentile(mounted.total, 0.50);
                    double ratio = (double) mountedP50 / footP50;
                    boolean over = ratio > 1.20;
                    String verdict =
                            window.gateInvalid() ? "invalid" : !gated("a") ? "report-only" : over ? "fail" : "pass";
                    JsonObject json = new JsonObject();
                    json.addProperty("test", "mounted_cost");
                    json.addProperty("gate", "a");
                    json.addProperty("units", MOUNTED);
                    json.addProperty("footP50", footP50);
                    json.addProperty("mountedP50", mountedP50);
                    json.addProperty("footAdapterP50", Percentiles.percentile(foot.adapter, 0.50));
                    json.addProperty("mountedAdapterP50", Percentiles.percentile(mounted.adapter, 0.50));
                    json.addProperty("ratio", ratio);
                    json.addProperty("limit", 1.20);
                    json.addProperty("warmUpTicks", WARM_UP);
                    json.addProperty("samples", SAMPLES);
                    window.addTo(json);
                    json.addProperty("verdict", verdict);
                    write("mounted_cost", json);
                    check(!verdict.equals("fail"), "mounted units cost " + ratio + " of foot units, over 1.20");
                })
                .thenSucceed();
    }

    /** One run of {@value #MOUNTED} walkers of a template, two factions crossing the arena and back. */
    private static final class Walkers {
        private final GameTestHelper h;
        private final TemplateId template;
        private final long[] total = new long[SAMPLES];
        private final long[] adapter = new long[SAMPLES];
        private @Nullable MatchRuntime rt;
        private long firstOrderAt = -1;
        private long orderedAt = -1;
        private boolean toEast = true;
        private int samples;

        Walkers(GameTestHelper h, TemplateId template) {
            this.h = h;
            this.template = template;
        }

        void spawn() {
            MatchRuntime match = MatchFixture.create(h, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
            match.submit(PlayerSlot.ADMIN, new SpawnUnits(template, new FactionSlot(0), WEST, MOUNTED / 2, 8));
            match.submit(PlayerSlot.ADMIN, new SpawnUnits(template, new FactionSlot(1), EAST, MOUNTED / 2, 8));
            rt = match;
        }

        void dispose() {
            if (rt != null) {
                StrategosServer.get().matches().dispose(rt.id());
            }
        }

        /** One tick of the run: place, order, warm up, then sample; throws until {@value #SAMPLES} are in. */
        void walk(Window window) {
            MatchRuntime match = java.util.Objects.requireNonNull(rt);
            if (samples == 0 && firstOrderAt < 0) {
                check(
                        core(match).queries().unitCount() == MOUNTED
                                && match.bodies().count() == MOUNTED,
                        "the " + MOUNTED + " units and bodies are not there yet");
            }
            long tick = core(match).queries().tick();
            if (orderedAt < 0 || tick - orderedAt >= REORDER_EVERY) {
                reorder(match, toEast);
                toEast = !toEast;
                orderedAt = tick;
                if (firstOrderAt < 0) {
                    firstOrderAt = tick;
                }
            }
            if (tick - firstOrderAt >= WARM_UP && samples < SAMPLES) {
                if (samples == 0) {
                    window.start();
                }
                total[samples] = core(match).timers().lastTotalNanos();
                adapter[samples] = core(match).timers().lastAdapterNanos();
                samples++;
                if (samples % 20 == 0) {
                    window.sampleForeignLoad();
                }
            }
            check(samples >= SAMPLES, template.value() + " sampling: " + samples + " of " + SAMPLES);
        }
    }

    /**
     * QA-19.3, budget E's first look (report-only until PERF-05 gates it): what one acknowledging mock viewer at the
     * arena's centre receives while 600 units walk as in budget A, per tick and per packet type, ours and vanilla's.
     */
    @StrategosTest(batch = "perf_viewer", arena = "arena_flat_48", timeoutTicks = 1_200)
    public static void viewerBytes600(GameTestHelper h) {
        MatchRuntime rt = MatchFixture.create(h, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(0), WEST, 300, 6));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(1), EAST, 300, 6));
        Vec3 centre = h.absoluteVec(new Vec3(24, 2, 24));
        MockViewer viewer = MockViewer.join(h.getLevel(), "strategos-perf", centre.x, centre.y, centre.z, 4);
        viewer.capture().keep(false);
        var state = new Object() {
            long firstOrderAt = -1;
            long orderedAt = -1;
            boolean toEast = true;
            int samples;
            long last;
            final long[] perTick = new long[SAMPLES];
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    viewer.poll();
                    check(
                            core(rt).queries().unitCount() == 600 && rt.bodies().count() == 600,
                            "the 600 units and bodies are not there yet");
                })
                .thenWaitUntil(() -> {
                    viewer.poll();
                    long tick = core(rt).queries().tick();
                    if (state.orderedAt < 0 || tick - state.orderedAt >= REORDER_EVERY) {
                        reorder(rt, state.toEast);
                        state.toEast = !state.toEast;
                        state.orderedAt = tick;
                        if (state.firstOrderAt < 0) {
                            state.firstOrderAt = tick;
                        }
                    }
                    if (tick - state.firstOrderAt == WARM_UP) {
                        viewer.bytes().clear();
                        state.last = 0;
                    } else if (tick - state.firstOrderAt > WARM_UP && state.samples < SAMPLES) {
                        long now = viewer.bytes().bytes();
                        state.perTick[state.samples++] = now - state.last;
                        state.last = now;
                    }
                    check(state.samples >= SAMPLES, "sampling: " + state.samples + " of " + SAMPLES);
                })
                .thenExecute(() -> {
                    JsonObject json = new JsonObject();
                    json.addProperty("test", "viewer_bytes_600");
                    json.addProperty("gate", "e");
                    json.addProperty("unit", "bytes per tick");
                    json.addProperty("samples", SAMPLES);
                    json.addProperty("p50", Percentiles.percentile(state.perTick, 0.50));
                    json.addProperty("p95", Percentiles.percentile(state.perTick, 0.95));
                    json.addProperty("p99", Percentiles.percentile(state.perTick, 0.99));
                    json.addProperty("max", Arrays.stream(state.perTick).max().orElse(0));
                    json.addProperty("bytesPerSecond", viewer.bytes().bytes() * 20 / SAMPLES);
                    json.addProperty("budgetBytesPerSecond", 100 * 1024);
                    json.addProperty("verdict", "report-only");
                    json.add("viewer", viewer.bytes().toJson());
                    write("viewer_bytes_600", json);
                    viewer.close();
                    check(
                            viewer.bytes().failures().isEmpty(),
                            "unencodable packets: " + viewer.bytes().failures());
                })
                .thenSucceed();
    }

    /**
     * Budget G (PERF-01.1, CORE-07.6): saving a 500-unit match's blob, median <= 100 ms over ten saves, one every 20
     * ticks, so the foreign load is sampled every 20 ticks of the window like the other tests'.
     */
    @StrategosTest(batch = "perf_snapshot", arena = "arena_flat_48", timeoutTicks = 600)
    public static void snapshot500BudgetG(GameTestHelper h) {
        MatchRuntime rt = MatchFixture.create(
                h, MatchFixture.options(SimHarness.DEFAULT_SEED, h).withPersistent(true));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(0), WEST, 250, 6));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(1), EAST, 250, 6));
        Window window = new Window();
        long[] saves = new long[10];
        GameTestSequence sequence = h.startSequence()
                .thenWaitUntil(() -> check(core(rt).queries().unitCount() == 500, "the 500 units are not there yet"))
                .thenExecute(() -> reorder(rt, true))
                .thenExecuteAfter(20, window::start);
        for (int i = 0; i < saves.length; i++) {
            int save = i;
            sequence.thenExecuteAfter(20, () -> {
                MatchData data = rt.data();
                check(data != null, "the saved match has no blob");
                long start = System.nanoTime();
                CompoundTag tag = data.save(new CompoundTag(), h.getLevel().registryAccess());
                saves[save] = System.nanoTime() - start;
                check(tag.contains("snapshot"), "the blob saved no snapshot");
                window.sampleForeignLoad();
            });
        }
        sequence.thenExecute(() -> verdict(
                        h,
                        "snapshot_500",
                        "g",
                        new BudgetCheck("budget G", scaled(100 * MS), Long.MAX_VALUE),
                        saves,
                        window,
                        new JsonObject()))
                .thenSucceed();
    }

    /**
     * BLD-15.4: the writer's cost at its full budget: 64 blocks a tick, stone and air in turn over four 16 x 16 sites
     * that take turns, 600 ticks after 100 of warm-up; the samples are the {@code setBlock} time of each tick's 64
     * writes. A gate under {@code c}: the owner approved its limits on 2026-10-23, 5 % of budget C for a tick's
     * writes at p99 (1.15 ms) and a tenth of that at the median.
     */
    @StrategosTest(batch = "perf_writer", arena = "arena_flat_48", timeoutTicks = 1_200)
    public static void blockWriterCost(GameTestHelper h) {
        MatchRuntime rt = MatchFixture.create(h, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        ServerLevel level = h.getLevel();
        BlockWriter writer = StrategosServer.get().writer();
        int ticks = WRITER_WARM_UP + SAMPLES + 8;
        int perSite = ticks * WRITES_PER_TICK / 4;
        BlockState[] states = {Blocks.STONE.defaultBlockState(), Blocks.AIR.defaultBlockState()};
        for (int site = 0; site < 4; site++) {
            BlockPos corner = rt.space().origin().offset(site % 2 * 16, 2, site / 2 * 16);
            for (int i = 0; i < perSite; i++) {
                writer.enqueue(
                        level,
                        new WriteSite(rt.id().value(), site + 1),
                        WritePriority.CONSTRUCTION,
                        corner.offset(i % 16, 0, i / 16 % 16),
                        states[i / 256 % 2],
                        0);
            }
        }
        Window window = new Window();
        var state = new Object() {
            long lastNanos = writer.writeNanos();
            long lastPlacements = writer.placements();
            int seen;
            int samples;
            long[] perTick = new long[SAMPLES];
            long[] perBlock = new long[SAMPLES];
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    long nanos = writer.writeNanos() - state.lastNanos;
                    long placed = writer.placements() - state.lastPlacements;
                    state.lastNanos = writer.writeNanos();
                    state.lastPlacements = writer.placements();
                    if (placed > 0 && state.seen++ >= WRITER_WARM_UP) {
                        if (state.samples == 0) {
                            window.start();
                        }
                        state.perTick[state.samples] = nanos;
                        state.perBlock[state.samples++] = nanos / placed;
                        if (state.samples % 20 == 0) {
                            window.sampleForeignLoad();
                        }
                    }
                    check(state.samples >= SAMPLES, "sampling: " + state.samples + " of " + SAMPLES);
                })
                .thenExecute(() -> {
                    StrategosServer.get().matches().dispose(rt.id());
                    JsonObject extra = new JsonObject();
                    extra.addProperty("ns_per_block_p50", Percentiles.percentile(state.perBlock, 0.50));
                    extra.addProperty("ns_per_block_p99", Percentiles.percentile(state.perBlock, 0.99));
                    extra.addProperty("blocks_per_tick", WRITES_PER_TICK);
                    verdict(
                            h,
                            "block_writer_cost",
                            "c",
                            new BudgetCheck("the writer's 64 blocks a tick", scaled(115_000), scaled(1_150_000)),
                            state.perTick,
                            window,
                            extra);
                })
                .thenSucceed();
    }

    /**
     * PATH-15.4: page capture and publication on the main thread with every page of a 48 x 48 match changing every 8
     * ticks: at most 4 pages captured a tick, and the capture plus the join of due pages (with the inline executor,
     * their builds too) at most 0.4 ms at p95 over 600 ticks. Also PATH-15.6, for the S8 report: what the block-change
     * router costs per change outside any match.
     */
    @StrategosTest(batch = "perf_pages", arena = "arena_flat_48", timeoutTicks = 1_200)
    public static void pageCaptureAndPublication(GameTestHelper h) {
        MatchRuntime rt = MatchFixture.create(h, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        Window window = new Window();
        var state = new Object() {
            int ticks;
            int samples;
            int mostCaptured;
            long[] nanos = new long[SAMPLES];
        };
        h.startSequence()
                .thenWaitUntil(() -> check(core(rt).queries().pageRefs().size() == 9, "prewarm"))
                .thenWaitUntil(() -> {
                    int t = state.ticks++;
                    if (t % 8 == 0) {
                        for (int page = 0; page < 9; page++) {
                            BlockPos at = new BlockPos(page % 3 * 16 + 8, 2, page / 3 * 16 + 8);
                            h.setBlock(at, (t / 8) % 2 == 0 ? Blocks.STONE : Blocks.AIR);
                        }
                    }
                    if (t >= WRITER_WARM_UP) {
                        if (state.samples == 0) {
                            window.start();
                        }
                        state.nanos[state.samples++] =
                                rt.pages().lastCaptureNanos() + rt.pages().lastJoinNanos();
                        state.mostCaptured =
                                Math.max(state.mostCaptured, rt.pages().lastCaptured());
                        if (state.samples % 20 == 0) {
                            window.sampleForeignLoad();
                        }
                    }
                    check(state.samples >= SAMPLES, "sampling: " + state.samples + " of " + SAMPLES);
                })
                .thenExecute(() -> {
                    check(state.mostCaptured <= PageJobs.PER_TICK, state.mostCaptured + " pages captured in a tick");
                    check(
                            rt.pages().captured() > 9 + 60,
                            "too few rebuilds: " + rt.pages().captured());
                    JsonObject extra = new JsonObject();
                    extra.addProperty("pages_captured", rt.pages().captured());
                    extra.addProperty("most_pages_a_tick", state.mostCaptured);
                    extra.addProperty("router_ns_outside_matches", routerNanos(h));
                    verdict(
                            h,
                            "page_capture_and_publication",
                            "pages",
                            new BudgetCheck("page capture and publication", Long.MAX_VALUE, Long.MAX_VALUE),
                            state.nanos,
                            window,
                            extra);
                    long p95 = Percentiles.percentile(state.nanos, 0.95);
                    if (!window.gateInvalid()) {
                        check(p95 <= scaled(400_000), "capture and publication take " + p95 + " ns at p95");
                    }
                })
                .thenSucceed();
    }

    /**
     * PATH-15.5, budget G: a 512² region of the test world, 64 blocks high, prewarms in at most 30 s of wall time (every
     * page captured, built and published on the first tick), and its nav takes at most 32 MB.
     */
    @StrategosTest(batch = "perf_prewarm", arena = "arena_flat_48", timeoutTicks = 2_000)
    public static void prewarm512Generated(GameTestHelper h) {
        BlockPos corner = h.absolutePos(BlockPos.ZERO);
        BlockPos origin = new BlockPos(corner.getX() + 8_192, corner.getY(), corner.getZ());
        MatchSpace space =
                new MatchSpace(h.getLevel().dimension(), origin, 512, 512, origin.getY(), origin.getY() + 63);
        long start = System.nanoTime();
        // This remote region has no player or arena tickets. Since M13, capture only reads loaded chunks.
        // Generate the whole footprint in this tick, inside the same budget as capture and publication.
        for (int cx = space.minChunk().x; cx <= space.maxChunk().x; cx++) {
            for (int cz = space.minChunk().z; cz <= space.maxChunk().z; cz++) {
                h.getLevel().getChunk(cx, cz);
            }
        }
        MatchRuntime rt = MatchFixture.create(h, space, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        h.startSequence()
                .thenWaitUntil(() -> {
                    int pages = core(rt).queries().pageRefs().size();
                    check(
                            pages == 1_024,
                            "prewarm: " + pages + "/1024 pages after " + (System.nanoTime() - start) / MS + " ms");
                })
                .thenExecute(() -> {
                    long millis = (System.nanoTime() - start) / MS;
                    long bytes = core(rt).queries().navigationBytes();
                    JsonObject json = new JsonObject();
                    json.addProperty("test", "prewarm_512_generated");
                    json.addProperty("prewarm_ms", millis);
                    json.addProperty("nav_bytes", bytes);
                    write("prewarm_512_generated", json);
                    check(millis <= 30_000, "the prewarm took " + millis + " ms");
                    check(bytes <= 32L << 20, "nav takes " + bytes + " bytes");
                })
                .thenSucceed();
    }

    /**
     * BLD-07.4: a protected-block lookup costs the same in an index of 64 full sections as in one of 4 — the ratio of
     * their median times under 3. It ran in every verify as a unit test and failed under parallel Gradle workers; here
     * it runs alone, under the foreign-load guard, and an invalid window asserts nothing (#22).
     */
    @StrategosTest(batch = "perf_protected", arena = "arena_flat_48", timeoutTicks = 200)
    public static void protectedLookupCost(GameTestHelper h) {
        Window window = new Window();
        h.startSequence()
                .thenExecute(() -> {
                    window.start();
                    double small = nanosPerLookup(4);
                    double large = nanosPerLookup(64);
                    double ratio = large / small;
                    boolean invalid = window.gateInvalid();
                    JsonObject json = new JsonObject();
                    json.addProperty("test", "protected_lookup_ratio");
                    json.addProperty("gate", "protected");
                    json.addProperty("ns_per_lookup_4_sections", small);
                    json.addProperty("ns_per_lookup_64_sections", large);
                    json.addProperty("ratio", ratio);
                    json.addProperty("ratioLimit", 3.0);
                    json.addProperty("verdict", invalid ? "invalid" : ratio < 3 ? "pass" : "fail");
                    window.addTo(json);
                    write("protected_lookup_ratio", json);
                    if (!invalid) {
                        check(ratio < 3, String.format(Locale.ROOT, "%.1f ns at 64 sections, %.1f at 4", large, small));
                    }
                })
                .thenSucceed();
    }

    /** The median time of a lookup in an index of {@code sections} full sections, over a million lookups, seven times. */
    private static double nanosPerLookup(int sections) {
        ProtectedBlockIndex index = new ProtectedBlockIndex();
        BlockPos[] probes = new BlockPos[1 << 16];
        int stride = Math.max(1, sections * 4096 / probes.length); // probes spread over every section
        int seen = 0;
        int n = 0;
        for (int s = 0; s < sections; s++) {
            for (int x = 0; x < 16; x++) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        BlockPos pos = new BlockPos(s * 16 + x, 64 + y, z);
                        index.protect(pos, 1, 1 + x);
                        if (seen++ % stride == 0 && n < probes.length) {
                            probes[n++] = pos;
                        }
                    }
                }
            }
        }
        for (int k = n; k < probes.length; k++) {
            // Equal probe-object working sets: reusing references here gave the small index only
            // 16K position objects while the large one dereferenced 64K distinct objects.
            BlockPos pos = probes[(k * 7919) % n];
            probes[k] = new BlockPos(pos.getX(), pos.getY(), pos.getZ());
        }
        long[] runs = new long[7];
        long sink = 0;
        for (int r = 0; r < runs.length + 3; r++) { // three to warm up
            long start = System.nanoTime();
            for (int k = 0; k < 1_000_000; k++) {
                sink += index.owner(probes[(k * 40503) & (probes.length - 1)]);
            }
            if (r >= 3) {
                runs[r - 3] = System.nanoTime() - start;
            }
        }
        check(sink > 0, "the probes found no protected block");
        Arrays.sort(runs);
        return runs[runs.length / 2] / 1e6;
    }

    /**
     * PATH-16.4, budget D: {@link PathLoad} with the match rules' defaults (spike S7's {@code k}, delivery and W) and
     * the server's path threads, {@value #PATH_WARM_UP} runs to warm up and {@value #PATH_RUNS} measured, their ticks and
     * latencies pooled: the main thread's path work at most 2 ms at p99, and the results of the 100-unit order behind
     * 200 requests within 5 ticks at p95.
     */
    @StrategosTest(batch = "perf_paths", arena = "arena_flat_48", timeoutTicks = 200)
    public static void pathBudgetD(GameTestHelper h) {
        Window window = new Window();
        h.startSequence()
                .thenExecute(() -> {
                    MatchRules d = MatchRules.DEFAULTS;
                    MatchRules rules = PathLoad.rules(d.delivery(), d.pathK(), d.admissionW());
                    PathLoad load = new PathLoad();
                    for (int k = 0; k < PATH_WARM_UP; k++) {
                        load.run(rules, StrategosServer.get().jobs());
                    }
                    window.start();
                    List<PathLoad.Result> runs = new ArrayList<>();
                    for (int k = 0; k < PATH_RUNS; k++) {
                        runs.add(load.run(rules, StrategosServer.get().jobs()));
                        window.sampleForeignLoad();
                    }
                    PathLoad.Result r = PathLoad.Result.pooled(runs);
                    JsonObject extra = new JsonObject();
                    extra.addProperty("threads", StrategosServer.get().jobs().threads());
                    extra.addProperty("delivery", d.delivery().id());
                    extra.addProperty("k", d.pathK());
                    extra.addProperty("w", d.admissionW());
                    extra.addProperty("join_p99_ns", r.joinP99());
                    extra.addProperty("group_p50_ticks", r.groupP50());
                    extra.addProperty("group_p95_ticks", r.groupP95());
                    extra.addProperty("group_max_ticks", r.groupMax());
                    extra.addProperty("all_p95_ticks", r.allP95());
                    extra.addProperty("ticks_measured", r.ticks());
                    extra.addProperty("unfinished_joins", r.stats().unfinished());
                    verdict(
                            h,
                            "path_budget_d",
                            "d",
                            new BudgetCheck("budget D", Long.MAX_VALUE, scaled(2 * MS)),
                            r.work(),
                            window,
                            extra);
                    if (!window.gateInvalid() && gated("d")) {
                        check(
                                r.groupP95() <= GROUP_RESULTS_TICKS,
                                "the 100-unit order's results take " + r.groupP95() + " ticks at p95");
                    }
                })
                .thenSucceed();
    }

    /**
     * PATH-09.3, budget D at 600 units: {@link PathLoad#groups}, four groups of 150 sent across the proving ground at
     * once, with the rules' defaults and the server's path threads, one run to warm up and three measured, their ticks
     * pooled: the main thread's path work at most 2 ms at p99, and at most a tenth of the requests one by one would
     * make (members that trade places in the same tick may ask together again).
     */
    @StrategosTest(batch = "perf_group_paths", arena = "arena_flat_48", timeoutTicks = 200)
    public static void groupPathsBudgetD(GameTestHelper h) {
        Window window = new Window();
        h.startSequence()
                .thenExecute(() -> {
                    MatchRules d = MatchRules.DEFAULTS;
                    MatchRules rules = PathLoad.rules(d.delivery(), d.pathK(), d.admissionW());
                    PathLoad load = new PathLoad();
                    load.groups(rules, StrategosServer.get().jobs());
                    window.start();
                    List<PathLoad.Result> runs = new ArrayList<>();
                    for (int k = 0; k < 3; k++) {
                        runs.add(load.groups(rules, StrategosServer.get().jobs()));
                        window.sampleForeignLoad();
                    }
                    PathLoad.Result r = PathLoad.Result.pooled(runs);
                    JsonObject extra = new JsonObject();
                    extra.addProperty("threads", StrategosServer.get().jobs().threads());
                    extra.addProperty("units", 4 * PathLoad.GROUP_OF);
                    extra.addProperty("join_p99_ns", r.joinP99());
                    extra.addProperty("answers_p95_ticks", r.allP95());
                    extra.addProperty("requests_last_run", r.stats().requests());
                    extra.addProperty("group_requests_last_run", r.stats().groupRequests());
                    extra.addProperty("joins_last_run", r.stats().joins());
                    extra.addProperty("ticks_measured", r.ticks());
                    verdict(
                            h,
                            "group_paths_budget_d",
                            "d",
                            new BudgetCheck("budget D, group paths", Long.MAX_VALUE, scaled(2 * MS)),
                            r.work(),
                            window,
                            extra);
                    check(
                            r.stats().groupRequests() >= 4,
                            "group requests: " + r.stats().groupRequests());
                    check(
                            r.stats().requests() <= 60,
                            "600 units in groups made " + r.stats().requests() + " requests, over a tenth of 600");
                })
                .thenSucceed();
    }

    /**
     * PERF-05.1–2 (M1 spec §8.5): the crowd soak, 600 units on the proving ground under 12,000 ticks of seeded
     * orders (unless {@code strategos.soak.ticks} shortens them), two seated viewers at its centre. It fails on a failed order, more than 1 nudge per 1,000 unit
     * orders or a unit more than 400 ticks without progress, and, for each gate listed, on a broken budget: A p50 at most
     * 5 ms and p99 at most 10 ms; B p95 at most 17 ms, the tick less the same arena's median tick without units; C p95
     * at most 23 ms, the tick with our handlers' time before it; D p99 at most 2 ms; E at most 100 KB/s per viewer; G
     * nav at most 32 MB. Writes {@code crowd_soak_600.json} and the match's journal beside it.
     */
    @StrategosTest(batch = "perf_soak", arena = "arena_flat_48", timeoutTicks = 80_000)
    public static void crowdSoak600(GameTestHelper h) {
        PerfSoaks.crowdSoak600(h);
    }

    /**
     * PERF-05.3: the stress pass, 1,200 units under 2,400 ticks of seeded orders: only budget C, p95 at
     * most 50 ms, gates; the rest is reported. Writes {@code stress_1200.json}.
     */
    @StrategosTest(batch = "perf_stress", arena = "arena_flat_48", timeoutTicks = 80_000)
    public static void stress1200(GameTestHelper h) {
        PerfSoaks.stress1200(h);
    }

    /**
     * CMB-02.6 (M2 spec §6): the melee soak, two factions of 100 spearmen on the proving ground, each on its bank of the
     * river with half at each ford, sent at each other with attack-move; a wave ends when a side is gone or after 600
     * ticks, and both are filled up to 100 and sent again, for 6,000 ticks paced at 20 a second; two seated viewers at
     * the centre. Budgets A, B and C gate as in the crowd soak; the rest is reported. Writes
     * {@code melee_soak_200.json}.
     */
    @StrategosTest(batch = "perf_melee", arena = "arena_flat_48", timeoutTicks = 40_000)
    public static void meleeSoak200(GameTestHelper h) {
        PerfSoaks.meleeSoak200(h);
    }

    /**
     * PERF-06.1, .2 and .4 (M3 spec §6): the first loop on the proving ground for {@code strategos.firstLoop.ticks}
     * ticks (18,000, 15 game minutes, paced at 20 a second): two factions of 60 workers gathering and 40 spearmen in
     * waves across the fords, 20 buildings and three constructions running ({@link FirstLoopScene}), two seated viewers
     * at the centre. Budgets A–E gate as in the crowd soak, G on nav and on one save of the blob in the window, and A's
     * p95 per unit at most 15 % over M1's; the report adds the placements', the writer's and the fx's times. Writes
     * {@code first_loop_soak.json} and the match's journal.
     */
    @StrategosTest(batch = "perf_first_loop", arena = "arena_flat_48", timeoutTicks = 40_000)
    public static void firstLoopSoak(GameTestHelper h) {
        PerfSoaks.firstLoopSoak(h);
    }

    /**
     * PERF-06.3: the first loop at twice its scale, 400 units and six constructions, for 6,000 ticks: budget C's p95 at most 50 ms gates, the rest is reported. Writes {@code
     * first_loop_stress.json}.
     */
    @StrategosTest(batch = "perf_first_loop_stress", arena = "arena_flat_48", timeoutTicks = 20_000)
    public static void firstLoopStress(GameTestHelper h) {
        PerfSoaks.firstLoopStress(h);
    }

    /**
     * PERF-07.1, .2 and .4 (M4 spec §6): the economy on the proving ground for {@code strategos.economy.ticks} ticks
     * (18,000, 15 game minutes, paced at 20 a second): two factions of 75 workers at trees, quarries, mines, fields and
     * sheep, 75 spearmen in waves across the fords, towns of 28 buildings with five constructions and two repairs
     * running ({@link EconomyScene}), two seated viewers at the centre. Budgets A–E gate as in the crowd soak, G on nav
     * and on one save of the blob in the window, and A's p95 per unit at most 15 % over M3's first loop; the report adds
     * the placements', the writer's, the fx's, the node index's and the dropsite queries' times. Writes
     * {@code economy_soak.json} and the match's journal.
     */
    @StrategosTest(batch = "perf_economy", arena = "arena_flat_48", timeoutTicks = 40_000)
    public static void economySoak(GameTestHelper h) {
        PerfSoaks.economySoak(h);
    }

    /**
     * PERF-07.3: the economy at twice its scale, 600 workers and soldiers, ten constructions and four repairs, for
     * 6,000 ticks: budget C's p95 at most 50 ms gates, the rest is reported. Writes {@code
     * economy_stress.json}.
     */
    @StrategosTest(batch = "perf_economy_stress", arena = "arena_flat_48", timeoutTicks = 20_000)
    public static void economyStress(GameTestHelper h) {
        PerfSoaks.economyStress(h);
    }

    @StrategosTest(batch = "perf_m7_multiplayer", arena = "arena_flat_48", timeoutTicks = 45_000)
    public static void m7Multiplayer(GameTestHelper h) {
        PerfSoaks.multiplayer(h, false);
    }

    @StrategosTest(batch = "perf_m7_stress", arena = "arena_flat_48", timeoutTicks = 20_000)
    public static void m7MultiplayerStress(GameTestHelper h) {
        PerfSoaks.multiplayer(h, true);
    }

    @StrategosTest(batch = "perf_m8_fog", arena = "arena_flat_48", timeoutTicks = 45_000)
    public static void m8Fog(GameTestHelper h) {
        PerfSoaks.m8Fog(h, false);
    }

    @StrategosTest(batch = "perf_m8_stress", arena = "arena_flat_48", timeoutTicks = 20_000)
    public static void m8FogStress(GameTestHelper h) {
        PerfSoaks.m8Fog(h, true);
    }

    @StrategosTest(batch = "perf_m12_startup", arena = "arena_flat_48", timeoutTicks = 40_000)
    public static void m12Startup(GameTestHelper h) {
        M12MapStartupPerf.run(h);
    }

    public static void releaseM12BaselineChunks(ServerLevel level) {
        M12Workload.releaseBaselineChunks(level);
    }

    @StrategosTest(batch = "perf_m12_workload", arena = "arena_flat_48", solo = true, timeoutTicks = 45_000)
    public static void m12Workload(GameTestHelper h) {
        PerfSoaks.m12(h, false);
    }

    @StrategosTest(batch = "perf_m12_workload_stress", arena = "arena_flat_48", solo = true, timeoutTicks = 20_000)
    public static void m12WorkloadStress(GameTestHelper h) {
        PerfSoaks.m12(h, true);
    }

    @StrategosTest(batch = "perf_m12_path_latency", arena = "arena_flat_48", solo = true, timeoutTicks = 20_000)
    public static void m12PathLatency(GameTestHelper h) {
        M12WorkloadProbes.paths(h);
    }

    @StrategosTest(batch = "perf_m12_network", arena = "arena_flat_48", solo = true, timeoutTicks = 20_000)
    public static void m12Network(GameTestHelper h) {
        M12WorkloadProbes.network(h);
    }

    @StrategosTest(batch = "perf_s11_battle", arena = "arena_flat_48", timeoutTicks = 8_000)
    public static void s11Battle(GameTestHelper h) {
        S11Bandwidth.start(h, S11Bandwidth.Scene.BATTLE);
    }

    @StrategosTest(batch = "perf_s11_pan", arena = "arena_flat_48", timeoutTicks = 8_000)
    public static void s11Pan(GameTestHelper h) {
        S11Bandwidth.start(h, S11Bandwidth.Scene.PAN);
    }

    @StrategosTest(batch = "perf_s11_fog", arena = "arena_flat_48", timeoutTicks = 8_000)
    public static void s11Fog(GameTestHelper h) {
        S11Bandwidth.start(h, S11Bandwidth.Scene.FOG);
    }

    @StrategosTest(batch = "perf_s11_construction", arena = "arena_flat_48", timeoutTicks = 8_000)
    public static void s11Construction(GameTestHelper h) {
        S11Bandwidth.start(h, S11Bandwidth.Scene.CONSTRUCTION);
    }

    /**
     * PERF-08 (M5 spec §6): the battle on the proving ground for {@code strategos.battle.ticks} ticks (6,000, 5 game
     * minutes, paced at 20 a second): two factions of 150 spearmen, archers and horsemen in waves across the fords to
     * the other's civic centre, the centres' arrows firing and ten workers garrisoned in each ({@link BattleScene}), two
     * seated viewers at the centre. Budgets A–E gate as in the economy soak, E being CMB-04's check 5, and A's p95 per
     * unit at most 15 % over M4's economy soak; the report adds the targeting's, the volleys', the shots' and the
     * damage's time a tick. Writes {@code battle_soak.json} and the match's journal.
     */
    @StrategosTest(batch = "perf_battle", arena = "arena_flat_48", timeoutTicks = 20_000)
    public static void battleSoak(GameTestHelper h) {
        PerfSoaks.battleSoak(h);
    }

    /**
     * PERF-08: the battle at twice its scale, 600 fighters, for 6,000 ticks: budget C's p95 at most 50 ms gates, the
     * rest is reported. Writes {@code battle_stress.json}.
     */
    @StrategosTest(batch = "perf_battle_stress", arena = "arena_flat_48", timeoutTicks = 20_000)
    public static void battleStress(GameTestHelper h) {
        PerfSoaks.battleStress(h);
    }

    /**
     * PERF-09 (M6 spec §2.22, §6), the MVP perf gate: MAP-02 under fog and {@code Victory.NONE} with 2 x 150 population
     * and 2 x 30 buildings all placed at the start ({@link MvpScene}), both factions played by the Hard computer, for
     * 36,000 ticks, 30 game minutes paced at 20 a second, autosaves included, two viewers seated. Budgets A-E and G
     * gate as in the battle soak, and C's p95 at most 15.3 ms (23 ms over D-18's fastest speed, 1.5); A's p95 per unit,
     * without the AI's phase, within 15 % of M5's battle soak (1.139 x M4's base). The report adds the AI's, the vision's
     * and the trackers' refresh time a tick. Writes {@code mvp_soak.json} and the match's journal.
     */
    @StrategosTest(batch = "perf_mvp", arena = "arena_flat_48", timeoutTicks = 60_000)
    public static void mvpSoak(GameTestHelper h) {
        PerfSoaks.mvpSoak(h);
    }

    /**
     * PERF-09: the MVP match at twice its scale, 2 x 300 population and 2 x 60 buildings, for 6,000 ticks: budget C's
     * p95 at most 50 ms gates, the rest is reported. Writes {@code mvp_stress.json}.
     */
    @StrategosTest(batch = "perf_mvp_stress", arena = "arena_flat_48", timeoutTicks = 20_000)
    public static void mvpStress(GameTestHelper h) {
        PerfSoaks.mvpStress(h);
    }

    /**
     * PERF-16 (M9 spec §2.13), the territory and garrison perf gate: MAP-02 under fog and {@code Victory.NONE} with 4 x
     * 150 population all placed at the start ({@link TerritoryScene}), all four played by the Hard computer, a churn
     * driver that completes, destroys or transfers a house or a sentry tower every 30 seconds and 40 units kept inside
     * centres, houses and towers, for 18,000 ticks, 15 game minutes paced at 20 a second, two viewers seated. Budgets A-C
     * and E gate as in the MVP soak (D and G are reported), and the territory never blocks a tick: its job's join waits
     * at most 0.5 ms (p99) on the tick thread and a recompute starts at most once in 20 ticks. The report adds {@code
     * systems.territory} and {@code systems.garrison}. Writes {@code territory_soak.json} and the match's journal.
     */
    @StrategosTest(batch = "perf_territory", arena = "arena_flat_48", timeoutTicks = 60_000)
    public static void territorySoak(GameTestHelper h) {
        PerfSoaks.territorySoak(h);
    }

    /**
     * PERF-16: the territory scene at twice its churn (every 15 seconds) and its garrisons (80 units), for 6,000 ticks:
     * budget C's p95 at most 50 ms gates, with the territory's join and cadence checks; the rest is reported. Writes
     * {@code territory_stress.json}.
     */
    @StrategosTest(batch = "perf_territory_stress", arena = "arena_flat_48", timeoutTicks = 20_000)
    public static void territoryStress(GameTestHelper h) {
        PerfSoaks.territoryStress(h);
    }

    /**
     * PERF-17 (M10 spec §2.20), the M10 perf gate: MAP-02 under fog and {@code Victory.NONE} with 4 x 150 population
     * ({@link M10Scene}), all four played by the Hard computer, a formation of 40 a faction marched back and forth, two
     * herds of wild boar in each quadrant, the horsemen's {@code charge} used on its cooldown and every faction taken to
     * City, for 18,000 ticks, 15 game minutes paced at 20 a second, two viewers seated. Budgets A-C and E gate as in the
     * territory soak (D and G are reported). The report adds {@code systems.formation}, {@code systems.fauna} and {@code
     * systems.ability}. Writes {@code m10_soak.json} and the match's journal.
     */
    @StrategosTest(batch = "perf_m10", arena = "arena_flat_48", timeoutTicks = 60_000)
    public static void m10Soak(GameTestHelper h) {
        PerfSoaks.m10Soak(h);
    }

    /**
     * PERF-17: the M10 scene at twice its load, 4 x 300 population, two formations of 40 a faction and four herds in
     * each quadrant, for 6,000 ticks: budget C's p95 at most 50 ms gates, the rest is reported. Writes {@code
     * m10_stress.json}.
     */
    @StrategosTest(batch = "perf_m10_stress", arena = "arena_flat_48", timeoutTicks = 20_000)
    public static void m10Stress(GameTestHelper h) {
        PerfSoaks.m10Stress(h);
    }

    /**
     * PERF-11 (M11 spec §2.10): three computers at {@code very_hard} on the team skirmish map, each at the population
     * cap (200), the fourth seat idle, for 18,000 ticks, 15 game minutes paced at 20 a second, two viewers seated. Budgets
     * A-C and E gate as in the territory soak (D and G are reported), and so do the AI phase's p95 at most 1 ms and the
     * longest think at most 5 ms. The report adds {@code ai}: the phase's p50, p95, p99 and largest, the think's time
     * (the slice) and the work units a think spends. Writes {@code m_11_ai.json}.
     */
    @StrategosTest(batch = "perf_m11_ai", arena = "arena_flat_48", timeoutTicks = 60_000)
    public static void m11Ai(GameTestHelper h) {
        PerfSoaks.m11Ai(h);
    }

    /**
     * PERF-13 (M13 spec §2.10): a 512 x 512 area on the forest fixture, claimed, two computers at Normal and no
     * commander, two survival walkers on loops in and out of the area, the default {@code residentPages}, for 18,000
     * ticks (15 game minutes) paced at 20 a second. Budgets A-C and G gate (D and E are reported), and the chunk
     * counters gate: Strategos holds tickets on at most {@code 1 + followTickets x 9} chunks, and loads none outside
     * the mask. The report adds {@code openWorld}. Writes {@code m_13_open_world.json}.
     */
    @StrategosTest(batch = "perf_m13_open_world", arena = "arena_flat_48", timeoutTicks = 150_000)
    public static void m13OpenWorld(GameTestHelper h) {
        OpenWorldPerf.start(h, "m_13_open_world", 0, false);
    }

    /**
     * PERF-13, the cap variant: the same scene for 6,000 ticks (five game minutes) at a cap of 256 resident pages, so
     * eviction, summaries and follow tickets work. Writes {@code m_13_open_world_cap.json}.
     */
    @StrategosTest(batch = "perf_m13_open_world_cap", arena = "arena_flat_48", timeoutTicks = 150_000)
    public static void m13OpenWorldCap(GameTestHelper h) {
        OpenWorldPerf.start(h, "m_13_open_world_cap", OpenWorldScene.CAP, true);
    }

    /**
     * PERF-18 (M14 spec §2.14): four factions at 150 units on {@code strategos:lakeside}, each with 8 catapults
     * bombarding a wave of spearmen, six ships (two fishing boats on a shoal, two transports shuttling a squad, two
     * warships duelling), six traders on their markets' route and one hero with its aura in a fight, for 18,000 ticks,
     * 15 game minutes paced at 20 a second, two viewers seated. Budgets A (p50 and p99), C, D and E gate under the default
     * {@code perf.gates}; B and G are reported. The
     * report adds {@code systems}: the splash, naval grid and trade timers. Writes {@code m_14_expansion.json}.
     */
    @StrategosTest(batch = "perf_m14_expansion", arena = "arena_flat_48", timeoutTicks = 60_000)
    public static void m14Expansion(GameTestHelper h) {
        M14Perf.expansion(h);
    }

    /**
     * PERF-18, the stress pass: the same scene at 300 units a faction for 6,000 ticks (five game minutes); budget C's
     * p95 at most 50 ms gates. Writes {@code m_14_expansion_stress.json}.
     */
    @StrategosTest(batch = "perf_m14_expansion_stress", arena = "arena_flat_48", timeoutTicks = 60_000)
    public static void m14ExpansionStress(GameTestHelper h) {
        M14Perf.stress(h);
    }

    /**
     * MATCH-05.4: the first loop played at 1.5 times its speed, 30 ticks a second, for 6,000
     * ticks: budget C's p95 at most 15.3 ms, so a tick still fits a 20-a-second budget's share, gates under {@code c};
     * the rest is reported. Writes {@code first_loop_fast.json}.
     */
    @StrategosTest(batch = "perf_first_loop_fast", arena = "arena_flat_48", timeoutTicks = 20_000)
    public static void firstLoopFast(GameTestHelper h) {
        PerfSoaks.firstLoopFast(h);
    }

    /**
     * CAM-03.5: what a panning commander costs in the chunk map: a mock commander, a spectator, pans 5 blocks a tick
     * across the arena while 600 units walk, and each tick the call each of its movement packets makes,
     * {@code ServerChunkCache#move}, is timed; at most 0.5 ms at p99, under gate {@code c}.
     */
    @StrategosTest(batch = "perf_commander", arena = "arena_flat_48", timeoutTicks = 1_400)
    public static void commanderPanMoveCost(GameTestHelper h) {
        MatchRuntime rt = MatchFixture.create(h, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(0), WEST, 300, 6));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(1), EAST, 300, 6));
        Vec3 corner = h.absoluteVec(new Vec3(0, 26, 24));
        MockViewer viewer = MockViewer.join(h.getLevel(), "strategos-pancst", corner.x, corner.y, corner.z, 8);
        viewer.capture().keep(true);
        StrategosServer.get().matches().join(rt, viewer.player().getUUID(), new PlayerSlot(0));
        StrategosServer.get().commanders().enter(viewer.player(), rt);
        Window window = new Window();
        var state = new Object() {
            double x = corner.x;
            double direction = 5;
            boolean placed;
            int ticks;
            int samples;
            final long[] nanos = new long[SAMPLES];
        };
        h.onEachTick(() -> {
            viewer.poll();
            for (var p : viewer.capture().of(ClientboundPlayerPositionPacket.class)) {
                viewer.player()
                        .connection
                        .handleAcceptTeleportPacket(
                                new net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket(
                                        p.getId()));
            }
            viewer.capture().clear();
            if (!state.placed) {
                state.placed = true;
                viewer.player().connection.teleport(state.x, corner.y, corner.z, 0, 55);
                return;
            }
            if (core(rt).queries().unitCount() < 600) {
                return;
            }
            if (state.ticks % REORDER_EVERY == 0) {
                reorder(rt, state.ticks / REORDER_EVERY % 2 == 0);
            }
            state.ticks++;
            state.x += state.direction;
            if (state.x > corner.x + 48 || state.x < corner.x) {
                state.direction = -state.direction;
                state.x += 2 * state.direction;
            }
            viewer.player()
                    .connection
                    .handleMovePlayer(
                            new ServerboundMovePlayerPacket.PosRot(state.x, corner.y, corner.z, 0, 55, false));
            long start = System.nanoTime();
            h.getLevel().getChunkSource().move(viewer.player());
            long took = System.nanoTime() - start;
            if (state.ticks > WARM_UP && state.samples < SAMPLES) {
                if (state.samples == 0) {
                    window.start();
                }
                state.nanos[state.samples++] = took;
                if (state.samples % 20 == 0) {
                    window.sampleForeignLoad();
                }
            }
            if (state.samples >= SAMPLES) {
                viewer.close();
                verdict(
                        h,
                        "commander_pan_move_cost",
                        "c",
                        new BudgetCheck("ChunkMap#move per panning commander", Long.MAX_VALUE, scaled(MS / 2)),
                        state.nanos,
                        window,
                        new JsonObject());
                h.succeed();
            }
        });
    }

    /**
     * CMB-14 (M14 spec §1.4, §7.2 T10): three heroes per faction at full population (300 units per faction: 1 of each
     * hero, 197 infantry and 100 workers, marching across the arena so covers update), measuring Budget A ({@code p50 <=
     * 5 ms}, {@code p99 <= 10 ms}) and reporting {@code UNIT_AI} phase time.
     */
    @StrategosTest(batch = "perf_m14_auras", arena = "arena_flat_48", timeoutTicks = 1_200)
    public static void m14Auras(GameTestHelper h) {
        MatchRuntime rt = MatchFixture.create(h, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        for (int f = 0; f < 2; f++) {
            FactionSlot faction = new FactionSlot(f);
            Vec2d pos = f == 0 ? WEST : EAST;
            rt.submit(
                    PlayerSlot.ADMIN,
                    new SpawnUnits(new TemplateId("strategos:unit/hero_strategos"), faction, pos, 1, 1));
            rt.submit(
                    PlayerSlot.ADMIN,
                    new SpawnUnits(new TemplateId("strategos:unit/hero_quartermaster"), faction, pos, 1, 1));
            rt.submit(
                    PlayerSlot.ADMIN,
                    new SpawnUnits(new TemplateId("strategos:unit/hero_shieldbearer"), faction, pos, 1, 1));
            rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.INFANTRY, faction, pos, 197, 5));
            rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.WORKER, faction, pos, 100, 5));
        }
        Window window = new Window();
        int unitAiIndex = Phase.UNIT_AI.ordinal();
        var state = new Object() {
            long firstOrderAt = -1;
            long orderedAt = -1;
            boolean toEast = true;
            int samples;
            long[] total = new long[SAMPLES];
            long[] unitAi = new long[SAMPLES];
        };
        h.startSequence()
                .thenExecute(() -> TickPacer.pace(true))
                .thenWaitUntil(() -> check(
                        core(rt).queries().unitCount() == 600 && rt.bodies().count() == 600,
                        "the 600 units and bodies are not there yet"))
                .thenExecute(() -> {
                    for (int f = 0; f < 2; f++) {
                        int[] handles = core(rt).queries().unitHandlesOf(new FactionSlot(f));
                        rt.submit(new PlayerSlot(f), new SetStance(UnitSet.of(handles), Stance.PASSIVE));
                    }
                })
                .thenWaitUntil(() -> {
                    long tick = core(rt).queries().tick();
                    if (state.orderedAt < 0 || tick - state.orderedAt >= REORDER_EVERY) {
                        reorder(rt, state.toEast);
                        state.toEast = !state.toEast;
                        state.orderedAt = tick;
                        if (state.firstOrderAt < 0) {
                            state.firstOrderAt = tick;
                        }
                    }
                    check(tick - state.firstOrderAt >= WARM_UP, "warming up: " + (tick - state.firstOrderAt));
                })
                .thenExecute(() -> {
                    assertM14AurasActive(rt);
                    window.start();
                })
                .thenWaitUntil(() -> {
                    long tick = core(rt).queries().tick();
                    if (tick - state.orderedAt >= REORDER_EVERY) {
                        reorder(rt, state.toEast);
                        state.toEast = !state.toEast;
                        state.orderedAt = tick;
                    }
                    state.total[state.samples] = core(rt).timers().lastTotalNanos();
                    state.unitAi[state.samples] = core(rt).timers().lastPhaseNanos()[unitAiIndex];
                    state.samples++;
                    if (state.samples % 20 == 0) {
                        window.sampleForeignLoad();
                    }
                    check(state.samples >= SAMPLES, "sampling: " + state.samples + " of " + SAMPLES);
                })
                .thenExecute(() -> {
                    TickPacer.pace(false);
                    JsonObject extra = new JsonObject();
                    extra.addProperty("unit_ai_p50_ns", Percentiles.percentile(state.unitAi, 0.50));
                    extra.addProperty("unit_ai_p99_ns", Percentiles.percentile(state.unitAi, 0.99));
                    verdict(
                            h,
                            "m14_auras",
                            "a",
                            new BudgetCheck("budget A", scaled(5 * MS), scaled(10 * MS)),
                            state.total,
                            window,
                            extra);
                })
                .thenSucceed();
    }

    private static void assertM14AurasActive(MatchRuntime rt) {
        AuraStore.Saved auras = core(rt).snapshot().play().auras();
        int battleCryIdx = auras.ids().indexOf("battle_cry");
        check(battleCryIdx >= 0, "battle_cry aura missing from snapshot");
        int[] emittersByFaction = new int[2];
        int sampledSoldier = -1;
        for (AuraStore.Row row : auras.rows()) {
            if (row.targets().isEmpty()) {
                continue;
            }
            UnitView emitter = core(rt).queries().unit(row.emitter());
            check(emitter != null, "aura emitter missing from live units");
            int faction = emitter.faction().value();
            if (faction >= 0 && faction < emittersByFaction.length) {
                emittersByFaction[faction]++;
            }
            if (sampledSoldier < 0 && row.aura() == battleCryIdx) {
                sampledSoldier = row.targets().getFirst();
            }
        }
        check(
                emittersByFaction[0] >= 3 && emittersByFaction[1] >= 3,
                "expected >= 3 active aura emitters per faction, got " + Arrays.toString(emittersByFaction));
        check(sampledSoldier >= 0, "no soldier covered by battle_cry aura");
        StatBreakdown hack = core(rt).queries().stats(sampledSoldier, CorePaths.MELEE_HACK);
        check(
                hack != null && Math.abs(hack.result() - hack.base() * 1.15) < 1e-4,
                "sampled soldier near hero_strategos lacks +15% attack modifier: " + hack);
    }

    /** What the router costs per block change outside any match, averaged over 100,000 calls. */
    private static long routerNanos(GameTestHelper h) {
        StrategosServer s = StrategosServer.get();
        BlockPos far = h.absolutePos(BlockPos.ZERO).offset(100_000, 0, 0);
        long start = System.nanoTime();
        for (int i = 0; i < 100_000; i++) {
            BlockChangeRouter.route(
                    s, h.getLevel(), far, Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState());
        }
        return (System.nanoTime() - start) / 100_000;
    }

    private static void reorder(MatchRuntime rt, boolean toEast) {
        for (int f = 0; f < 2; f++) {
            Vec2d target = (f == 0) == toEast ? EAST : WEST;
            int[] units = core(rt).queries().unitHandlesOf(new FactionSlot(f));
            rt.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(units), target));
        }
    }
}
