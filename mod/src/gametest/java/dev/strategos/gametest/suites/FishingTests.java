package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;
import static dev.strategos.gametest.suites.Units.handles;
import static dev.strategos.gametest.suites.Units.unit;

import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.MapWaypoint;
import dev.strategos.core.protocol.Gather;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnShoals;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.map.MapChecker;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.testkit.Lakeside;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.registry.ModEntityTypes;
import dev.strategos.mod.server.content.MapPackageLoader;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.world.WorldReconciler;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import org.jspecify.annotations.Nullable;

/**
 * UNIT-08 in a real level (M14 T22): a fishing boat on {@code strategos:lakeside}. A dock on the first start's shore
 * trains a boat; it steps out as a {@code unit_ship} body on the water, fishes a shoal of exactly one load beside the
 * dock and brings it home; the shoal shows a sea pickle on its bed while it has food and the bed is water again once
 * the boat has taken it all.
 */
public final class FishingTests {
    private static final TemplateId DOCK = new TemplateId("strategos:building/dock");
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final TemplateId BOAT = new TemplateId("strategos:unit/fishing_boat");
    private static final PlayerSlot P0 = new PlayerSlot(0);
    private static final int LANE = 76;
    // Each test has its own ground. A match leaves its blocks in the world (the boat test's centre and dock stand in
    // air
    // cells the importer never writes), and a match abandoned while it imports leaves a half-placed map: either would
    // fault the next import into the same place. Real matches never meet: an arena slot is never reused.
    private static final int SHOALS_LANE = 78;
    private static final int AGAIN_LANE = 80;
    private static final int LOAD = 20; // a boat's capacity, in whole food
    private static final int FOOD = 0;

    private FishingTests() {}

