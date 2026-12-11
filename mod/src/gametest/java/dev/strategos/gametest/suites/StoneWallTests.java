package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import com.google.gson.JsonObject;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.PlaceWall;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.ContentSwap;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.build.GateDoor;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.match.MatchRecord;
import dev.strategos.mod.server.match.MatchRegistry;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.persist.MatchData;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;

/** Stone walls in a real level (BLD-14; M14 spec §2.3): the line follows the ground, with its towers and its gate. */
public final class StoneWallTests {
    static final TemplateId WALL = new TemplateId("strategos:building/stone_wall");
    static final TemplateId GATE = new TemplateId("strategos:building/stone_wall_gate");
    static final TemplateId TOWER = new TemplateId("strategos:building/stone_tower");
    private static final PlayerSlot P0 = new PlayerSlot(0);

    /** The line's row and the ground's rise under each of its seven segments, from x = 12 in fours. */
    private static final int ROW = 20;

    private static final int[] RISE = {0, 0, 1, 2, 2, 1, 0};

    private StoneWallTests() {}

    /** A hill under the line, raised before the match captures the arena: each segment's four columns, flat across. */
    private static void hill(GameTestHelper h) {
        for (int k = 0; k < RISE.length; k++) {
            for (int x = 12 + 4 * k; x < 16 + 4 * k; x++) {
                for (int z = ROW - 3; z <= ROW + 3; z++) {
                    for (int y = 2; y < 2 + RISE[k]; y++) {
                        h.setBlock(new BlockPos(x, y, z), Blocks.DIRT);
                    }
                }
            }
        }
    }

    /** The built-in set with the stone walls on the worker's build list, so a Village faction may lay them. */
    private static TemplateSet withWalls() {
        TemplateSet b = TemplateSet.builtin();
        List<TemplateCompiler.Flat> flats = new ArrayList<>();
        for (UnitTemplate t : b.all()) {
            JsonObject json = b.flattened(t.id()).deepCopy();
            if (t.id().equals(TemplateSet.WORKER)) {
                JsonObject builder = json.getAsJsonObject("Builder");
                builder.addProperty(
                        "buildings",
                        builder.get("buildings").getAsString() + " " + WALL.value() + " " + GATE.value() + " "
                                + TOWER.value());
            }
            flats.add(new TemplateCompiler.Flat(t.id(), t.netIndex(), json));
        }
        List<TemplateCompiler.TechFlat> techs = new ArrayList<>();
        for (TechDef t : b.techs()) {
            techs.add(new TemplateCompiler.TechFlat(t.id(), t.netIndex(), t.toJson()));
        }
        return TemplateCompiler.fromFlattened(flats, techs).set();
    }

    private static List<BuildingView> line(MatchRuntime rt) {
        return core(rt).queries().buildings().stream()
                .filter(b -> b.template().equals(WALL)
                        || b.template().equals(GATE)
                        || b.template().equals(TOWER))
                .sorted(Comparator.comparingInt(b -> b.footprint().anchorX()))
                .toList();
    }

