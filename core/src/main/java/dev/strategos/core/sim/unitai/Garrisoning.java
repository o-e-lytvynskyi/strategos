package dev.strategos.core.sim.unitai;

import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.Arrived;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.OrderFinished;
import dev.strategos.core.sim.OrderReceived;
import dev.strategos.core.sim.PlaceMoved;
import dev.strategos.core.sim.Stuck;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.Placing;
import dev.strategos.core.sim.garrison.Garrisons;
import dev.strategos.core.sim.naval.Carriers;
import dev.strategos.core.sim.unitai.Hfsm.Context;
import dev.strategos.core.sim.victory.Relics;

/**
 * What the GARRISON states do (BLD-16): walk to the order's building's door; once within reach of it and with room,
 * go in. The order is then done and the unit rests in GARRISONED with the orders behind it kept; they resume when it
 * comes out ({@link Garrisons#release}). A building that is gone, unfinished, another faction's or full ends the order
 * as failed. A target that is a unit is a transport (UNIT-08): the unit walks to the land cell the order holds and boards
 * once the hull lies within reach of it, waiting for a hull still on its way; a hull that is gone, full, another
 * faction's, or idle and not there fails the order.
 */
final class Garrisoning {
    private Garrisoning() {}

    /** Entering the approach: the door, walked to; a building that cannot take the unit, or no door, fails the order. */
    static void approach(Context<MatchState> ctx) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        int building = s.orders().target(i);
        if (!BuildingStore.isBuilding(building)) {
            boardApproach(ctx, building);
            return;
        }
        if (!Garrisons.admits(s, i, building) || Garrisons.full(s, building)) {
            UnitAi.finishOrder(ctx, true);
            return;
        }
        int[] door = Garrisons.door(s, building);
        if (door == null) {
            UnitAi.finishOrder(ctx, true); // walled in
            return;
        }
        s.orders().setPlace(i, door[0] + 0.5, door[1] + 0.5);
        if (near(s, i)) {
            enter(ctx);
        } else {
            s.bus().publish(new PlaceMoved(ctx.handle()));
        }
    }

    /** The approach's think: a building lost or full on the way fails the order; within reach of the door, in. */
    static void keepApproaching(Context<MatchState> ctx) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        int building = s.orders().target(i);
        if (!BuildingStore.isBuilding(building)) {
            boardKeep(ctx, building);
        } else if (!Garrisons.admits(s, i, building)) {
            UnitAi.finishOrder(ctx, false);
        } else if (near(s, i)) {
            enter(ctx);
        }
    }

    /** Arrived: in if within reach of the door, else walk on (a crowd may have stopped the unit short). */
    static void arrived(Context<MatchState> ctx, Arrived m) {
        int target = ctx.host().orders().target(ctx.unit());
        if (!BuildingStore.isBuilding(target)) {
            boardKeep(ctx, target); // at its landing cell: aboard if the hull is here, else it waits for it
        } else if (near(ctx.host(), ctx.unit())) {
            enter(ctx);
        } else {
            ctx.host().bus().publish(new PlaceMoved(ctx.handle()));
        }
    }

    /** Goes in: the unit joins the occupants, its order is done, and it rests with the others behind it kept. */
    private static void enter(Context<MatchState> ctx) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        int building = s.orders().target(i);
        boolean hull = !BuildingStore.isBuilding(building);
        if (hull ? Carriers.full(s, building) : Garrisons.full(s, building)) {
            UnitAi.finishOrder(ctx, true); // the last place went to another
            return;
        }
        s.garrison().add(i, ctx.handle(), building, !hull && s.orders().slot(i) == Garrisons.BELL_SLOT);
        if (!hull && !s.play().relics().empty()) {
            Relics.onGarrisoned(s, ctx.handle(), building); // a carried relic stays in a building of its own
        }
        s.releaseClaim(i, ctx.handle());
        s.paths().clear(i);
        s.motion().setVelocity(i, 0, 0);
        s.motion().setLatch(i, false, 0, 0);
        s.orders().pop(i);
        s.bus().publish(new OrderFinished(ctx.handle(), false));
        ctx.go(UnitAi.GARRISONED);
    }

    /** Boarding's approach: the land cell the order holds, walked to; a hull that cannot take the unit fails the order. */
    private static void boardApproach(Context<MatchState> ctx, int hull) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        if (!Carriers.admits(s, i, hull) || Carriers.full(s, hull)) {
            UnitAi.finishOrder(ctx, true);
        } else if (near(s, i, hull)) {
            enter(ctx);
        } else {
            s.bus().publish(new PlaceMoved(ctx.handle()));
        }
    }

    /**
     * Boarding's think: aboard once the hull lies at the landing and the unit is by it; a hull gone, full or no longer
     * admitting the unit fails the order, and so does one that lies idle away from the landing, which will not come.
     */
    private static void boardKeep(Context<MatchState> ctx, int hull) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        if (!Carriers.admits(s, i, hull)) {
            UnitAi.finishOrder(ctx, false);
        } else if (near(s, i, hull)) {
            enter(ctx);
        } else if (s.orders().size(Handle.index(hull)) == 0
                && !Carriers.atLanding(
                        s, hull, s.orders().targetX(i), s.orders().targetZ(i))) {
            UnitAi.finishOrder(ctx, true); // the hull sails nowhere: it is not coming to this shore
        }
    }

    private static boolean near(MatchState s, int i, int hull) {
        return Carriers.near(s, i, hull, s.orders().targetX(i), s.orders().targetZ(i));
    }

    /**
     * The stuck ladder's last rung for a unit on its way to a landing cell or a building: a unit waiting for its hull in
     * a crowd round the landing cell is not given up on while the hull is still coming; any other fails the order.
     */
    static void stuck(Context<MatchState> ctx, Stuck m) {
        if (m.rung() != Stuck.GIVE_UP) {
            return;
        }
        MatchState s = ctx.host();
        int target = s.orders().target(ctx.unit());
        boolean waiting = !BuildingStore.isBuilding(target)
                && Carriers.admits(s, ctx.unit(), target)
                && (near(s, ctx.unit(), target) || s.orders().size(Handle.index(target)) > 0);
        if (!waiting) {
            UnitAi.finishOrder(ctx, true);
        }
    }

    /** GARRISONED hears an order: while inside it waits in the queue; once let out, the unit takes up its queue. */
    static void orderReceived(Context<MatchState> ctx, OrderReceived m) {
        MatchState s = ctx.host();
        int i = ctx.unit();
        if (s.garrison().inside(i)) {
            return;
        }
        if (s.orders().size(i) == 0) {
            ctx.go(UnitAi.IDLE);
        } else {
            UnitAi.startOrder(ctx);
        }
    }

    /** Within reach of the door's place on the plane and within a step of its floor, so not on a roof or in a pit. */
    private static boolean near(MatchState s, int i) {
        double tx = s.orders().targetX(i);
        double tz = s.orders().targetZ(i);
        if (DetMath.length(s.motion().x(i) - tx, s.motion().z(i) - tz) > Garrisons.REACH) {
            return false;
        }
        double floor =
                Placing.standFloor(s.surfacesFor(i), s.config().bounds(), (int) Math.floor(tx), (int) Math.floor(tz));
        return Double.isNaN(floor) || Math.abs(s.motion().y(i) - floor) <= Garrisons.RISE;
    }
}
