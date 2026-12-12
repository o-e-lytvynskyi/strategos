package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;
import static dev.strategos.gametest.suites.Units.handles;
import static dev.strategos.gametest.suites.Units.unit;

import com.google.gson.JsonObject;
import dev.strategos.core.client.build.ClientPlacement;
import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.CivilisationArt;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.PlacementRule;
import dev.strategos.core.content.PlacementRules;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.Build;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.FactionPresentation;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.ContentSwap;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.PresentationSetup;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.match.MatchRecord;
import dev.strategos.mod.server.match.MatchRegistry;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.persist.MatchData;
import dev.strategos.mod.server.world.BlockWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Buildings placed and raised in a real level (BLD-02, BLD-03): refusals, the finished blocks, sites and the writer. */
public final class ConstructionTests {
    static final TemplateId CIVIC_CENTRE = new TemplateId("strategos:building/civic_centre");
    static final TemplateId HOUSE = new TemplateId("strategos:building/house");
    static final PlayerSlot P0 = new PlayerSlot(0);

    private ConstructionTests() {}

    /** Faction 0's civic centre at (2, 2), 1,000 wood, and {@code workers} workers round (20, 6). */
    static void town(MatchRuntime rt, int workers) {
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(CIVIC_CENTRE, new FactionSlot(0), 2, 2, 0));
        rt.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), "wood", 1_000));
        if (workers > 0) {
            rt.submit(
                    PlayerSlot.ADMIN,
                    new SpawnUnits(TemplateSet.WORKER, new FactionSlot(0), new Vec2d(20, 6), workers, 1.5));
        }
    }

    static List<BuildingView> houses(MatchRuntime rt) {
        return core(rt).queries().buildings().stream()
                .filter(b -> b.template().equals(HOUSE))
                .toList();
    }

    /** The level's blocks over building {@code house}'s blueprint equal it, block for block, and its air is air. */
    static void equalsBlueprint(GameTestHelper h, MatchRuntime rt, BuildingView house) {
        equalsBlueprint(h, rt, house, false);
    }

    /**
     * As above; with {@code cropAgeFree} a wheat block of the blueprint matches wheat of any age: a finished field's
     * crop ripens by the core's clock (ECO-09), so its age is no part of what was built.
     */
    static void equalsBlueprint(GameTestHelper h, MatchRuntime rt, BuildingView house, boolean cropAgeFree) {
        MatchCore core = core(rt);
        int index = Objects.requireNonNull(core.queries().templates().byId(house.template()))
                .netIndex();
        Blueprint b = Objects.requireNonNull(core.queries().templates().blueprint(index));
        Footprint at = house.footprint();
        BlockWriter writer = StrategosServer.get().writer();
        BlockPos origin = rt.space().origin();
        String civilisation =
                core.queries().presentation().style(house.faction()).civilisation();
        boolean[] filled = new boolean[b.sizeX() * b.sizeY() * b.sizeZ()];
        for (int k = 0; k < b.count(); k++) {
            filled[(b.x(k) * b.sizeY() + b.y(k)) * b.sizeZ() + b.z(k)] = true;
            BlockPos pos = new BlockPos(
                    origin.getX() + at.worldX(b.x(k), b.z(k)),
                    house.baseY() + b.y(k),
                    origin.getZ() + at.worldZ(b.x(k), b.z(k)));
            BlockState want = writer.state(
                    CivilisationArt.material(civilisation, b.id(), b.palette().get(b.state(k))));
            BlockState got = h.getLevel().getBlockState(pos);
            check(
                    (cropAgeFree && want.is(Blocks.WHEAT)) ? got.is(Blocks.WHEAT) : got.equals(want),
                    pos + " is " + got + ", not " + want);
        }
        for (int x = 0; x < b.sizeX(); x++) {
            for (int z = 0; z < b.sizeZ(); z++) {
                for (int y = 0; y < b.sizeY() && b.covers(x, z); y++) {
                    if (!filled[(x * b.sizeY() + y) * b.sizeZ() + z]) {
                        BlockPos pos = new BlockPos(
                                origin.getX() + at.worldX(x, z), house.baseY() + y, origin.getZ() + at.worldZ(x, z));
                        check(h.getLevel().getBlockState(pos).isAir(), pos + " should be air inside the house");
                    }
                }
            }
        }
    }

    /**
     * BLD-02.3: a client that does not know of a log standing where a house would go accepts the placement; the
     * server refuses it as blocked, and the issuer is told so.
     */
    @StrategosTest(batch = "construction", timeoutTicks = 200)
    public static void aPlacementTheServerRefusesHasAReason(GameTestHelper h) {
        h.setBlock(new BlockPos(20, 2, 20), Blocks.OAK_LOG);
        MatchRuntime rt = MatchFixture.createRevealed(h);
        town(rt, 0);
        var state = new Object() {
            CommandResult result;
        };
        h.startSequence()
                .thenWaitUntil(() -> check(
                        !core(rt).queries().buildings().isEmpty()
                                && !core(rt).queries().nodes().isEmpty(),
                        "not ready"))
                .thenExecute(() -> {
                    MatchCore core = core(rt);
                    int index = Objects.requireNonNull(
                                    core.queries().templates().byId(HOUSE))
                            .netIndex();
                    Blueprint b =
                            Objects.requireNonNull(core.queries().templates().blueprint(index));
                    PlacementRules.World blind = ClientPlacement.world(
                            core.queries().templates(),
                            List.of(),
                            32,
                            32,
                            new ClientPlacement.Columns() {
                                @Override
                                public double floor(int x, int z) {
                                    return Math.floor(h.getBounds().minY) + 1;
                                }

                                @Override
                                public boolean node(int x, int z) {
                                    return false; // this client has not seen the log
                                }
                            },
                            f -> "CivicCentre");
                    PlacementRules.Params params = new PlacementRules.Params(false, 0, 0, true); // its own centre aside
                    check(
                            PlacementRules.check(PlacementRule.DEFAULT, blind, b, Footprint.of(b, 18, 18, 0), 0, params)
                                    .ok(),
                            "the client refused it too");
                    rt.submit(
                            P0,
                            new PlaceBuilding(HOUSE, 18, 18, 0, UnitSet.of(), QueueMode.REPLACE),
                            result -> state.result = result);
                })
                .thenWaitUntil(() -> check(state.result != null, "no reply yet"))
                .thenExecute(() -> {
                    check(state.result.outcome() == CommandOutcome.REJECTED, "the server took it: " + state.result);
                    check(
                            state.result.firstReason() == RejectReason.BLOCKED,
                            "refused as " + state.result.firstReason());
                    check(houses(rt).isEmpty(), "a foundation was laid");
                })
                .thenSucceed();
    }

    /**
     * BLD-03.2 and .3: three workers raise a house; once its site is committed no unit stands on its columns, the two
     * walkers waiting there moved off it; finished, its blocks equal its blueprint's.
     */
    @StrategosTest(batch = "construction", timeoutTicks = 1_500)
    public static void aFinishedHouseEqualsItsBlueprint(GameTestHelper h) {
        MatchRuntime rt = MatchFixture.createRevealed(h);
        town(rt, 3);
        rt.submit(
                PlayerSlot.ADMIN,
                new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(1), new Vec2d(22.5, 22.5), 2, 1));
        var state = new Object() {
            boolean committed;
        };
        h.onEachTick(() -> {
            if (!state.committed) {
                return;
            }
            for (BuildingView house : houses(rt)) {
                Footprint at = house.footprint();
                for (int handle : handles(rt)) {
                    var u = unit(rt, handle);
                    int x = (int) Math.floor(u.x());
                    int z = (int) Math.floor(u.z());
                    if (x >= at.anchorX()
                            && x < at.anchorX() + at.spanX()
                            && z >= at.anchorZ()
                            && z < at.anchorZ() + at.spanZ()) {
                        h.fail("a unit stands in the committed house at " + u.x() + ", " + u.z());
                    }
                }
            }
        });
        h.startSequence()
                .thenWaitUntil(() -> check(handles(rt).length == 5, "not spawned yet"))
                .thenExecute(() -> {
                    int[] workers = java.util.Arrays.stream(handles(rt))
                            .filter(u -> unit(rt, u).faction().value() == 0)
                            .toArray();
                    rt.submit(P0, new PlaceBuilding(HOUSE, 20, 20, 0, UnitSet.of(workers), QueueMode.REPLACE));
                })
                .thenWaitUntil(() -> {
                    check(
                            !houses(rt).isEmpty() && houses(rt).get(0).state() != BuildingStore.FOUNDATION,
                            "not committed");
                    state.committed = true;
                })
                .thenWaitUntil(() -> check(houses(rt).get(0).state() == BuildingStore.COMPLETE, "not finished"))
                .thenWaitUntil(() -> check(writesLanded(h, rt), "the writer has not landed the blocks"))
                .thenExecuteAfter(20, () -> equalsBlueprint(h, rt, houses(rt).get(0)))
                .thenSucceed();
    }

    /**
     * M4 §1.6 row 1: a foundation laid with no builder, then two workers sent to it with {@code Build}, as a right
     * click on it sends: they finish it, and it equals its blueprint.
     */
    @StrategosTest(batch = "construction", timeoutTicks = 1_500)
    public static void workersSentToAFoundationFinishIt(GameTestHelper h) {
        MatchRuntime rt = MatchFixture.createRevealed(h);
        town(rt, 2);
        h.startSequence()
                .thenWaitUntil(() -> check(handles(rt).length == 2, "not spawned yet"))
                .thenExecute(() -> rt.submit(P0, new PlaceBuilding(HOUSE, 20, 20, 0, UnitSet.of(), QueueMode.REPLACE)))
                .thenWaitUntil(() -> check(!houses(rt).isEmpty(), "no foundation yet"))
                .thenExecuteAfter(20, () -> {
                    check(houses(rt).get(0).state() == BuildingStore.FOUNDATION, "a foundation nobody builds rose");
                    rt.submit(
                            P0,
                            Build.replace(
                                    UnitSet.of(handles(rt)), houses(rt).get(0).handle()));
                })
                .thenWaitUntil(() -> check(houses(rt).get(0).state() == BuildingStore.COMPLETE, "not finished"))
                .thenWaitUntil(() -> check(writesLanded(h, rt), "the writer has not landed the blocks"))
                .thenExecuteAfter(20, () -> equalsBlueprint(h, rt, houses(rt).get(0)))
                .thenSucceed();
    }

    /** BLD-03.4: saved halfway, unloaded and restored, the site is at the same block and hash, and it finishes as drawn. */
    @StrategosTest(batch = "construction", timeoutTicks = 1_800)
    public static void saveMidBuildResumesAtTheSameBlock(GameTestHelper h) {
        MatchRegistry registry = StrategosServer.get().matches();
        MatchRuntime rt = MatchFixture.create(
                h, MatchFixture.revealedOptions(SimHarness.DEFAULT_SEED, h).withPersistent(true));
        town(rt, 1);
        var state = new Object() {
            MatchRuntime back = rt;
            int progress;
        };
        h.startSequence()
                .thenWaitUntil(() -> check(handles(rt).length == 1, "no worker yet"))
                .thenExecute(() ->
                        rt.submit(P0, new PlaceBuilding(HOUSE, 20, 20, 0, UnitSet.of(handles(rt)), QueueMode.REPLACE)))
                .thenWaitUntil(
                        () -> check(!houses(rt).isEmpty() && houses(rt).get(0).progress() >= 400, "not halfway yet"))
                .thenExecute(() -> {
                    MatchCore live = core(rt);
                    long tick = live.queries().tick();
                    long hash = live.stateHash();
                    state.progress = (int) houses(rt).get(0).progress();
                    MatchData data = rt.data();
                    MatchRecord record = registry.record(rt.id());
                    check(data != null && record != null, "no blob or record");
                    CompoundTag tag = data.save(new CompoundTag(), h.getLevel().registryAccess());
                    registry.unload(rt.id());
                    state.back = registry.restore(h.getLevel(), record, MatchData.load(rt.id(), tag));
                    check(core(state.back).queries().tick() == tick, "restored at another tick");
                    check(core(state.back).stateHash() == hash, "restored with another hash");
                    check(houses(state.back).get(0).progress() == state.progress, "restored at another stage");
                    registry.resume(state.back.id());
                })
                .thenWaitUntil(() -> check(houses(state.back).get(0).state() == BuildingStore.COMPLETE, "not finished"))
                .thenExecuteAfter(
                        20,
                        () -> equalsBlueprint(h, state.back, houses(state.back).get(0)))
                .thenSucceed();
    }

    /**
     * BLD-03.5: one seeded match raised once with the writer's budget at 64 and once at 8 has the same hash at the same
     * tick: the core never waits on the blocks.
     */
    @StrategosTest(batch = "construction_budget", timeoutTicks = 2_400, solo = true)
    public static void writerBudgetNeverChangesTheHash(GameTestHelper h) {
        BlockWriter writer = StrategosServer.get().writer();
        int before = writer.budget();
        long[] hashes = new long[2];
        BlockState floor = h.getBlockState(new BlockPos(0, 1, 0));
        var state = new Object() {
            MatchRuntime rt;
            int run;
        };
        Runnable start = () -> {
            writer.budget(state.run == 0 ? 64 : 8);
            state.rt = MatchFixture.create(h, MatchFixture.revealedOptions(SimHarness.DEFAULT_SEED, h));
            town(state.rt, 2);
        };
        start.run();
        h.onEachTick(() -> {
            MatchRuntime rt = state.rt;
            if (rt == null || rt.core() == null) {
                return;
            }
            long tick = core(rt).queries().tick();
            if (tick == 5) {
                rt.submit(
                        P0,
                        new PlaceBuilding(HOUSE, 20, 20, 0, UnitSet.of(handles(rt)), QueueMode.REPLACE),
                        result ->
                                check(result.outcome() == CommandOutcome.ACCEPTED, "run " + state.run + ": " + result));
            }
            if (tick == 700) {
                hashes[state.run] = core(rt).stateHash();
                check(houses(rt).get(0).state() == BuildingStore.COMPLETE, "the house is not up by tick 700");
                StrategosServer.get().matches().dispose(rt.id());
                state.rt = null;
                if (state.run == 0) {
                    state.run = 1;
                    for (int x = 0; x < 32; x++) { // the first run's town goes: the second starts on the same ground
                        for (int z = 0; z < 32; z++) {
                            h.setBlock(new BlockPos(x, 1, z), floor);
                            for (int y = 2; y < 12; y++) {
                                h.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                            }
                        }
                    }
                    start.run();
                } else {
                    writer.budget(before);
                    check(hashes[0] == hashes[1], "the hashes differ with budgets 64 and 8");
                    h.succeed();
                }
            }
        });
    }

    /**
     * BLD-03.6: three houses rising at once never take more than 64 placements in a tick between them, and each site's
     * writes come in bursts at most every 4 ticks.
     */
    @StrategosTest(batch = "construction", arena = "arena_flat_48", timeoutTicks = 1_500)
    public static void threeSitesWithinTheWriterBudget(GameTestHelper h) {
        MatchRuntime rt = MatchFixture.createRevealed(h);
        town(rt, 9);
        BlockWriter writer = StrategosServer.get().writer();
        Map<Long, Integer> perTick = new HashMap<>();
        Map<Integer, List<Long>> bursts = new HashMap<>();
        writer.observe((level, tick, site, pos, s) -> {
            if (site.match() == rt.id().value()) {
                perTick.merge(tick, 1, Integer::sum);
                List<Long> ticks = bursts.computeIfAbsent(site.site(), k -> new ArrayList<>());
                if (ticks.isEmpty() || ticks.get(ticks.size() - 1) != tick) {
                    ticks.add(tick);
                }
            }
        });
        h.startSequence()
                .thenWaitUntil(() -> check(handles(rt).length == 9, "no workers yet"))
                .thenExecute(() -> {
                    int[] w = handles(rt);
                    for (int k = 0; k < 3; k++) {
                        rt.submit(
                                P0,
                                new PlaceBuilding(
                                        HOUSE,
                                        18 + 8 * k,
                                        20,
                                        0,
                                        UnitSet.of(w[3 * k], w[3 * k + 1], w[3 * k + 2]),
                                        QueueMode.REPLACE));
                    }
                })
                .thenWaitUntil(() -> check(
                        houses(rt).size() == 3
                                && houses(rt).stream().allMatch(b -> b.state() == BuildingStore.COMPLETE),
                        "not all up"))
                .thenExecuteAfter(20, () -> {
                    writer.observe(null);
                    int most = perTick.values().stream()
                            .mapToInt(Integer::intValue)
                            .max()
                            .orElse(0);
                    check(most <= writer.budget(), most + " placements in one tick");
                    for (BuildingView house : houses(rt)) {
                        List<Long> ticks = bursts.get(dev.strategos.core.shared.Handle.index(house.handle()));
                        check(ticks != null && ticks.size() > 3, "site " + house.handle() + " wrote in " + ticks);
                        for (int k = 1; k < ticks.size(); k++) {
                            check(
                                    ticks.get(k) - ticks.get(k - 1) >= 4,
                                    "site " + house.handle() + " burst at " + ticks);
                        }
                        equalsBlueprint(h, rt, house);
                    }
                })
                .thenSucceed();
    }

    static final TemplateId BARRACKS = new TemplateId("strategos:building/barracks");

    /**
     * Two hillsides in the arena, raised before the match captures it: at (26..34, 20..26) the ground steps up by one
     * at x = 29 and by two at x = 32, a spread of 2; at (20..28, 34..40) by one, two and three, at x = 23, 25 and 27.
     */
    private static void slopes(GameTestHelper h) {
        for (int z = 20; z <= 26; z++) {
            for (int x = 26; x <= 34; x++) {
                for (int y = 2; y < 2 + (x >= 32 ? 2 : x >= 29 ? 1 : 0); y++) {
                    h.setBlock(new BlockPos(x, y, z), Blocks.DIRT);
                }
            }
        }
        for (int z = 34; z <= 40; z++) {
            for (int x = 20; x <= 28; x++) {
                for (int y = 2; y < 2 + (x >= 27 ? 3 : x >= 25 ? 2 : x >= 23 ? 1 : 0); y++) {
                    h.setBlock(new BlockPos(x, y, z), Blocks.DIRT);
                }
            }
        }
    }

    private static List<BuildingView> barracks(MatchRuntime rt) {
        return core(rt).queries().buildings().stream()
                .filter(b -> b.template().equals(BARRACKS))
                .toList();
    }

    /** Faction 0's town with the barracks' stone and iron besides its wood, and four workers. */
    private static void barracksTown(MatchRuntime rt) {
        town(rt, 4);
        rt.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), "stone", 100));
        rt.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), "iron", 50));
    }

    /**
     * BLD-04.1 and .2: a barracks on a three-block slope is refused as not flat; on the two-block slope its foundation
     * stands at the highest ground, every column below it is filled down to the ground, and finished it equals its
     * blueprint.
     */
    @StrategosTest(batch = "construction", arena = "arena_flat_48", timeoutTicks = 3_000)
    public static void aBarracksOnASlopeIsPreparedAndCompleted(GameTestHelper h) {
        slopes(h);
        MatchRuntime rt = MatchFixture.createRevealed(h);
        barracksTown(rt);
        var state = new Object() {
            CommandResult steep;
        };
        h.startSequence()
                .thenWaitUntil(() -> check(handles(rt).length == 4, "no workers yet"))
                .thenExecute(() -> rt.submit(
                        P0,
                        new PlaceBuilding(BARRACKS, 20, 34, 0, UnitSet.of(handles(rt)), QueueMode.REPLACE),
                        result -> state.steep = result))
                .thenWaitUntil(() -> check(state.steep != null, "no reply yet"))
                .thenExecute(() -> {
                    check(state.steep.firstReason() == RejectReason.NOT_FLAT, "the steep site: " + state.steep);
                    rt.submit(P0, new PlaceBuilding(BARRACKS, 26, 20, 0, UnitSet.of(handles(rt)), QueueMode.REPLACE));
                })
                .thenWaitUntil(() -> check(!barracks(rt).isEmpty(), "no foundation"))
                .thenExecute(() -> check(
                        barracks(rt).get(0).baseY()
                                == h.absolutePos(new BlockPos(0, 3, 0)).getY(),
                        "its floor layer at " + barracks(rt).get(0).baseY() + ", not on the highest ground"))
                .thenWaitUntil(() -> check(barracks(rt).get(0).state() == BuildingStore.COMPLETE, "not finished"))
                .thenExecuteAfter(20, () -> {
                    BuildingView b = barracks(rt).get(0);
                    equalsBlueprint(h, rt, b);
                    int base = b.baseY() - h.absolutePos(BlockPos.ZERO).getY();
                    for (int x = 26; x <= 34; x++) {
                        for (int z = 20; z <= 26; z++) {
                            for (int y = 1; y < base; y++) {
                                BlockPos pos = new BlockPos(x, y, z);
                                check(!h.getBlockState(pos).isAir(), "a gap under the barracks at " + pos);
                            }
                        }
                    }
                })
                .thenSucceed();
    }

    /**
     * BLD-04.3: with the writer's budget cut to 8 a tick, the slope's preparation never takes more than that in a tick,
     * and the site's ground is all written before its first layer. A batch of its own: the writer's budget and
     * observer are the server's.
     */
    @StrategosTest(batch = "construction_prep", arena = "arena_flat_48", timeoutTicks = 4_000, solo = true)
    public static void preparationWithinTheWriterBudget(GameTestHelper h) {
        slopes(h);
        MatchRuntime rt = MatchFixture.createRevealed(h);
        barracksTown(rt);
        BlockWriter writer = StrategosServer.get().writer();
        int budget = writer.budget();
        writer.budget(8);
        Map<Long, Integer> perTick = new HashMap<>();
        List<String> order = new ArrayList<>();
        writer.observe((level, tick, site, pos, written) -> {
            if (site.match() == rt.id().value()) {
                perTick.merge(tick, 1, Integer::sum);
                order.add(written.is(Blocks.DIRT) ? "fill" : written.isAir() ? "clear" : "layer");
            }
        });
        h.startSequence()
                .thenWaitUntil(() -> check(handles(rt).length == 4, "no workers yet"))
                .thenExecute(() -> rt.submit(
                        P0, new PlaceBuilding(BARRACKS, 26, 20, 0, UnitSet.of(handles(rt)), QueueMode.REPLACE)))
                .thenWaitUntil(() -> check(
                        !barracks(rt).isEmpty() && barracks(rt).get(0).state() == BuildingStore.COMPLETE,
                        "not finished"))
                .thenExecuteAfter(40, () -> {
                    writer.observe(null);
                    writer.budget(budget);
                    int most = perTick.values().stream()
                            .mapToInt(Integer::intValue)
                            .max()
                            .orElse(0);
                    check(most <= 8, most + " placements in one tick");
                    check(order.contains("fill"), "nothing filled: " + order.size() + " writes");
                    check(order.lastIndexOf("fill") < order.indexOf("layer"), "a layer before the ground was filled");
                    equalsBlueprint(h, rt, barracks(rt).get(0));
                })
                .thenSucceed();
    }

    /** The level's blocks at the first {@code n} of house {@code b}'s damage ranks: how many are air. */
    private static int fallenInWorld(GameTestHelper h, MatchRuntime rt, BuildingView b, int n) {
        Blueprint bp = Objects.requireNonNull(core(rt).queries()
                .templates()
                .blueprint(Objects.requireNonNull(core(rt).queries().templates().byId(b.template()))
                        .netIndex()));
        int[] ranks = dev.strategos.core.sim.build.DamageRanks.of(bp);
        Footprint at = b.footprint();
        BlockPos origin = rt.space().origin();
        int air = 0;
        for (int r = 0; r < n; r++) {
            int k = ranks[r];
            BlockPos pos = new BlockPos(
                    origin.getX() + at.worldX(bp.x(k), bp.z(k)),
                    b.baseY() + bp.y(k),
                    origin.getZ() + at.worldZ(bp.x(k), bp.z(k)));
            air += h.getLevel().getBlockState(pos).isAir() ? 1 : 0;
        }
        return air;
    }

    /**
     * BLD-05.5 and BLD-06.4: eight enemy torches bring a house to its third stage, whose ranked blocks are air in the
     * world (the raiders then die, so they never turn on the workers); saved and restored, it keeps its stage and its hash; then two workers repair it, and it equals its
     * blueprint again.
     */
    @StrategosTest(batch = "construction", timeoutTicks = 6_000)
    public static void stagesAndRepairSurviveSave(GameTestHelper h) {
        stagesAndRepairSurviveSave(h, false);
    }

    @StrategosTest(batch = "construction", timeoutTicks = 6_000)
    public static void romanStagesAndRepairSurviveSave(GameTestHelper h) {
        stagesAndRepairSurviveSave(h, true);
    }

    private static void romanTown(MatchRuntime rt) {
        var factions = new FactionPresentation(List.of(
                new FactionPresentation.Style(CivilisationArt.ROMAN, 0),
                new FactionPresentation.Style(CivilisationArt.PLACEHOLDER, 1)));
        rt.initializeDiplomacy(
                new DiplomacySetup(DiplomacyState.identity(2).lockTeams().snapshot()), new PresentationSetup(factions));
    }

    private static void stagesAndRepairSurviveSave(GameTestHelper h, boolean roman) {
        MatchRegistry registry = StrategosServer.get().matches();
        MatchRuntime rt = MatchFixture.create(
                h, MatchFixture.revealedOptions(SimHarness.DEFAULT_SEED, h).withPersistent(true));
        if (roman) {
            romanTown(rt);
        }
        town(rt, 2);
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, new FactionSlot(0), 20, 20, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.INFANTRY, new FactionSlot(1), new Vec2d(22, 28), 8, 2));
        var state = new Object() {
            MatchRuntime back = rt;
            int[] raiders = new int[0];
            int fallen;
        };
        h.startSequence()
                .thenWaitUntil(
                        () -> check(handles(rt).length == 10 && houses(rt).size() == 1, "not ready"))
                .thenExecute(() -> {
                    state.raiders = java.util.Arrays.stream(handles(rt))
                            .filter(u -> unit(rt, u).faction().value() == 1)
                            .toArray();
                    rt.submit(
                            new PlayerSlot(1),
                            dev.strategos.core.protocol.Attack.replace(
                                    UnitSet.of(state.raiders), houses(rt).get(0).handle()));
                })
                .thenWaitUntil(() -> {
                    BuildingView house = houses(rt).get(0);
                    check(house.hitPoints() < 0.34 * house.maxHitPoints(), "at " + house.hitPoints());
                })
                .thenExecute(() -> {
                    for (int raider : state.raiders) { // gone, so they never turn on the workers
                        rt.damage(new dev.strategos.core.sim.ExternalDamage(
                                raider,
                                dev.strategos.core.sim.ExternalDamage.Kind.LETHAL,
                                0,
                                dev.strategos.core.sim.ExternalDamage.SourceKind.NONE));
                    }
                })
                .thenExecuteAfter(60, () -> {
                    BuildingView house = houses(rt).get(0);
                    Blueprint bp = Objects.requireNonNull(core(rt).queries()
                            .templates()
                            .blueprint(Objects.requireNonNull(
                                            core(rt).queries().templates().byId(HOUSE))
                                    .netIndex()));
                    state.fallen = dev.strategos.core.sim.build.DamageStages.fallen(
                            3, dev.strategos.core.sim.build.DamageRanks.of(bp).length, 0.85, 0.65, 0.35);
                    check(state.fallen > 0, "a house with nothing to fall");
                    int air = fallenInWorld(h, rt, house, state.fallen);
                    check(air == state.fallen, air + " of the third stage's " + state.fallen + " blocks are air");
                    MatchCore live = core(rt);
                    long tick = live.queries().tick();
                    long hash = live.stateHash();
                    MatchData data = rt.data();
                    MatchRecord record = registry.record(rt.id());
                    check(data != null && record != null, "no blob or record");
                    CompoundTag tag = data.save(new CompoundTag(), h.getLevel().registryAccess());
                    registry.unload(rt.id());
                    state.back = registry.restore(h.getLevel(), record, MatchData.load(rt.id(), tag));
                    check(core(state.back).queries().tick() == tick, "restored at another tick");
                    check(core(state.back).stateHash() == hash, "restored with another hash");
                    registry.resume(state.back.id());
                    int[] workers = java.util.Arrays.stream(handles(state.back))
                            .filter(u -> unit(state.back, u).faction().value() == 0)
                            .toArray();
                    state.back.submit(
                            P0,
                            Build.replace(
                                    UnitSet.of(workers),
                                    houses(state.back).get(0).handle()));
                })
                .thenWaitUntil(() -> {
                    BuildingView house = houses(state.back).get(0);
                    check(house.hitPoints() >= house.maxHitPoints(), "repairing: " + house.hitPoints());
                })
                .thenExecuteAfter(60, () -> {
                    check(
                            fallenInWorld(h, state.back, houses(state.back).get(0), state.fallen) == 0,
                            "blocks still gone");
                    equalsBlueprint(h, state.back, houses(state.back).get(0));
                })
                .thenSucceed();
    }

    static final TemplateId TOWER = new TemplateId("strategos:building/tower");

    private static List<BuildingView> towers(MatchRuntime rt) {
        return core(rt).queries().buildings().stream()
                .filter(b -> b.template().equals(TOWER))
                .toList();
    }

    /**
     * The built-in set with the tower on the Village worker's list: its Town gate is L1's ({@code BuildListTest}), and
     * researching Town here would be a second test of TECH-02 inside a test of the tower's blocks.
     */
    private static TemplateSet towerOpenToVillage() {
        return openToVillage(TOWER);
    }

    /** The built-in set with building {@code open} on the Village worker's list (as the tower's, above). */
    private static TemplateSet openToVillage(TemplateId open) {
        TemplateSet b = TemplateSet.builtin();
        List<TemplateCompiler.Flat> flats = new ArrayList<>();
        for (UnitTemplate t : b.all()) {
            JsonObject json = b.flattened(t.id()).deepCopy();
            if (t.id().equals(TemplateSet.WORKER)) {
                JsonObject builder = json.getAsJsonObject("Builder");
                String list = builder.get("buildings").getAsString();
                if (!List.of(list.split(" ")).contains(open.value())) { // the sentry tower is on it already (BLD-12)
                    builder.addProperty("buildings", list + " " + open.value());
                }
            }
            flats.add(new TemplateCompiler.Flat(t.id(), t.netIndex(), json));
        }
        return TemplateCompiler.fromFlattened(
                        flats,
                        List.copyOf(b.techs().stream()
                                .map(t -> new TemplateCompiler.TechFlat(t.id(), t.netIndex(), t.toJson()))
                                .toList()))
                .set();
    }

    /** BLD-17.4: four workers raise a defence tower on the sheet's stone and wood; finished, it equals its blueprint. */
    @StrategosTest(batch = "construction", timeoutTicks = 3_000)
    public static void tower_is_built_and_equals_its_blueprint(GameTestHelper h) {
        MatchRuntime rt = MatchFixture.createRevealed(h);
        town(rt, 4);
        rt.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), "stone", 150));
        rt.queueSwap(new ContentSwap(towerOpenToVillage()));
        h.startSequence()
                .thenWaitUntil(() -> check(handles(rt).length == 4, "no workers yet"))
                .thenExecute(() ->
                        rt.submit(P0, new PlaceBuilding(TOWER, 20, 20, 0, UnitSet.of(handles(rt)), QueueMode.REPLACE)))
                .thenWaitUntil(() -> check(!towers(rt).isEmpty(), "no foundation"))
                .thenWaitUntil(() -> check(towers(rt).get(0).state() == BuildingStore.COMPLETE, "not finished"))
                .thenWaitUntil(() -> check(writesLanded(h, rt), "the writer has not landed the blocks"))
                .thenExecuteAfter(20, () -> equalsBlueprint(h, rt, towers(rt).get(0)))
                .thenSucceed();
    }

    /**
     * BLD-17.4: sixteen enemy torches bring a tower to its third stage, whose ranked blocks are air in the world (the
     * tower's arrows thin them but cannot stop them).
     */
    @StrategosTest(batch = "construction", timeoutTicks = 6_000)
    public static void tower_damage_stages_remove_its_ranked_blocks(GameTestHelper h) {
        MatchRuntime rt = MatchFixture.createRevealed(h);
        town(rt, 0);
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(TOWER, new FactionSlot(0), 20, 20, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.INFANTRY, new FactionSlot(1), new Vec2d(22, 28), 16, 2));
        var state = new Object() {
            int fallen;
        };
        h.startSequence()
                .thenWaitUntil(
                        () -> check(handles(rt).length == 16 && towers(rt).size() == 1, "not ready"))
                .thenExecute(() -> rt.submit(
                        new PlayerSlot(1),
                        dev.strategos.core.protocol.Attack.replace(
                                UnitSet.of(handles(rt)), towers(rt).get(0).handle())))
                .thenWaitUntil(() -> {
                    BuildingView tower = towers(rt).get(0);
                    check(tower.hitPoints() < 0.34 * tower.maxHitPoints(), "at " + tower.hitPoints());
                })
                .thenExecuteAfter(20, () -> {
                    BuildingView tower = towers(rt).get(0);
                    Blueprint bp = Objects.requireNonNull(core(rt).queries()
                            .templates()
                            .blueprint(Objects.requireNonNull(
                                            core(rt).queries().templates().byId(TOWER))
                                    .netIndex()));
                    state.fallen = dev.strategos.core.sim.build.DamageStages.fallen(
                            3, dev.strategos.core.sim.build.DamageRanks.of(bp).length, 0.85, 0.65, 0.35);
                    check(state.fallen > 0, "a tower with nothing to fall");
                    int air = fallenInWorld(h, rt, tower, state.fallen);
                    check(air == state.fallen, air + " of the third stage's " + state.fallen + " blocks are air");
                })
                .thenSucceed();
    }

    // QA-13.3: every MVP blueprint through its construction and damage-stage GameTests. The civic centre, house,
    // barracks and tower have their own tests above and in BuildingTests; the rest go through the two helpers below.
    // Not every blueprint is a building a player raises and the enemy burns:
    //  - arsenal, storehouse, farmstead: both checks.
    //  - field: both checks; its wheat is the core's crop, ripening by its own clock (ECO-09), so the built
    //    field equals its blueprint with the wheat's age free, and the raiders wait for the crop to ripen, since
    //    the core rewrites the crop's blocks at every age it passes and would stand up the wheat that had fallen.
    //  - quarry, quarry_large, iron_mine, iron_mine_large: deposits (ECO-08): resource nodes the map or a scenario
    //    spawns, with no Cost and on no worker's build list, so there is no construction to test, and no building
    //    behind them for a damage stage (they are no BuildingStore entry; their blocks go by depletion). What they have
    // is
    //    the blueprint standing in the world as written (deposits_stand_as_their_blueprints) and, for the iron mine,
    //    its depletion stages (EcoTests.aDepositChangesLookAtItsStages).

    private static final TemplateId ARSENAL = new TemplateId("strategos:building/arsenal");
    private static final TemplateId STOREHOUSE = new TemplateId("strategos:building/storehouse");
    private static final TemplateId FARMSTEAD = new TemplateId("strategos:building/farmstead");
    private static final TemplateId FIELD = new TemplateId("strategos:building/field");
    private static final TemplateId SENTRY_TOWER = new TemplateId("strategos:building/sentry_tower");

    private static List<BuildingView> of(MatchRuntime rt, TemplateId id) {
        return core(rt).queries().buildings().stream()
                .filter(b -> b.template().equals(id))
                .toList();
    }

    /**
     * Whether the writer has landed every block of match {@code rt}: the core's COMPLETE does not wait for it, and
     * under a shared budget a finished building's last layer may still be queued.
     */
    private static boolean writesLanded(GameTestHelper h, MatchRuntime rt) {
        return StrategosServer.get()
                .writer()
                .pendingIn(
                        h.getLevel(),
                        rt.id().value(),
                        new BlockPos(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE),
                        new BlockPos(Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE))
                .isEmpty();
    }

    /** Four workers raise {@code id} at (20, 20) on 1,000 wood and 200 stone; finished, it equals its blueprint. */
    private static void builtEqualsBlueprint(GameTestHelper h, TemplateId id, boolean cropAgeFree) {
        builtEqualsBlueprint(h, id, cropAgeFree, false);
    }

    @StrategosTest(batch = "construction", timeoutTicks = 4_000)
    public static void romanWorkersRaiseAnArsenal(GameTestHelper h) {
        builtEqualsBlueprint(h, ARSENAL, false, true);
    }

    private static void builtEqualsBlueprint(GameTestHelper h, TemplateId id, boolean cropAgeFree, boolean roman) {
        MatchRuntime rt = MatchFixture.createRevealed(h);
        if (roman) {
            romanTown(rt);
        }
        town(rt, 4);
        rt.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), "stone", 200));
        rt.queueSwap(new ContentSwap(openToVillage(id)));
        h.startSequence()
                .thenWaitUntil(() -> check(handles(rt).length == 4, "no workers yet"))
                .thenExecute(() ->
                        rt.submit(P0, new PlaceBuilding(id, 20, 20, 0, UnitSet.of(handles(rt)), QueueMode.REPLACE)))
                .thenWaitUntil(() -> check(!of(rt, id).isEmpty(), "no foundation"))
                .thenWaitUntil(() -> check(of(rt, id).get(0).state() == BuildingStore.COMPLETE, "not finished"))
                .thenWaitUntil(() -> check(writesLanded(h, rt), "the writer has not landed the blocks"))
                .thenExecuteAfter(20, () -> equalsBlueprint(h, rt, of(rt, id).get(0), cropAgeFree))
                .thenSucceed();
    }

    /**
     * {@code raiders} enemy torches bring {@code id}, spawned finished at (20, 20), to its third stage; then they are
     * gone, and the stage's ranked blocks are air in the world.
     */
    private static void damageStagesRemoveRankedBlocks(GameTestHelper h, TemplateId id, int raiders) {
        MatchRuntime rt = MatchFixture.createRevealed(h);
        town(rt, 0);
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(id, new FactionSlot(0), 20, 20, 0));
        rt.submit(
                PlayerSlot.ADMIN,
                new SpawnUnits(TemplateSet.INFANTRY, new FactionSlot(1), new Vec2d(22, 28), raiders, 2));
        boolean crop = id.equals(FIELD);
        h.startSequence()
                .thenWaitUntil(() -> {
                    check(handles(rt).length == raiders && of(rt, id).size() == 1, "not ready");
                    check(
                            !crop
                                    || core(rt).queries().nodes().stream()
                                            .anyMatch(n -> n.amount() > 0 && n.ripening() == 0),
                            "the crop is not ripe");
                })
                .thenExecute(() -> rt.submit(
                        new PlayerSlot(1),
                        dev.strategos.core.protocol.Attack.replace(
                                UnitSet.of(handles(rt)), of(rt, id).get(0).handle())))
                .thenWaitUntil(() -> {
                    BuildingView b = of(rt, id).get(0);
                    check(b.hitPoints() < 0.34 * b.maxHitPoints(), "at " + b.hitPoints());
                })
                .thenExecute(() -> {
                    for (int raider : handles(rt)) { // gone at once, so the building is not burnt down
                        rt.damage(new dev.strategos.core.sim.ExternalDamage(
                                raider,
                                dev.strategos.core.sim.ExternalDamage.Kind.LETHAL,
                                0,
                                dev.strategos.core.sim.ExternalDamage.SourceKind.NONE));
                    }
                })
                .thenExecuteAfter(60, () -> {
                    BuildingView b = of(rt, id).get(0);
                    Blueprint bp = Objects.requireNonNull(core(rt).queries()
                            .templates()
                            .blueprint(Objects.requireNonNull(
                                            core(rt).queries().templates().byId(id))
                                    .netIndex()));
                    int fallen = dev.strategos.core.sim.build.DamageStages.fallen(
                            3, dev.strategos.core.sim.build.DamageRanks.of(bp).length, 0.85, 0.65, 0.35);
                    check(fallen > 0, id + " with nothing to fall");
                    int air = fallenInWorld(h, rt, b, fallen);
                    check(air == fallen, air + " of the third stage's " + fallen + " blocks are air");
                })
                .thenSucceed();
    }

    /** BLD-08 / M6 T19: four workers raise an arsenal (Town opens it); finished, it equals its blueprint. */
    @StrategosTest(batch = "construction", timeoutTicks = 4_000)
    public static void arsenal_is_built_and_equals_its_blueprint(GameTestHelper h) {
        builtEqualsBlueprint(h, ARSENAL, false);
    }

    /** The arsenal's third damage stage: its ranked blocks are air in the world. */
    @StrategosTest(batch = "construction", timeoutTicks = 6_000)
    public static void arsenal_damage_stages_remove_its_ranked_blocks(GameTestHelper h) {
        damageStagesRemoveRankedBlocks(h, ARSENAL, 16);
    }

    /** BLD-12.3: four workers raise a sentry tower on the Village list; finished, it equals its blueprint. */
    @StrategosTest(batch = "construction", timeoutTicks = 3_000)
    public static void sentry_tower_is_built_and_equals_its_blueprint(GameTestHelper h) {
        builtEqualsBlueprint(h, SENTRY_TOWER, false);
    }

    /** BLD-12.3: the sentry tower's third damage stage: its ranked blocks are air in the world. */
    @StrategosTest(batch = "construction", timeoutTicks = 6_000)
    public static void sentry_tower_damage_stages_remove_its_ranked_blocks(GameTestHelper h) {
        damageStagesRemoveRankedBlocks(h, SENTRY_TOWER, 12);
    }

    /** BLD-08: four workers raise a storehouse; finished, it equals its blueprint. */
    @StrategosTest(batch = "construction", timeoutTicks = 3_000)
    public static void storehouse_is_built_and_equals_its_blueprint(GameTestHelper h) {
        builtEqualsBlueprint(h, STOREHOUSE, false);
    }

    /** The storehouse's third damage stage: its ranked blocks are air in the world. */
    @StrategosTest(batch = "construction", timeoutTicks = 6_000)
    public static void storehouse_damage_stages_remove_its_ranked_blocks(GameTestHelper h) {
        damageStagesRemoveRankedBlocks(h, STOREHOUSE, 16);
    }

    /** Four workers raise a farmstead; finished, it equals its blueprint. */
    @StrategosTest(batch = "construction", timeoutTicks = 3_000)
    public static void farmstead_is_built_and_equals_its_blueprint(GameTestHelper h) {
        builtEqualsBlueprint(h, FARMSTEAD, false);
    }

    /** The farmstead's third damage stage: its ranked blocks are air in the world. */
    @StrategosTest(batch = "construction", timeoutTicks = 6_000)
    public static void farmstead_damage_stages_remove_its_ranked_blocks(GameTestHelper h) {
        damageStagesRemoveRankedBlocks(h, FARMSTEAD, 12);
    }

    /** ECO-09: four workers lay a field; finished, it equals its blueprint but for its wheat's age. */
    @StrategosTest(batch = "construction", timeoutTicks = 3_000)
    public static void field_is_built_and_equals_its_blueprint(GameTestHelper h) {
        builtEqualsBlueprint(h, FIELD, true);
    }

    /** The field's third damage stage (a ripe field's), its ranked blocks air in the world. */
    @StrategosTest(batch = "construction", timeoutTicks = 6_000)
    public static void field_damage_stages_remove_its_ranked_blocks(GameTestHelper h) {
        damageStagesRemoveRankedBlocks(h, FIELD, 3);
    }

    /**
     * ECO-08: the four deposits spawned in the arena stand in the world as their blueprints, block for block, on the
     * ground their node says (the top block of the first to be gathered).
     */
    @StrategosTest(batch = "construction", timeoutTicks = 600)
    public static void deposits_stand_as_their_blueprints(GameTestHelper h) {
        MatchRuntime rt = MatchFixture.createRevealed(h);
        List<TemplateId> ids = List.of(
                new TemplateId("strategos:building/quarry"),
                new TemplateId("strategos:building/quarry_large"),
                new TemplateId("strategos:building/iron_mine"),
                new TemplateId("strategos:building/iron_mine_large"));
        int[][] at = {{10, 10}, {20, 10}, {10, 20}, {20, 20}};
        for (int i = 0; i < ids.size(); i++) {
            rt.submit(PlayerSlot.ADMIN, new dev.strategos.core.protocol.SpawnDeposit(ids.get(i), at[i][0], at[i][1]));
        }
        h.startSequence()
                .thenWaitUntil(() -> {
                    for (int i = 0; i < ids.size(); i++) {
                        int index = Objects.requireNonNull(
                                        core(rt).queries().templates().byId(ids.get(i)))
                                .netIndex();
                        Blueprint b = Objects.requireNonNull(
                                core(rt).queries().templates().blueprint(index));
                        var node = core(rt).queries().nodes().stream()
                                .filter(n -> n.template() == index)
                                .findFirst()
                                .orElse(null);
                        check(node != null, ids.get(i) + " is not spawned yet");
                        Footprint footprint = Footprint.of(b, at[i][0], at[i][1], 0);
                        int baseY = node.topY() - b.y(b.count() - 1);
                        BlockPos origin = rt.space().origin();
                        BlockWriter writer = StrategosServer.get().writer();
                        for (int k = 0; k < b.count(); k++) {
                            BlockPos pos = new BlockPos(
                                    origin.getX() + footprint.worldX(b.x(k), b.z(k)),
                                    baseY + b.y(k),
                                    origin.getZ() + footprint.worldZ(b.x(k), b.z(k)));
                            BlockState want = writer.state(b.palette().get(b.state(k)));
                            check(
                                    h.getLevel().getBlockState(pos).equals(want),
                                    ids.get(i) + ": " + pos + " is "
                                            + h.getLevel().getBlockState(pos) + ", not " + want);
                        }
                    }
                })
                .thenSucceed();
    }

    /**
     * BLD-09.2: a whole house demolished by its owner: every block above its floor is air in the level, none of them
     * protected any more, the building gone from the core and its five of housing from the cap.
     */
    @StrategosTest(batch = "construction", timeoutTicks = 600)
    public static void demolishRemovesEveryBlockAndEffect(GameTestHelper h) {
        MatchRuntime rt = MatchFixture.createRevealed(h);
        town(rt, 0);
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, new FactionSlot(0), 20, 20, 0));
        var state = new Object() {
            int cap;
            List<BlockPos> blocks = List.of();
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    check(houses(rt).size() == 1, "no house yet");
                    equalsBlueprint(h, rt, houses(rt).get(0)); // its blocks all up
                })
                .thenExecute(() -> {
                    BuildingView house = houses(rt).get(0);
                    Blueprint bp = Objects.requireNonNull(core(rt).queries()
                            .templates()
                            .blueprint(Objects.requireNonNull(
                                            core(rt).queries().templates().byId(HOUSE))
                                    .netIndex()));
                    List<BlockPos> blocks = new ArrayList<>();
                    for (int k = 0; k < bp.count(); k++) {
                        if (bp.y(k) > 0) {
                            blocks.add(new BlockPos(
                                    rt.space().origin().getX()
                                            + house.footprint().worldX(bp.x(k), bp.z(k)),
                                    house.baseY() + bp.y(k),
                                    rt.space().origin().getZ()
                                            + house.footprint().worldZ(bp.x(k), bp.z(k))));
                        }
                    }
                    state.blocks = blocks;
                    state.cap = core(rt).queries().populationCap(new FactionSlot(0));
                    rt.submit(P0, new dev.strategos.core.protocol.Demolish(house.handle()));
                })
                .thenWaitUntil(() -> {
                    check(houses(rt).isEmpty(), "the house stands");
                    for (BlockPos pos : state.blocks) {
                        check(h.getLevel().getBlockState(pos).isAir(), pos + " still stands");
                        check(
                                StrategosServer.get()
                                                .writer()
                                                .protectedBlocks(h.getLevel())
                                                .owner(pos)
                                        == 0,
                                pos + " still protected");
                    }
                })
                .thenExecute(() -> check(
                        core(rt).queries().populationCap(new FactionSlot(0)) == state.cap - 5,
                        "the cap " + core(rt).queries().populationCap(new FactionSlot(0)) + ", was " + state.cap))
                .thenSucceed();
    }

    /**
     * UI-09.2: two houses placed with Shift for the same two workers, as Shift keeps placement armed: the first is
     * finished before the second is begun, and then the second too.
     */
    @StrategosTest(batch = "construction", arena = "arena_flat_48", timeoutTicks = 3_000)
    public static void shiftPlacedFoundationsAreBuiltInOrder(GameTestHelper h) {
        MatchRuntime rt = MatchFixture.createRevealed(h);
        town(rt, 2);
        var state = new Object() {
            int first;
            int second;
        };
        h.onEachTick(() -> {
            if (state.second == 0) {
                return;
            }
            BuildingView first = byHandle(rt, state.first);
            BuildingView second = byHandle(rt, state.second);
            if (first != null && second != null && first.state() != BuildingStore.COMPLETE && second.progress() > 0) {
                h.fail("the second house began at " + second.progress() + " before the first was done");
            }
        });
        h.startSequence()
                .thenWaitUntil(() -> check(handles(rt).length == 2, "no workers yet"))
                .thenExecute(() -> {
                    rt.submit(P0, new PlaceBuilding(HOUSE, 20, 20, 0, UnitSet.of(handles(rt)), QueueMode.QUEUE));
                    rt.submit(P0, new PlaceBuilding(HOUSE, 28, 20, 0, UnitSet.of(handles(rt)), QueueMode.QUEUE));
                })
                .thenWaitUntil(() -> {
                    check(houses(rt).size() == 2, "two foundations not laid");
                    state.first = houses(rt).stream()
                            .filter(b -> b.footprint().anchorX() == 20)
                            .findFirst()
                            .orElseThrow()
                            .handle();
                    state.second = houses(rt).stream()
                            .filter(b -> b.footprint().anchorX() == 28)
                            .findFirst()
                            .orElseThrow()
                            .handle();
                })
                .thenWaitUntil(() -> check(
                        houses(rt).stream().allMatch(b -> b.state() == BuildingStore.COMPLETE), "not both finished"))
                .thenSucceed();
    }

    private static @org.jspecify.annotations.Nullable BuildingView byHandle(MatchRuntime rt, int handle) {
        for (BuildingView b : core(rt).queries().buildings()) {
            if (b.handle() == handle) {
                return b;
            }
        }
        return null;
    }
}
