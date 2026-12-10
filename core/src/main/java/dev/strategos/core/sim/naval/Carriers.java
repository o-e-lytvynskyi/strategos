package dev.strategos.core.sim.naval;

import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.Notice;
import dev.strategos.core.sim.OrderReceived;
import dev.strategos.core.sim.UnitDied;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.Placing;
import dev.strategos.core.sim.econ.Loot;
import dev.strategos.core.sim.garrison.Garrisons;
import dev.strategos.core.sim.nav.Landings;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PathService;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.order.OrderKind;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What a transport does with its cargo (UNIT-08, ADR-0035 decision 3): the garrison generalised, a holder being a unit
 * as well as a building. The records are {@link dev.strategos.core.sim.garrison.GarrisonStore}'s, keyed by the
 * transport's handle, so they are saved, hashed and checked on restore with the garrison's, and a match without a
 * transport keeps every byte; this class is the unit holder's rules: its capacity and what it admits from {@code
 * GarrisonHolder}, boarding, the landing a voyage goes to, the way out onto land, and a sunk hull's cargo.
 *
 * <p>Only a faction's own units board its own transport (no ally's, so an alliance's end leaves no cargo in a former
 * ally's hull). A voyage ashore is the transport's move order to the landing's shore cell, marked by {@link
 * #UNLOAD_SLOT} and holding the goal and the land cell as its anchors: it is saved with the order, and the cargo steps
 * out when the hull is within {@link #ARRIVE} of the cell; an order replaced on the way leaves the cargo aboard.
 */
@CoreApi
public final class Carriers {
    /** The slot of a move order that is a voyage to unload: no formation slot comes near it. */
    public static final int UNLOAD_SLOT = 0x554E4C;

    /** How near the shore cell's centre the hull must be for the cargo to step out, in blocks. */
    public static final double ARRIVE = 2.0;

    /** How far from the landing's land cell a unit may stand and still board, in blocks (a crowd stands round it). */
    public static final double BOARD_REACH = 4.0;

    /** How far above or below the hull a unit may stand and still board, in blocks. */
    public static final double BOARD_RISE = 3;

    private static final Footprint NO_BUILDING = new Footprint(-1, -1, 0, 0, 0);

    private Carriers() {}

    /** Unit {@code carrier}'s capacity from {@code GarrisonHolder/capacity}: 0 for a unit that holds none. */
    public static int capacity(MatchState s, int carrier) {
        int path = s.stats().path(CorePaths.GARRISON_CAPACITY);
        if (path < 0 || BuildingStore.isBuilding(carrier) || !s.entities().isAlive(carrier)) {
            return 0;
        }
        int i = Handle.index(carrier);
        double v =
                s.stats().blockValue(s.identity().templateIndex(i), s.identity().faction(i), path);
        return Double.isFinite(v) && v > 0 ? (int) Math.round(v) : 0;
    }

    /** Whether unit {@code carrier} is a living hull that holds units. */
    public static boolean isCarrier(MatchState s, int carrier) {
        return capacity(s, carrier) > 0;
    }

    /** Whether the hull has no room for one more. */
    public static boolean full(MatchState s, int carrier) {
        return s.garrison().count(carrier) >= capacity(s, carrier);
    }

    /** Whether unit {@code index} may board hull {@code carrier} at all: its own faction's, a land unit of a class it admits. */
    public static boolean admits(MatchState s, int index, int carrier) {
        if (!isCarrier(s, carrier) || Handle.index(carrier) == index) {
            return false;
        }
        int hull = Handle.index(carrier);
        if (s.identity().faction(hull) != s.identity().faction(index) || s.mobility(index) == MobilityClass.NAVAL) {
            return false;
        }
        int path = s.stats().tokenPath(CorePaths.GARRISON_CLASSES);
        List<String> admitted = path < 0
                ? null
                : s.stats()
                        .blockTokens(
                                s.identity().templateIndex(hull), s.identity().faction(hull), path);
        if (admitted == null) {
            return false;
        }
        for (String token : s.stats().classes(index)) {
            if (admitted.contains(token)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether unit {@code index} may board hull {@code carrier} now: the hull lies at the landing whose land cell is
     * ({@code placeX}, {@code placeZ}), within {@link #ARRIVE} of the shore cell beside it, and the unit stands within
     * {@link #BOARD_REACH} of that land cell and a step of the hull's height.
     */
    public static boolean near(MatchState s, int index, int carrier, double placeX, double placeZ) {
        return atLanding(s, carrier, placeX, placeZ)
                && DetMath.length(s.motion().x(index) - placeX, s.motion().z(index) - placeZ) <= BOARD_REACH
                && Math.abs(s.motion().y(index) - s.motion().y(Handle.index(carrier))) <= BOARD_RISE;
    }

    /** Whether hull {@code carrier} lies at the landing whose land cell is ({@code placeX}, {@code placeZ}). */
    public static boolean atLanding(MatchState s, int carrier, double placeX, double placeZ) {
        if (!s.entities().isAlive(carrier)) {
            return false;
        }
        int hull = Handle.index(carrier);
        return DetMath.length(s.motion().x(hull) - placeX, s.motion().z(hull) - placeZ) <= 1 + ARRIVE;
    }

    /** The water node under hull {@code carrier} on the naval grid, or -1. */
    public static int waterNode(MatchState s, int carrier) {
        int hull = Handle.index(carrier);
        return PathService.startNode(
                s,
                s.surfaces(MobilityClass.NAVAL),
                s.motion().x(hull),
                s.motion().y(hull),
                s.motion().z(hull));
    }

    /** The highest land surface of column ({@code x}, {@code z}) a foot unit stands on, as a node of {@code land}, or -1. */
    public static int landNode(SurfaceGrid land, int x, int z) {
        if (!land.inside(x, z)) {
            return -1;
        }
        for (int layer = land.count(x, z) - 1; layer >= 0; layer--) {
            int surface = land.surface(x, z, layer);
            if (Surface.passable(surface) && Surface.kind(surface) != Surface.SHALLOW_WATER) {
                return land.node(x, z, layer);
            }
        }
        return -1;
    }

    /** The landing of hull {@code carrier} nearest land cell ({@code goalX}, {@code goalZ}), or null when it has none. */
    public static Landings.@Nullable Landing landing(MatchState s, int carrier, int goalX, int goalZ) {
        SurfaceGrid land = s.surfaces(MobilityClass.INFANTRY);
        int goal = landNode(land, goalX, goalZ);
        int from = waterNode(s, carrier);
        if (goal < 0 || from < 0) {
            return null;
        }
        return Landings.nearest(s.surfaces(MobilityClass.NAVAL), from, land, goal);
    }

    /** Orders hull {@code carrier} to sail to {@code landing}'s shore cell, as a plain move. */
    public static void sailTo(MatchState s, int carrier, Landings.Landing landing) {
        int hull = Handle.index(carrier);
        s.orders().replace(hull, OrderKind.MOVE, landing.shoreX() + 0.5, landing.shoreZ() + 0.5, 0, 0);
        s.bus().publish(new OrderReceived(carrier));
    }

    /**
     * Orders hull {@code carrier} to sail to {@code landing} and put its cargo ashore there, each unit to walk on to
     * ({@code goalX}, {@code goalZ}); when it is already there they step out at once.
     */
    public static void sailToUnload(MatchState s, int carrier, Landings.Landing landing, int goalX, int goalZ) {
        int hull = Handle.index(carrier);
        double sx = landing.shoreX() + 0.5;
        double sz = landing.shoreZ() + 0.5;
        if (DetMath.length(s.motion().x(hull) - sx, s.motion().z(hull) - sz) <= ARRIVE) {
            if (release(s, carrier, goalX + 0.5, goalZ + 0.5, landing.landX(), landing.landZ())) {
                s.spatial().rebuild(s);
            }
            return;
        }
        s.orders()
                .replace(
                        hull,
                        OrderKind.MOVE,
                        sx,
                        sz,
                        0,
                        UNLOAD_SLOT,
                        0,
                        List.of(
                                new Vec2d(goalX + 0.5, goalZ + 0.5),
                                new Vec2d(landing.landX() + 0.5, landing.landZ() + 0.5)));
        s.bus().publish(new OrderReceived(carrier));
    }

    /**
     * Each tick: cargo rides at its hull's place (so it sees from there, as a garrison sees from its building's); a hull
     * on a voyage to unload that has come to its shore cell puts its cargo ashore; a voyage that ended with cargo still
     * aboard (its order replaced, or the hull stopped short) tells the faction.
     */
    public static void step(MatchState s) {
        boolean released = false;
        for (int carrier : s.garrison().carriers()) {
            if (!s.entities().isAlive(carrier)) {
                continue;
            }
            int hull = Handle.index(carrier);
            for (int k = 0, n = s.garrison().count(carrier); k < n; k++) {
                int i = Handle.index(s.garrison().occupantAt(carrier, k));
                s.motion()
                        .set(
                                i,
                                s.motion().x(hull),
                                s.motion().y(hull),
                                s.motion().z(hull),
                                s.motion().yaw(i));
            }
            if (!onVoyage(s, hull)) {
                if (s.garrison().forgetUnloading(carrier)) {
                    stranded(s, carrier);
                }
                continue;
            }
            if (DetMath.length(
                            s.motion().x(hull) - s.orders().targetX(hull),
                            s.motion().z(hull) - s.orders().targetZ(hull))
                    > ARRIVE) {
                s.garrison().noteUnloading(carrier);
                continue;
            }
            Vec2d goal = s.orders().anchor(hull, 0);
            Vec2d land = s.orders().anchor(hull, 1);
            released |= release(s, carrier, goal.x(), goal.z(), (int) Math.floor(land.x()), (int) Math.floor(land.z()));
            if (s.garrison().count(carrier) > 0) {
                s.garrison().noteUnloading(carrier); // someone had no cell: the voyage ends with them aboard
            } else {
                s.garrison().forgetUnloading(carrier);
            }
        }
        for (int carrier : s.garrison().unloadingCarriers()) {
            if (s.garrison().count(carrier) == 0) {
                s.garrison().forgetUnloading(carrier); // everyone is ashore: nothing to tell
            }
        }
        if (released) {
            s.spatial().rebuild(s);
        }
    }

    /** Whether hull index {@code hull}'s current order is a voyage to unload. */
    private static boolean onVoyage(MatchState s, int hull) {
        return s.orders().size(hull) > 0
                && s.orders().kind(hull) == OrderKind.MOVE
                && s.orders().slot(hull) == UNLOAD_SLOT
                && s.orders().anchorCount(hull) >= 2;
    }

    /**
     * After a restore: the voyages the saved orders hold are noted again (the note is never saved), so a voyage whose
     * order is replaced on the first tick after it tells the faction as the match it was saved from does.
     */
    public static void reseed(MatchState s) {
        for (int carrier : s.garrison().carriers()) {
            int hull = Handle.index(carrier);
            if (s.entities().isAlive(carrier)
                    && onVoyage(s, hull)
                    && DetMath.length(
                                    s.motion().x(hull) - s.orders().targetX(hull),
                                    s.motion().z(hull) - s.orders().targetZ(hull))
                            > ARRIVE) {
                s.garrison().noteUnloading(carrier);
            }
        }
    }

    /** The voyage of {@code carrier} to unload ended with units still aboard: its faction is told. */
    private static void stranded(MatchState s, int carrier) {
        if (s.garrison().count(carrier) > 0) {
            s.outputs()
                    .add(new Notice(
                            new FactionSlot(s.identity().faction(Handle.index(carrier))),
                            NoticeKind.ORDER_FAILED,
                            carrier,
                            "unload"));
        }
    }

    /**
     * Lets hull {@code carrier}'s cargo out, in the order it boarded, each onto the next free land cell round ({@code
     * landX}, {@code landZ}), then on its way to ({@code goalX}, {@code goalZ}). A unit with no free cell stays aboard.
     * Whether anyone came out.
     */
    private static boolean release(MatchState s, int carrier, double goalX, double goalZ, int landX, int landZ) {
        List<int[]> used = new ArrayList<>();
        boolean any = false;
        for (int handle : s.garrison().occupants(carrier)) {
            int i = Handle.index(handle);
            if (!s.entities().isAlive(handle) || s.garrison().buildingOf(i) != carrier) {
                continue;
            }
            int[] cell = Garrisons.nextFree(s, NO_BUILDING, landX, landZ, s.mobility(i), used);
            if (cell == null) {
                continue;
            }
            used.add(cell);
            s.garrison().remove(i);
            double floor = Placing.standFloor(s.surfacesFor(i), s.config().bounds(), cell[0], cell[1]);
            double y = Double.isNaN(floor) ? s.motion().y(i) : floor;
            s.motion().set(i, cell[0] + 0.5, y, cell[1] + 0.5, s.motion().yaw(i));
            s.frame().add(handle, cell[0] + 0.5, y, cell[1] + 0.5, s.motion().yaw(i), (byte) 0);
            s.motion().setLatch(i, false, 0, 0);
            s.paths().setRepath(i, true);
            // the short walk toward the goal comes first; the orders queued behind the boarding order resume after it,
            // as a building garrison's do (a full queue drops them)
            if (!s.orders().pushFront(i, OrderKind.MOVE, goalX, goalZ, 0, 0)) {
                s.orders().replace(i, OrderKind.MOVE, goalX, goalZ, 0, 0);
            }
            s.bus().publish(new OrderReceived(handle));
            any = true;
        }
        return any;
    }

    /**
     * Hull {@code carrier} is gone (sunk, or deleted) with units aboard: each dies with it, as a unit does in battle
     * ({@link UnitDied}, the loss counted, its loot to {@code killer}'s faction), so population, kills and score are
     * right. {@code attacker} is the last hull-hitting handle, or {@code Handle.NONE}; {@code lost} is false for a deletion, which counts and tells nothing, as {@code DeleteUnitsRule} does for its own.
     */
    public static void sink(MatchState s, int carrier, int attacker, int killer, boolean lost) {
        for (int handle : s.garrison().occupants(carrier)) {
            if (!s.entities().isAlive(handle)) {
                continue;
            }
            int hull = Handle.index(carrier);
            int i = Handle.index(handle);
            s.motion()
                    .set(
                            i,
                            s.motion().x(hull),
                            s.motion().y(hull),
                            s.motion().z(hull),
                            s.motion().yaw(i));
            FactionSlot faction = new FactionSlot(s.identity().faction(i));
            s.outputs().add(new UnitDied(handle, faction, attacker));
            if (lost) {
                if (faction.value() < s.config().factions()) {
                    s.matchStats().unitLost(faction.value());
                }
                s.outputs().add(new Notice(faction, NoticeKind.UNIT_LOST, handle, "died"));
            }
            Loot.unit(s, killer, handle);
            s.removeUnit(handle);
        }
    }

    /** Refuses a saved row naming hull {@code carrier} unless it is a live hull of the unit's own faction with room. */
    public static void checkRestored(MatchState s, int unit, int carrier, String what) {
        if (!s.entities().isAlive(carrier) || !isCarrier(s, carrier)) {
            throw new IllegalArgumentException(
                    what + " names unit " + Handle.toString(carrier) + ", which is no live transport");
        }
        if (s.identity().faction(Handle.index(carrier)) != s.identity().faction(Handle.index(unit))) {
            throw new IllegalArgumentException(what + " is aboard another faction's transport");
        }
        if (!admits(s, Handle.index(unit), carrier)) {
            throw new IllegalArgumentException(what + " is a unit its transport does not admit");
        }
        if (s.garrison().inside(Handle.index(carrier))) {
            throw new IllegalArgumentException(what + " is aboard a transport that is itself inside another holder");
        }
        if (full(s, carrier)) {
            throw new IllegalArgumentException(what + " exceeds the transport's capacity");
        }
    }
}