    /**
     * BLD-14.2: a stone wall drawn from (12, 20) to (39, 20) over a hill that rises two blocks and falls again is laid
     * as seven segments end to end, the second a gate, a tower at both ends and every 12 blocks (the first, fourth and
     * last), each standing on its own ground: a segment's lowest layer at the highest ground under it, so the chain
     * climbs and descends with the hill and has no gap.
     */
    @StrategosTest(arena = "arena_flat_48", timeoutTicks = 600)
    public static void followsTerrain(GameTestHelper h) {
        hill(h);
        MatchRuntime rt = Units.match(h);
        ConstructionTests.town(rt, 0);
        for (String resource : List.of("stone", "iron")) {
            rt.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), resource, 2_000));
        }
        rt.queueSwap(new ContentSwap(withWalls()));
        int floor = h.absolutePos(new BlockPos(0, 1, 0)).getY();
        h.startSequence()
                .thenWaitUntil(() -> check(
                        core(rt).queries().buildings().size() == 1
                                && core(rt).queries().templates().byId(WALL) != null
                                && core(rt).queries()
                                                .templates()
                                                .blueprint(core(rt).queries()
                                                        .templates()
                                                        .byId(WALL)
                                                        .netIndex())
                                        != null,
                        "the town is not up yet"))
                .thenExecuteAfter(
                        2, () -> rt.submit(P0, new PlaceWall(WALL, 12, ROW, 39, ROW, List.of(1), UnitSet.of())))
                .thenWaitUntil(() -> check(line(rt).size() == 7, line(rt).size() + " segments, not 7"))
                .thenExecute(() -> {
                    List<BuildingView> line = line(rt);
                    for (int k = 0; k < 7; k++) {
                        BuildingView b = line.get(k);
                        boolean tower = k == 0 || k == 3 || k == 6;
                        check(b.footprint().anchorX() == 12 + 4 * k, "segment " + k + " is off its place");
                        check(
                                b.template().equals(k == 1 ? GATE : tower ? TOWER : WALL),
                                "segment " + k + " is " + b.template());
                        check(
                                b.footprint().anchorZ() == (tower ? ROW - 1 : ROW),
                                "segment " + k + " is off its row: "
                                        + b.footprint().anchorZ());
                        check(
                                b.baseY() == floor + RISE[k],
                                "segment " + k + " stands at " + b.baseY() + ", the ground is " + (floor + RISE[k]));
                    }
                })
                .thenSucceed();
    }

    /** The level's block at layer {@code layer} of the gate's column {@code column} (match-local, {@code x << 16 | z}). */
    private static BlockPos cell(MatchRuntime rt, GateDoor door, int column, int layer) {
        return new BlockPos(
                rt.space().origin().getX() + (column >>> 16),
                door.baseY() + layer,
                rt.space().origin().getZ() + (column & 0xFFFF));
    }

    private static List<BlockPos> cells(MatchRuntime rt, GateDoor door) {
        List<BlockPos> out = new ArrayList<>();
        for (int column : door.columns()) {
            for (int layer = 0; layer < door.layers(); layer++) {
                out.add(cell(rt, door, column, layer));
            }
        }
        return out;
    }

    /**
     * BLD-14.3: a finished stone gate stands as bars over its four columns and three layers; an ally coming near takes
     * all twelve away, and when it leaves they come back, but not into a cell where a block was placed meanwhile.
     */
    @StrategosTest(arena = "arena_flat_48", timeoutTicks = 1_200)
    public static void gate_bars_open_and_close(GameTestHelper h) {
        MatchRuntime rt = Units.match(h);
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(GATE, new FactionSlot(0), 16, 20, 0));
        Units.spawn(rt, 17.5, 28.5, 1, 0);
        var state = new Object() {
            BlockPos kept;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    check(core(rt).queries().gateDoors().size() == 1, "the gate is not registered yet");
                    GateDoor door = core(rt).queries().gateDoors().get(0);
                    check(door.layers() == 3 && door.columns().size() == 4, "the gate is not three by four");
                    for (BlockPos pos : cells(rt, door)) {
                        check(h.getLevel().getBlockState(pos).is(Blocks.IRON_BARS), pos + " is not bars yet");
                    }
                    check(!door.open(), "the door is open with nobody near");
                })
                .thenExecute(() -> Units.move(rt, Units.onlyUnit(rt), 17.5, 23.5))
                .thenWaitUntil(() -> {
                    GateDoor door = core(rt).queries().gateDoors().get(0);
                    check(door.open(), "the door is not open yet");
                    for (BlockPos pos : cells(rt, door)) {
                        check(h.getLevel().getBlockState(pos).isAir(), pos + " still holds a bar");
                    }
                })
                .thenExecute(() -> {
                    GateDoor door = core(rt).queries().gateDoors().get(0);
                    state.kept = cell(rt, door, door.columns().get(1), 1);
                    h.getLevel().setBlock(state.kept, Blocks.OAK_PLANKS.defaultBlockState(), 3);
                    Units.move(rt, Units.onlyUnit(rt), 17.5, 40.5);
                })
                .thenWaitUntil(() -> {
                    GateDoor door = core(rt).queries().gateDoors().get(0);
                    check(!door.open(), "the door is not shut yet");
                    for (BlockPos pos : cells(rt, door)) {
                        if (pos.equals(state.kept)) {
                            check(h.getLevel().getBlockState(pos).is(Blocks.OAK_PLANKS), "the placed block was taken");
                        } else {
                            check(h.getLevel().getBlockState(pos).is(Blocks.IRON_BARS), pos + " has no bar back yet");
                        }
                    }
                })
                .thenExecuteAfter(
                        40,
                        () -> check(
                                h.getLevel().getBlockState(state.kept).is(Blocks.OAK_PLANKS),
                                "the placed block is gone after a while"))
                .thenSucceed();
    }

    /**
     * BLD-14.3, with nothing remembered: a stone gate that stands open when its match is saved, unloaded and restored
     * (a new runtime, with none of the old one's state) still has its twelve bars come back when its ally leaves. A
     * block placed in a cell is gate_bars_open_and_close's: a resumed match's reconciler rewrites the building's blocks.
     */
    @StrategosTest(batch = "construction", arena = "arena_flat_48", timeoutTicks = 1_800)
    public static void gate_bars_return_after_a_reload(GameTestHelper h) {
        MatchRegistry registry = StrategosServer.get().matches();
        MatchRuntime rt = MatchFixture.create(
                h, MatchFixture.options(SimHarness.DEFAULT_SEED, h).withPersistent(true));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(GATE, new FactionSlot(0), 16, 20, 0));
        Units.spawn(rt, 17.5, 28.5, 1, 0);
        var state = new Object() {
            MatchRuntime back = rt;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    check(core(rt).queries().gateDoors().size() == 1, "the gate is not registered yet");
                    for (BlockPos pos : cells(rt, core(rt).queries().gateDoors().get(0))) {
                        check(h.getLevel().getBlockState(pos).is(Blocks.IRON_BARS), pos + " is not bars yet");
                    }
                })
                .thenExecute(() -> Units.move(rt, Units.onlyUnit(rt), 17.5, 23.5))
                .thenWaitUntil(() -> {
                    GateDoor door = core(rt).queries().gateDoors().get(0);
                    check(door.open(), "the door is not open yet");
                    for (BlockPos pos : cells(rt, door)) {
                        check(h.getLevel().getBlockState(pos).isAir(), pos + " still holds a bar");
                    }
                })
                .thenExecute(() -> {
                    GateDoor door = core(rt).queries().gateDoors().get(0);
                    MatchData data = rt.data();
                    MatchRecord record = registry.record(rt.id());
                    check(data != null && record != null, "no blob or record");
                    CompoundTag tag = data.save(new CompoundTag(), h.getLevel().registryAccess());
                    registry.unload(rt.id());
                    state.back = registry.restore(h.getLevel(), record, MatchData.load(rt.id(), tag));
                    registry.resume(state.back.id());
                })
                .thenWaitUntil(
                        () -> check(core(state.back).queries().gateDoors().size() == 1, "no gate after reload"))
                .thenExecute(() -> Units.move(state.back, Units.onlyUnit(state.back), 17.5, 40.5))
                .thenWaitUntil(() -> {
                    GateDoor door = core(state.back).queries().gateDoors().get(0);
                    check(!door.open(), "the door is not shut yet");
                    for (BlockPos pos : cells(state.back, door)) {
                        check(h.getLevel().getBlockState(pos).is(Blocks.IRON_BARS), pos + " has no bar back yet");
                    }
                })
                .thenSucceed();
    }

    /**
     * PATH-12 on the stone gate: a wall of stone segments across the arena at x 16..17 with a stone gate over z 21..22; a
     * unit of its owner's, ordered through, has the bars taken away as it comes near and ends on the far side.
     */
    @StrategosTest(arena = "arena_flat_48", timeoutTicks = 1_500)
    public static void an_ally_walks_through_the_open_stone_gate(GameTestHelper h) {
        MatchRuntime rt = Units.match(h);
        for (int z = 0; z < 48; z += 4) {
            rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(z == 20 ? GATE : WALL, new FactionSlot(0), 16, z, 1));
        }
        Units.spawn(rt, 10.5, 21.5, 1, 0);
        var state = new Object() {
            boolean opened;
        };
        h.onEachTick(() -> {
            if (!core(rt).queries().gateDoors().isEmpty()) {
                GateDoor door = core(rt).queries().gateDoors().get(0);
                boolean allAir = true;
                for (BlockPos pos : cells(rt, door)) {
                    allAir &= h.getLevel().getBlockState(pos).isAir();
                }
                state.opened |= door.open() && allAir;
            }
        });
        h.startSequence()
                .thenWaitUntil(() -> {
                    check(core(rt).queries().gateDoors().size() == 1, "the gate is not registered yet");
                    check(core(rt).queries().footprintAt(16, 0), "the footprints are not blocked yet");
                    check(Units.handles(rt).length == 1, "no unit yet");
                })
                .thenExecute(() -> Units.move(rt, Units.onlyUnit(rt), 24.5, 21.5))
                .thenWaitUntil(() -> {
                    check(Units.unit(rt, Units.onlyUnit(rt)).x() > 23.5, "it has not crossed yet");
                    check(state.opened, "the bars were never all taken away while it passed");
                })
                .thenSucceed();
    }

    /**
     * BLD-14.3: a stone wall of two towers and two pieces between them, finished; three soldiers ordered to cells on its
     * top climb by a tower's stair and stand there, their bodies four blocks above the wall's base layer, and another
     * piece finished beside them does not put them out.
     */
    @StrategosTest(arena = "arena_flat_48", timeoutTicks = 1_800)
    public static void unitsWalkOnTop(GameTestHelper h) {
        MatchRuntime rt = Units.match(h);
        FactionSlot own = new FactionSlot(0);
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(TOWER, own, 12, 19, 0)); // rows 19..22, the doorway on row 19
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(WALL, own, 16, 20, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(WALL, own, 20, 20, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(TOWER, own, 24, 19, 0));
        Units.spawn(rt, 13.5, 14.5, 3, 1);
        double[][] cells = {{21.5, 20.5}, {22.5, 21.5}, {18.5, 20.5}};
        var state = new Object() {
            double top;
        };
        h.startSequence()
                .thenWaitUntil(() -> {
                    check(core(rt).queries().buildings().size() == 4, "the wall is not up yet");
                    check(Units.handles(rt).length == 3, "the soldiers are not here yet");
                    check(core(rt).queries().footprintAt(21, 20), "the footprints are not blocked yet");
                })
                .thenExecute(() -> {
                    state.top = line(rt).get(0).baseY() + 4;
                    int[] handles = Units.handles(rt);
                    for (int i = 0; i < 3; i++) {
                        Units.move(rt, handles[i], cells[i][0], cells[i][1]);
                    }
                })
                .thenWaitUntil(() -> {
                    int[] handles = Units.handles(rt);
                    for (int i = 0; i < 3; i++) {
                        var u = Units.unit(rt, handles[i]);
                        check(
                                Math.abs(u.x() - cells[i][0]) < 0.3
                                        && Math.abs(u.z() - cells[i][1]) < 0.3
                                        && Math.abs(u.y() - state.top) < 0.1,
                                "soldier " + i + " is at (" + u.x() + ", " + u.y() + ", " + u.z()
                                        + "), not on the top");
                        Units.assertOnCorePose(rt, Units.body(rt, handles[i]), handles[i], 0.3);
                    }
                })
                .thenExecute(() ->
                        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(WALL, own, 20, 23, 0))) // beside the wall's row
                .thenExecuteAfter(60, () -> {
                    check(core(rt).queries().buildings().size() == 5, "the fifth piece is not finished");
                    int[] handles = Units.handles(rt);
                    check(handles.length == 3, "a soldier is gone");
                    for (int i = 0; i < 3; i++) {
                        var u = Units.unit(rt, handles[i]);
                        check(
                                Math.abs(u.y() - state.top) < 0.1,
                                "soldier " + i + " was put out of the top: y " + u.y());
                        check(Math.abs(u.x() - cells[i][0]) < 0.3, "soldier " + i + " moved: x " + u.x());
                    }
                })
                .thenSucceed();
    }
}
