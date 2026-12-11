package dev.strategos.core.sim.formation;

import dev.strategos.core.protocol.FormationShape;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.MatchState;
import org.jspecify.annotations.Nullable;

/** Forming a formation (ORD-06): the part of the {@code FormationMove} command that is not about orders. */
public final class Formations {
    private Formations() {}

    /** The unit index, of {@code handles}, whose mobility is the most confined (the highest code; the lowest index on a tie). */
    static int confined(MatchState s, int[] handles) {
        int confined = Handle.index(handles[0]);
        for (int handle : handles) {
            int i = Handle.index(handle);
            if (s.mobility(i).code() > s.mobility(confined).code()
                    || (s.mobility(i).code() == s.mobility(confined).code() && i < confined)) {
                confined = i;
            }
        }
        return confined;
    }

    /**
     * A formation of {@code shape} for the units {@code handles} (live, and at least one), marching to ({@code targetX},
     * {@code targetZ}) along one route, searched from the unit nearest the group's centroid on the grid of its most
     * confined member; each unit has its place, chosen by where it stands. Null when there is no route. The caller gives
     * the units their orders: {@link dev.strategos.core.sim.order.OrderKind#FORMATION}, the formation's id as the target
     * and the place's number as the slot.
     */
    public static @Nullable FormationController form(
            MatchState s, FormationShape shape, int[] handles, double targetX, double targetZ) {
        double cx = 0;
        double cz = 0;
        for (int handle : handles) {
            cx += s.motion().x(Handle.index(handle));
            cz += s.motion().z(Handle.index(handle));
        }
        cx /= handles.length;
        cz /= handles.length;
        int guide = Handle.index(handles[0]);
        double nearest = Double.MAX_VALUE;
        for (int handle : handles) {
            int i = Handle.index(handle);
            double dx = s.motion().x(i) - cx;
            double dz = s.motion().z(i) - cz;
            double d = dx * dx + dz * dz;
            if (d < nearest || (d == nearest && i < guide)) {
                nearest = d;
                guide = i;
            }
        }
        int confined = confined(s, handles);
        FormationStore store = s.play().formations();
        FormationRoute.Plan plan = FormationRoute.plan(s, guide, confined, targetX, targetZ, store.scratch());
        if (plan == null) {
            return null;
        }
        double[] route = FormationRoute.join(cx, cz, plan.points());
        FormationController c = store.create(s.newGroup(), shape, route, plan.more(), targetX, targetZ);
        FormationLayout.assign(c, s, handles);
        if (plan.stretch() != null) {
            c.setRoute(FormationRoute.trim(route, crossingMargin(c)), true); // it crosses from there (FormationSystem)
        }
        return c;
    }

    /**
     * How far short of the entry of a stretch across summary pages the formation stops and crosses, in blocks: its
     * farthest place and its look-ahead, widened by one slot for a flank formation's refused wings so no place of a
     * member lies on a page the core does not hold.
     */
    static double crossingMargin(FormationController c) {
        double margin = c.reach() + FormationController.LOOK + 2;
        return c.shape() == FormationShape.FLANK ? margin + c.slotSpacing() : margin;
    }

    /**
     * Unit {@code i}, a formation's member, left abstract travel (CORE-09): the formation's route ended at the stretch's
     * entry and its members took the stretch together. The first to land moves the formation's anchor to where it stands
     * and plans the march on from there; the others, landing a moment later, find the formation walking and catch up
     * to their places. A formation that does not stand holding did not cross, and is left alone.
     */
    public static void landed(MatchState s, int i) {
        FormationController c = s.play().formations().byId(s.orders().target(i));
        if (c == null || !c.holding()) {
            return;
        }
        int confined = confined(s, c.membersCopy());
        FormationRoute.Plan plan = FormationRoute.plan(
                s, i, confined, c.goalX(), c.goalZ(), s.play().formations().scratch());
        if (plan == null) {
            return;
        }
        double[] route = FormationRoute.join(s.motion().x(i), s.motion().z(i), plan.points());
        if (plan.stretch() != null) {
            route = FormationRoute.trim(route, crossingMargin(c));
        }
        c.setRoute(route, plan.more());
        c.setHolding(false);
    }
}
