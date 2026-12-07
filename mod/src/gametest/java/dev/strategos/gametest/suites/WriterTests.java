package dev.strategos.gametest.suites;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.port.JobExecutor;
import dev.strategos.core.protocol.SpawnTreasure;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.econ.FactionTreasury;
import dev.strategos.core.sim.econ.TreasureTemplate;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.core.sim.world.WritePriority;
import dev.strategos.core.sim.world.WriteScheduler;
import dev.strategos.core.sim.world.WriteSite;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.world.BlockWriter;
import dev.strategos.mod.server.world.SliceCapture;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** The block writer (BLD-15) in a real level. */
public final class WriterTests {
    private static final int PER_SITE = 120;
    private static final int OWNER = 7;
    private static final TemplateId IRON_CACHE = new TemplateId("strategos:treasure/iron_cache");

    private WriterTests() {}

    /** One write as the writer made it. */
    private record Wrote(long tick, WriteSite site, BlockPos pos) {}

    /** What a site asked for: the writes in order. */
    private record Asked(WriteSite site, BlockPos pos, BlockState state, int owner) {}

    /**
     * M3 T5 (spec §1.6 row 5): a capture taken while the core's writes still wait in the writer shows them, so a page the
     * adapter rebuilds never brings back a block the core has removed or hides one it has placed; the capture names the
     * tick it followed. The control: the same column in the level itself is still air.
     */
    @StrategosTest(batch = "writer_capture", timeoutTicks = 100, solo = true)
    public static void aCaptureHoldsTheWritersWaitingWrites(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockWriter writer = StrategosServer.get().writer();
        MatchRuntime rt = MatchFixture.create(h, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        BlockPos at = rt.space().origin().offset(3, 2, 3);
        PageCoord page = new PageCoord(0, 0);
        int x0 = rt.space().origin().getX();
        int z0 = rt.space().origin().getZ();
        h.startSequence()
                .thenExecute(() -> {
                    Units.check(level.getBlockState(at).isAir(), "the column is not air to start with");
                    writer.enqueue(
                            level,
                            new WriteSite(rt.id().value(), 1),
                            WritePriority.CONSTRUCTION,
                            at,
                            Blocks.STONE.defaultBlockState(),
                            0);
                    var pending = writer.pendingIn(
                            level,
                            rt.id().value(),
                            new BlockPos(x0, rt.space().minY(), z0),
                            new BlockPos(x0 + 15, rt.space().maxY(), z0 + 15));
                    Units.check(pending.size() == 1, "waiting writes in the page: " + pending);
                    TerrainPage captured = JobExecutor.inline()
                            .submit(SliceCapture.capture(
                                    level,
                                    rt.space(),
                                    page,
                                    StrategosServer.get().blockClasses(),
                                    StrategosServer.get().materials(),
                                    pending,
                                    rt.tick()))
                            .join();
                    VoxelSlice slice = VoxelSlice.decode(captured.slice());
                    short cls = slice.get(3, at.getY() - rt.space().minY(), 3);
                    Units.check(
                            BlockClass.top(cls) == 16 && BlockClass.is(cls, BlockClass.STANDABLE),
                            "the voxel is " + cls);
                    Units.check(captured.sampleTick() == rt.tick(), "sampled at " + captured.sampleTick());
                    Units.check(level.getBlockState(at).isAir(), "the write was made before the capture");
                })
                .thenSucceed();
    }

    /**
     * BLD-15.1 and .3: saturated queues in two matches, two sites each. At most 64 writes a tick, each site at most
     * every 4 ticks, every write with {@code OwnWrite} set, in exactly the order {@link WriteScheduler} gives the same
     * queues, and the protected blocks recorded. Solo: it watches the server's one writer.
     */
    @StrategosTest(batch = "writer", timeoutTicks = 200, solo = true)
    public static void budgetHoldsAcrossTwoMatches(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockWriter writer = StrategosServer.get().writer();
        MatchRuntime a = MatchFixture.create(h, 0, 0, 14, 32, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        MatchRuntime b = MatchFixture.create(h, 18, 0, 14, 32, MatchFixture.options(SimHarness.DEFAULT_SEED + 1, h));
        List<Asked> asked = new ArrayList<>();
        for (MatchRuntime rt : List.of(a, b)) {
            for (int site = 1; site <= 2; site++) {
                BlockPos origin = rt.space().origin().above(2);
                for (int i = 0; i < PER_SITE; i++) {
                    BlockPos pos = origin.offset(i % 14, i / 14 % 2, (site - 1) * 16 + i / 28);
                    asked.add(new Asked(
                            new WriteSite(rt.id().value(), site),
                            pos,
                            Blocks.STONE.defaultBlockState(),
                            site == 1 ? OWNER : 0));
                }
            }
        }
        List<Wrote> wrote = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        writer.observe((l, tick, site, pos, state) -> {
            if (!writer.ownWrite().active()) {
                problems.add("a write at " + pos + " without OwnWrite");
            }
            if (site.match() == a.id().value() || site.match() == b.id().value()) {
                wrote.add(new Wrote(tick, site, pos.immutable()));
            }
        });
        for (Asked w : asked) {
            writer.enqueue(level, w.site(), WritePriority.CONSTRUCTION, w.pos(), w.state(), w.owner());
        }
        h.startSequence()
                .thenWaitUntil(() ->
                        h.assertTrue(wrote.size() >= asked.size(), wrote.size() + " of " + asked.size() + " written"))
                .thenExecute(() -> {
                    writer.observe(null);
                    check(h, problems.isEmpty(), String.join("; ", problems));
                    checkBudgetAndBursts(h, wrote);
                    checkOrder(h, asked, wrote);
                    for (Asked w : asked) {
                        check(h, level.getBlockState(w.pos()).is(Blocks.STONE), "no stone at " + w.pos());
                        check(
                                h,
                                writer.protectedBlocks(level).owner(w.pos()) == w.owner(),
                                w.pos() + " is protected by "
                                        + writer.protectedBlocks(level).owner(w.pos()) + ", not " + w.owner());
                        check(
                                h,
                                writer.protectedBlocks(level).matchOf(w.pos())
                                        == (w.owner() == 0 ? 0 : w.site().match()),
                                w.pos() + " is protected for match "
                                        + writer.protectedBlocks(level).matchOf(w.pos()));
                    }
                })
                .thenExecute(() -> {
                    StrategosServer.get().matches().dispose(a.id());
                    check(
                            h,
                            writer.protectedBlocks(level).owner(asked.get(0).pos()) == 0,
                            "a disposed match's blocks stay protected");
                })
                .thenSucceed();
    }

    /** A delayed marker may encounter a completed building or a newer pile at the same position. */
    @StrategosTest(batch = "writer_treasures", timeoutTicks = 100, solo = true)
    public static void delayedTreasureWritesCannotOverwriteNewOwners(GameTestHelper h) {
        var rt = MatchFixture.create(h, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        ServerLevel level = h.getLevel();
        BlockWriter writer = new BlockWriter(1, 1);
        var active = new java.util.concurrent.atomic.AtomicInteger(1);
        int match = rt.id().value();
        WriteSite marker = new WriteSite(match, -1);
        WriteSite builder = new WriteSite(match, 5);
        BlockPos support = rt.space().origin().offset(4, 2, 4);
        BlockPos at = support.above();
        BlockState plate = Blocks.HEAVY_WEIGHTED_PRESSURE_PLATE.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        writer.enqueue(level, builder, WritePriority.CONSTRUCTION, support, stone, 0);
        writer.flush(level, 0, true);
        var old = new WorldEffect.Marker(1, "minecraft:heavy_weighted_pressure_plate");
        writer.enqueueMarker(level, marker, at, plate, old, () -> active.get() == 1);
        writer.startTick();
        writer.flush(level, 1, true);
        check(h, writer.protectedBlocks(level).owner(at) == -1, "original pressure plate did not arrive");
        active.set(0);
        writer.enqueueMarker(level, marker, at, air, old, () -> false);
        writer.enqueueMarker(level, marker, at, plate, old, () -> false);
        writer.enqueue(level, builder, WritePriority.CONSTRUCTION, at, stone, 5000);
        for (long tick = 2; tick < 16; tick++) {
            writer.startTick();
            writer.flush(level, tick, true);
            if (writer.protectedBlocks(level).owner(at) == 5000) {
                var projected = writer.pendingIn(level, match, at, at);
                check(h, !projected.containsKey(at), "stale writes appeared in terrain capture");
            }
        }
        check(h, level.getBlockState(at).is(Blocks.STONE), "stale marker writes destroyed the building");
        check(h, writer.protectedBlocks(level).owner(at) == 5000, "stale write released building protection");

        writer.enqueue(level, builder, WritePriority.CONSTRUCTION, at, air, 0);
        writer.startTick();
        writer.flush(level, 20, true);
        active.set(1);
        writer.enqueueMarker(level, marker, at, plate, old, () -> active.get() == 1);
        writer.startTick();
        writer.flush(level, 21, true);
        active.set(2);
        var next = new WorldEffect.Marker(2, old.block());
        writer.enqueueMarker(level, marker, at, air, old, () -> false);
        writer.enqueueMarker(level, marker, at, plate, next, () -> active.get() == 2);
        check(h, plate.equals(writer.pendingIn(level, match, at, at).get(at)), "capture lost replacement pile");
        for (long tick = 22; tick < 32; tick++) {
            writer.startTick();
            writer.flush(level, tick, true);
        }
        check(h, level.getBlockState(at).is(plate.getBlock()), "replacement pile did not appear");
        check(h, writer.protectedBlocks(level).owner(at) == -2, "replacement pile lost protection");
        h.succeed();
    }

    @StrategosTest(timeoutTicks = 200)
    public static void anExplosionSparesATreasureAndItsMatchingUnitHandle(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        MatchRuntime rt = MatchFixture.create(h, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        BlockWriter writer = StrategosServer.get().writer();
        WriteSite markerSite = new WriteSite(rt.id().value(), -1);
        BlockPos pos = rt.space().origin().offset(16, 1, 16);
        level.setBlockAndUpdate(pos.below(), Blocks.OBSIDIAN.defaultBlockState());
        level.setBlockAndUpdate(pos.east(), Blocks.DIRT.defaultBlockState());
        BlockState plate = Blocks.HEAVY_WEIGHTED_PRESSURE_PLATE.defaultBlockState();
        h.startSequence()
                .thenWaitUntil(
                        () -> check(h, !Units.core(rt).queries().pageRefs().isEmpty(), "terrain not published"))
                .thenExecute(() -> rt.submit(
                        PlayerSlot.ADMIN,
                        new SpawnUnits(TemplateSet.WORKER, Units.FACTION, new Vec2d(4.5, 16.5), 1, 0)))
                .thenWaitUntil(() -> check(h, Units.handles(rt).length == 1, "worker did not spawn"))
                .thenExecute(() -> {
                    int handle = Units.handles(rt)[0];
                    // Entity handles encode a generation. Give the test marker that exact id to exercise the collision.
                    var marker = new WorldEffect.Marker(handle, "minecraft:heavy_weighted_pressure_plate");
                    writer.enqueueMarker(level, markerSite, pos, plate, marker, () -> true);
                })
                .thenWaitUntil(() -> check(h, level.getBlockState(pos).is(plate.getBlock()), "marker did not arrive"))
                .thenExecute(() -> {
                    level.explode(
                            null,
                            pos.getX() + 0.5,
                            pos.getY() + 0.5,
                            pos.getZ() + 0.5,
                            3f,
                            Level.ExplosionInteraction.TNT);
                    check(h, level.getBlockState(pos.east()).isAir(), "explosion did not destroy the control block");
                    check(h, level.getBlockState(pos).is(plate.getBlock()), "explosion destroyed the marker");
                })
                .thenExecuteAfter(2, () -> {
                    check(h, Units.handles(rt).length == 1, "explosion killed the distant worker");
                    int handle = Units.handles(rt)[0];
                    var queries = Units.core(rt).queries();
                    check(
                            h,
                            queries.hitPoints(handle) == queries.maxHitPoints(handle),
                            "distant worker took crush damage");
                    check(h, writer.protectedBlocks(level).owner(pos) == -handle, "marker lost protection");
                })
                .thenSucceed();
    }

    /**
     * ECO-11 AC#3: a spawned iron cache places its pressure-plate marker, a moving worker collects the exact
     * data-defined iron yield on contact and clears the marker back to air, and a second worker crossing the same tile
     * awards no additional resources.
     */
    @StrategosTest(timeoutTicks = 400)
    public static void workerContactCollectsIronCacheOnceAndClearsMarker(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        MatchRuntime rt = MatchFixture.create(h, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        int tx = 16;
        int tz = 16;
        int y = rt.space().minY() + 1;
        BlockPos markerPos = new BlockPos(
                rt.space().origin().getX() + tx, y, rt.space().origin().getZ() + tz);
        var state = new Object() {
            int iron;
            long expectedYield;
            long ironStockBefore;
            long ironLootedBefore;
            int firstWorker;
            int secondWorker;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    var q = Units.core(rt).queries();
                    Units.check(q.tick() >= 1 && !q.pageRefs().isEmpty(), "terrain pages not published yet");
                })
                .thenExecute(() -> {
                    var q = Units.core(rt).queries();
                    TreasureTemplate.Definition def = TreasureTemplate.resolve(
                            q.templates(), q.config().rules().economy(), IRON_CACHE);
                    if (def == null) {
                        h.fail("iron_cache template did not resolve");
                        return;
                    }
                    state.iron = def.resource();
                    state.expectedYield = def.amount();
                    Units.check(state.expectedYield > 0, "iron_cache yield must be positive");
                    FactionTreasury before = q.treasury(Units.FACTION);
                    state.ironStockBefore = before.stock().get(state.iron);
                    state.ironLootedBefore = before.looted().get(state.iron);
                    rt.submit(PlayerSlot.ADMIN, new SpawnTreasure(IRON_CACHE, tx, y, tz));
                })
                .thenWaitUntil(() -> {
                    var q = Units.core(rt).queries();
                    Units.check(
                            level.getBlockState(markerPos).is(Blocks.HEAVY_WEIGHTED_PRESSURE_PLATE)
                                    && q.treasures().size() == 1,
                            "treasure marker did not appear at " + markerPos);
                })
                .thenExecute(() -> rt.submit(
                        PlayerSlot.ADMIN,
                        new SpawnUnits(TemplateSet.WORKER, Units.FACTION, new Vec2d(10.5, 16.5), 1, 0)))
                .thenWaitUntil(() -> Units.check(Units.handles(rt).length == 1, "first worker did not spawn"))
                .thenExecute(() -> {
                    state.firstWorker = Units.handles(rt)[0];
                    Units.move(rt, state.firstWorker, tx + 0.5, tz + 0.5);
                })
                .thenWaitUntil(() -> {
                    var q = Units.core(rt).queries();
                    Units.check(q.treasures().isEmpty(), "treasure was not collected yet");
                    Units.check(level.getBlockState(markerPos).isAir(), "marker block was not cleared yet");
                })
                .thenExecute(() -> {
                    var q = Units.core(rt).queries();
                    FactionTreasury after = q.treasury(Units.FACTION);
                    long stockDelta = after.stock().get(state.iron) - state.ironStockBefore;
                    long lootedDelta = after.looted().get(state.iron) - state.ironLootedBefore;
                    Units.check(
                            stockDelta == state.expectedYield,
                            "iron stock gained " + stockDelta + ", expected " + state.expectedYield);
                    Units.check(
                            lootedDelta == state.expectedYield,
                            "iron looted gained " + lootedDelta + ", expected " + state.expectedYield);
                    Units.check(q.treasures().isEmpty(), "active treasures not empty after collection");
                    Units.check(q.activeTreasureId(tx, tz) == 0, "column still reports an active treasure");
                    Units.check(q.spentTreasures().size() == 1, "spent treasures: " + q.spentTreasures());
                    Units.check(level.getBlockState(markerPos).isAir(), "marker block is not air after collection");
                    Units.check(
                            StrategosServer.get()
                                            .writer()
                                            .protectedBlocks(level)
                                            .owner(markerPos)
                                    == 0,
                            "marker position is still protected after collection");
                    Units.move(rt, state.firstWorker, 8.5, 16.5);
                    rt.submit(
                            PlayerSlot.ADMIN,
                            new SpawnUnits(TemplateSet.WORKER, Units.FACTION, new Vec2d(22.5, 16.5), 1, 0));
                })
                .thenWaitUntil(() -> Units.check(Units.handles(rt).length == 2, "second worker did not spawn"))
                .thenExecute(() -> {
                    for (int handle : Units.handles(rt)) {
                        if (handle != state.firstWorker) {
                            state.secondWorker = handle;
                            break;
                        }
                    }
                    Units.check(state.secondWorker != 0, "second worker handle not found");
                    Units.move(rt, state.secondWorker, tx + 0.5, tz + 0.5);
                })
                .thenWaitUntil(() -> {
                    UnitView u = Units.unit(rt, state.secondWorker);
                    double dist = Math.hypot(u.x() - (tx + 0.5), u.z() - (tz + 0.5));
                    Units.check(dist <= 0.75, "second worker has not reached treasure tile yet: dist=" + dist);
                })
                .thenExecuteAfter(2, () -> {
                    var q = Units.core(rt).queries();
                    FactionTreasury finalTreasury = q.treasury(Units.FACTION);
                    long stockDelta = finalTreasury.stock().get(state.iron) - state.ironStockBefore;
                    long lootedDelta = finalTreasury.looted().get(state.iron) - state.ironLootedBefore;
                    Units.check(
                            stockDelta == state.expectedYield,
                            "second worker awarded extra stock: delta=" + stockDelta);
                    Units.check(
                            lootedDelta == state.expectedYield,
                            "second worker awarded extra loot: delta=" + lootedDelta);
                    Units.check(q.treasures().isEmpty(), "active treasures not empty after second worker");
                    Units.check(q.spentTreasures().size() == 1, "spent treasures changed after second worker");
                    Units.check(level.getBlockState(markerPos).isAir(), "marker block did not stay air");
                })
                .thenSucceed();
    }

    private static void checkBudgetAndBursts(GameTestHelper h, List<Wrote> wrote) {
        Map<Long, Integer> perTick = new HashMap<>();
        Map<WriteSite, Long> lastBurst = new HashMap<>();
        for (Wrote w : wrote) {
            perTick.merge(w.tick(), 1, Integer::sum);
            Long last = lastBurst.put(w.site(), w.tick());
            if (last != null && last != w.tick() && w.tick() - last < WriteScheduler.BURST_INTERVAL) {
                h.fail(w.site() + " wrote on ticks " + last + " and " + w.tick());
            }
        }
        int most = perTick.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        check(h, most <= WriteScheduler.BUDGET, most + " writes in one tick");
        check(h, most == WriteScheduler.BUDGET, "saturated queues wrote at most " + most + " a tick");
    }

    /** The writer's order is the scheduler's: the same queues drained on the same ticks give the same writes. */
    private static void checkOrder(GameTestHelper h, List<Asked> asked, List<Wrote> wrote) {
        WriteScheduler<BlockPos> model = new WriteScheduler<>();
        for (Asked w : asked) {
            model.enqueue(w.site(), WritePriority.CONSTRUCTION, w.pos());
        }
        List<Wrote> expected = new ArrayList<>();
        for (long tick = wrote.get(0).tick(); model.pending() > 0; tick++) {
            long now = tick;
            model.drain(now, WriteScheduler.BUDGET, (site, pos) -> expected.add(new Wrote(now, site, pos)));
        }
        check(h, expected.equals(wrote), "the writer's order differs from the scheduler's");
    }

    private static void check(GameTestHelper h, boolean ok, String message) {
        if (!ok) {
            h.fail(message);
        }
    }
}
