package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;
import static dev.strategos.gametest.suites.Units.handles;
import static dev.strategos.gametest.suites.Units.unit;

import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.MapWaypoint;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.Load;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.Unload;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.map.MapChecker;
import dev.strategos.core.testkit.Lakeside;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.mod.server.content.MapPackageLoader;
import dev.strategos.mod.server.match.MatchRuntime;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * UNIT-08 in a real level (M14 T23): ten foot soldiers cross the lake in one transport. A dock on the first start's
 * shore of {@code strategos:lakeside} trains the transport; ten infantry on the shore are sent aboard (the cargo count is
 * 0, then 10 while the hull holds them), the hull sails to the island, puts all ten ashore, and each stands on the
 * island alive, the hull empty.
 */
public final class TransportTests {
    private static final TemplateId DOCK = new TemplateId("strategos:building/dock");
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final TemplateId TRANSPORT = new TemplateId("strategos:unit/transport");
    private static final TemplateId INFANTRY = new TemplateId("strategos:unit/infantry");
    private static final PlayerSlot P0 = new PlayerSlot(0);
    private static final int LANE = 82;
    private static final int PASSENGERS = 10;

    private TransportTests() {}

    /** The cargo of hull {@code handle}: the units its garrison rows hold. */
    private static int aboard(MatchRuntime rt, int handle) {
        return core(rt).queries().garrisonOccupants(handle).length;
    }

    /**
     * UNIT-08.2: ten land units load into one transport on the lake's first shore, it crosses the water, unloads at the
     * island, and all ten stand there alive, within the timeout; the cargo count is asserted at each stage.
     */
    @StrategosTest(batch = "map_lakeside_transport", solo = true, timeoutTicks = 6_000)
    public static void tenAcross(GameTestHelper h) {
        MapManifest manifest = MapPackageLoader.load(h.getLevel().getServer(), NavalPathTests.LAKESIDE)
                .manifest();
        MapWaypoint wp = MapChecker.docks(manifest.waypoints()).get(0);
        MatchRuntime rt = MapTests.provingGround(h, LANE, 0, false, NavalPathTests.LAKESIDE);
        Lakeside lake = Lakeside.generate();
        // the first start's shore faces east (see FishingTests): the dock's land half lies west of its site
        int dockX = wp.x() - 4;
        int dockZ = wp.z() - 2;
        var state = new Object() {
            boolean built;
            boolean trained;
            boolean soldiersSpawned;
            boolean loaded;
            boolean unloaded;
            int transport;
            int[] soldiers = new int[0];
            boolean partial;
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
                return;
            }
            var docks = core(rt).queries().buildings().stream()
                    .filter(b -> b.template().equals(DOCK))
                    .toList();
            if (docks.isEmpty()) {
                return;
            }
            if (!state.trained) {
                state.trained = true;
                rt.submit(P0, new Train(docks.get(0).handle(), TRANSPORT));
                return;
            }
            if (state.transport == 0) {
                for (int handle : handles(rt)) {
                    if (unit(rt, handle).template().equals(TRANSPORT)) {
                        state.transport = handle;
                    }
                }
                return;
            }
            if (!state.soldiersSpawned) {
                state.soldiersSpawned = true;
                check(aboard(rt, state.transport) == 0, "a new transport already carries someone");
                rt.submit(
                        PlayerSlot.ADMIN,
                        new SpawnUnits(INFANTRY, Units.FACTION, new Vec2d(wp.x() - 12.5, wp.z() + 0.5), PASSENGERS, 2));
                return;
            }
            if (state.soldiers.length == 0) {
                List<Integer> found = new ArrayList<>();
                for (int handle : handles(rt)) {
                    if (unit(rt, handle).template().equals(INFANTRY)) {
                        found.add(handle);
                    }
                }
                if (found.size() < PASSENGERS) {
                    return;
                }
                state.soldiers = found.stream().mapToInt(Integer::intValue).toArray();
                return;
            }
            if (!state.loaded) {
                state.loaded = true;
                rt.submit(P0, new Load(UnitSet.of(state.soldiers), state.transport));
                return;
            }
            int cargo = aboard(rt, state.transport);
            check(cargo <= PASSENGERS, "the hull holds " + cargo + ", more than its ten");
            if (!state.unloaded) {
                if (cargo > 0 && cargo < PASSENGERS) {
                    state.partial = true; // boarding is gradual: a count between one and nine was seen
                }
                if (cargo < PASSENGERS) {
                    return; // still walking down to the landing
                }
                check(state.partial, "the ten came aboard in one tick: no partial count was ever seen");
                state.unloaded = true;
                rt.submit(P0, new Unload(state.transport, Lakeside.ISLAND_X, Lakeside.ISLAND_Z));
                return;
            }
            if (cargo > 0) {
                return; // still at sea
            }
            for (int handle : state.soldiers) {
                UnitView u = unit(rt, handle); // fails the test when a passenger died on the way
                int cx = (int) Math.floor(u.x());
                int cz = (int) Math.floor(u.z());
                if (lake.wet(cx, cz)
                        || Math.hypot(u.x() - Lakeside.ISLAND_X, u.z() - Lakeside.ISLAND_Z) > Lakeside.ISLAND_RADIUS) {
                    return; // still stepping out or walking on towards the island's heart
                }
            }
            h.succeed();
        });
    }
}