    /**
     * UNIT-08.1: a dock trains a boat that spawns as a {@code unit_ship} on the water, gathers a shoal and deposits its
     * food at the dock; the shoal's sea pickle stands on its bed until the shoal is empty, then the bed is water.
     */
    @StrategosTest(batch = "map_lakeside_fishing", solo = true, timeoutTicks = 4_000)
    public static void boatWorksAShoal(GameTestHelper h) {
        MapManifest manifest = MapPackageLoader.load(h.getLevel().getServer(), NavalPathTests.LAKESIDE)
                .manifest();
        MapWaypoint wp = MapChecker.docks(manifest.waypoints()).get(0);
        MatchRuntime rt = MapTests.provingGround(h, LANE, 0, false, NavalPathTests.LAKESIDE);
        // the first start's shore faces east: the dock turned a quarter (water on its +x side), its land half to the
        // west of the dock site, which is the first deep column; the shoal lies a dozen blocks out on the same row
        int dockX = wp.x() - 4;
        int dockZ = wp.z() - 2;
        int shoalX = wp.x() + 12;
        int shoalZ = wp.z();
        BlockPos origin = rt.space().origin();
        BlockPos pickle =
                new BlockPos(origin.getX() + shoalX, origin.getY() + Lakeside.WATER_TOP - 1, origin.getZ() + shoalZ);
        var state = new Object() {
            boolean built;
            boolean trained;
            boolean pickleSeen;
            int boat;
            long food;

            @Nullable UnitEntity body;
        };
        h.onEachTick(() -> {
            if (rt.lifecycle() == MatchLifecycle.PREPARING) {
                return;
            }
            check(
                    rt.lifecycle() == MatchLifecycle.RUNNING,
                    "the match is " + rt.lifecycle() + ": " + rt.faultMessage());
            if (!state.built) {
                state.built = true;
                FactionSlot f = Units.FACTION;
                rt.submit(PlayerSlot.ADMIN, new Grant(f, "wood", 1_000));
                rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, f, 58, 196, 0));
                rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(DOCK, f, dockX, dockZ, 1));
                rt.submit(
                        PlayerSlot.ADMIN,
                        new SpawnShoals(List.of(new SpawnShoals.Cell(shoalX, Lakeside.WATER_TOP + 1, shoalZ)), LOAD));
                return;
            }
            List<BuildingView> docks = core(rt).queries().buildings().stream()
                    .filter(b -> b.template().equals(DOCK))
                    .toList();
            if (docks.isEmpty()) {
                return;
            }
            if (!state.pickleSeen) { // the writer lays it within a few ticks of the shoal's spawn
                state.pickleSeen = h.getLevel().getBlockState(pickle).is(Blocks.SEA_PICKLE);
            }
            if (!state.trained) {
                state.trained = true;
                state.food = core(rt).queries().treasury(Units.FACTION).stock().get(FOOD);
                rt.submit(P0, new Train(docks.get(0).handle(), BOAT));
                return;
            }
            if (state.boat == 0) {
                for (int handle : handles(rt)) {
                    if (unit(rt, handle).template().equals(BOAT)) {
                        state.boat = handle;
                    }
                }
                if (state.boat == 0) {
                    return;
                }
                check(state.pickleSeen, "no sea pickle stood on the bed of the shoal (" + pickle + ") by now");
                rt.submit(
                        P0, Gather.replace(UnitSet.of(state.boat), shoalX, origin.getY() + Lakeside.WATER_TOP, shoalZ));
                return;
            }
            if (state.body == null) {
                List<UnitEntity> bodies = Units.bodiesOf(h.getLevel(), rt, state.boat);
                if (bodies.isEmpty()) {
                    return;
                }
                state.body = bodies.get(0);
                check(
                        state.body.getType() == ModEntityTypes.UNIT_SHIP.get(),
                        "the boat's body is a " + state.body.getType());
                BlockPos under = BlockPos.containing(state.body.getX(), state.body.getY() - 0.5, state.body.getZ());
                check(
                        h.getLevel().getFluidState(under).is(FluidTags.WATER),
                        "the boat's body stands over " + h.getLevel().getBlockState(under) + " at " + under);
            }
            long stock = core(rt).queries().treasury(Units.FACTION).stock().get(FOOD);
            if (stock >= state.food + LOAD * 1_000L) {
                if (!h.getLevel().getBlockState(pickle).is(Blocks.WATER)) {
                    return; // the writer restores the water within a few ticks of the last fish
                }
                h.succeed();
            }
        });
    }

    /**
     * UNIT-08.2: the lakeside map's own {@code shoal_<n>} waypoints become shoals through the real start path
     * ({@code StartupPopulation}, no hand-submitted command): each shows its sea pickle on the lake's bed, and a pickle
     * a crash or a chunk reload took is put back by the world reconciler from the core's claims.
     */
    @StrategosTest(batch = "map_lakeside_shoals", solo = true, timeoutTicks = 1_800)
    public static void mapShoalsShowTheirPickles(GameTestHelper h) {
        MatchRuntime rt = MapTests.provingGround(h, SHOALS_LANE, 0, false, NavalPathTests.LAKESIDE);
        BlockPos origin = rt.space().origin();
        int[][] shoals = {{150, 150}, {Lakeside.mirror(150), Lakeside.mirror(150)}};
        var state = new Object() {
            boolean broken;
        };
        h.onEachTick(() -> {
            if (rt.lifecycle() == MatchLifecycle.PREPARING) {
                return;
            }
            check(rt.lifecycle() == MatchLifecycle.RUNNING, "the match is " + rt.lifecycle());
            long fish = core(rt).queries().nodes().stream()
                    .filter(n -> n.kind() == MaterialKind.FISH)
                    .count();
            check(fish == 2, "the map's two shoals are not in the match yet (" + fish + ")");
            BlockPos first = bed(origin, shoals[0]);
            for (int[] shoal : shoals) {
                check(
                        h.getLevel().getBlockState(bed(origin, shoal)).is(Blocks.SEA_PICKLE),
                        "no sea pickle yet on the bed at " + bed(origin, shoal));
            }
            if (!state.broken) { // a crash lost the block: the reconciler puts it back from the claims
                state.broken = true;
                h.getLevel().setBlock(first, Blocks.WATER.defaultBlockState(), 3);
                WorldReconciler.reconcile(StrategosServer.get().writer(), h.getLevel(), rt, core(rt));
            }
            check(
                    h.getLevel().getBlockState(first).is(Blocks.SEA_PICKLE),
                    "the reconciler did not put the pickle back at " + first);
            h.succeed();
        });
    }

    /**
     * UNIT-08.3: the pickles a match leaves in the world do not stop the next import into the same place: a lakeside
     * match with shoals is disposed (its blocks stay, as every match's do), and a second match in the same lane imports
     * the map over them (the importer writes every placed cell, the shoal's water cell among them), runs, and shows its
     * own pickles.
     */
    @StrategosTest(batch = "map_lakeside_again", solo = true, timeoutTicks = 2_400)
    public static void secondMatchImportsOverTheFirstsPickles(GameTestHelper h) {
        MatchRuntime first = MapTests.provingGround(h, AGAIN_LANE, 0, false, NavalPathTests.LAKESIDE);
        BlockPos origin = first.space().origin();
        int[] shoal = {150, 150};
        var state = new Object() {
            @Nullable MatchRuntime second;

            boolean disposed;
            long at;
        };
        h.onEachTick(() -> {
            if (state.disposed && state.second == null) {
                if (h.getTick() - state.at < 40) {
                    return;
                }
                state.second = MapTests.provingGround(h, AGAIN_LANE, 0, false, NavalPathTests.LAKESIDE);
                return;
            }
            MatchRuntime rt = state.second != null ? state.second : first;
            if (rt.lifecycle() == MatchLifecycle.PREPARING) {
                return;
            }
            check(
                    rt.lifecycle() == MatchLifecycle.RUNNING,
                    "the match is " + rt.lifecycle() + ": " + rt.faultMessage());
            check(
                    h.getLevel().getBlockState(bed(origin, shoal)).is(Blocks.SEA_PICKLE),
                    "no sea pickle on the bed at " + bed(origin, shoal));
            if (state.second == null) { // the first match is over and gone; its blocks stay
                state.disposed = true;
                StrategosServer.get().matches().dispose(first.id());
                state.at = h.getTick();
                return;
            }
            h.succeed();
        });
    }

    private static BlockPos bed(BlockPos origin, int[] column) {
        return new BlockPos(
                origin.getX() + column[0], origin.getY() + Lakeside.WATER_TOP - 1, origin.getZ() + column[1]);
    }
}
