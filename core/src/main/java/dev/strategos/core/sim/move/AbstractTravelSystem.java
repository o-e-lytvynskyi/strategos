package dev.strategos.core.sim.move;

import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.EntityStore;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.MatchSystem;
import dev.strategos.core.sim.MotionStore;
import dev.strategos.core.sim.OrderReceived;
import dev.strategos.core.sim.Phase;
import dev.strategos.core.sim.PlaceMoved;
import dev.strategos.core.sim.Stagger;
import dev.strategos.core.sim.StopOrdered;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.formation.FormationController;
import dev.strategos.core.sim.formation.Formations;
import dev.strategos.core.sim.nav.AbstractTravel;
import dev.strategos.core.sim.nav.CoarseStretch;
import dev.strategos.core.sim.nav.PathStore;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.spatial.UnitFilter;
import dev.strategos.core.sim.unitai.ActivityTier;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Abstract travel (CORE-09, M13 §2.6): a unit whose path ended in a {@link CoarseStretch} walks the resident prefix as
 * any unit does ({@link MotionSystem}), and once it has, enters the stretch, where it is {@link ActivityTier#ABSTRACT}:
 * no avoidance, no target scan, no gathering, not in the spatial index, so nobody finds it or stands in its way.
 *
 * <p>It moves along the stretch at its walk speed: leg {@code k} takes {@code legCost(k) / walkSpeed} ticks, the leg
 * costs being the cost units of grid A* (one block of level ground costs 1, so an abstract march over level ground takes
 * what a walk takes, and over slow ground or shallows a little less than it would). Every {@value #PERIOD} ticks, at the
 * unit's own offset ({@link Stagger}), it advances by what the ticks since its last update allow, in one step, and its
 * position is the interpolation along the leg between the portals' floors (the stretch's absolute floors give Y), at its
 * lateral offset from the entry point, so a group keeps roughly its shape. The vision system stamps it where it stands,
 * as every unit.
 *
 * <p>Leaving abstraction ("materialise"): at a portal on a page the core holds again, or, when pages came back under it,
 * wherever its position lies on one, the unit snaps to the nearest standable surface of the component of its leg on
 * that page ({@link #snap}), its motion state is as of a fresh walk, and it asks for a path to its order's target from
 * there. A unit that reaches the stretch's last portal on a page not held waits there, and the core emits {@code
 * PageWanted} for it (FollowRanking). An enemy within the unit's vision wants the page it is on, once per sighting: abstract units
 * never fight.
 *
 * <p>Registered in {@code UNIT_AI} before the unit machines think and before the path requests ask: both skip an
 * abstract unit, and a unit that materialises asks for its path in the same tick. The pages a travelling or waiting unit
 * needs are not wanted here: {@link FollowRanking} ranks the groups each tick and wants the next page of the first
 * {@code followTickets} of them (M13 section 2.6). Only a sighting wants a page directly. A formation's members take
 * the stretch together ({@link #begin}) at the formation's speed, and the first to materialise moves its anchor.
 */
public final class AbstractTravelSystem implements MatchSystem {
    /** Ticks between a unit's updates: the ABSTRACT tier's period (04 §6.5). */
    static final int PERIOD = ActivityTier.ABSTRACT.period();

    /** Failed landings after which a unit lands on its portal's own node. */
    static final int PATIENCE = 3;

    /** How far from the stretch's entry point a unit that finished its prefix may stand and still enter, in blocks. */
    static final double ENTRY_REACH = 10;

    /** The farthest a unit's lateral offset from the entry point is kept, in blocks. */
    static final double MAX_OFFSET = 6;

    private static final byte STANDING = 0;

    private final @Nullable UnitFilter[] filters = new UnitFilter[32];

    public AbstractTravelSystem(MatchState state) {
        state.bus().subscribe(OrderReceived.class, m -> redirect(state, m.handle()));
        state.bus().subscribe(StopOrdered.class, m -> redirect(state, m.handle()));
        state.bus().subscribe(PlaceMoved.class, m -> redirect(state, m.handle()));
    }

    /** A pending stretch is of a path that no longer is the unit's; an active unit leaves it where it stands. */
    private static void redirect(MatchState state, int handle) {
        AbstractTravel travel = state.abstractTravel();
        int i = Handle.index(handle);
        if (travel.active(i)) {
            travel.setRedirect(i, true);
        } else {
            travel.unpend(i);
        }
    }

    @Override
    public Phase phase() {
        return Phase.UNIT_AI;
    }

    @Override
    public void run(MatchState s) {
        AbstractTravel travel = s.abstractTravel();
        if (travel.empty()) {
            return;
        }
        EntityStore entities = s.entities();
        int highWater = entities.highWater();
        for (int i = 0; i < highWater; i++) {
            if (!travel.has(i)) {
                continue;
            }
            if (!entities.aliveAt(i) || entities.handleAt(i) != travel.owner(i)) {
                travel.clear(i); // dead, or its slot reused
            } else if (travel.active(i)) {
                if (Stagger.selects(s.tick(), i, PERIOD)) {
                    update(s, i);
                }
            } else {
                enter(s, i);
            }
        }
    }

    /** A unit with a pending stretch that finished the route before it enters; one that lost its order or is off drops it. */
    private static void enter(MatchState s, int i) {
        AbstractTravel travel = s.abstractTravel();
        PathStore paths = s.paths();
        if (s.ai().state(i) != UnitState.WALKING || s.orders().kind(i) == OrderKind.NONE) {
            travel.clear(i);
            return;
        }
        PathStore.Waypoints route = paths.path(i);
        if (paths.cursor(i) < route.count()) {
            return; // still on the resident prefix
        }
        CoarseStretch stretch = travel.stretchOf(i);
        CoarseStretch.Point entry = stretch.points().getFirst();
        MotionStore motion = s.motion();
        double ox = motion.x(i) - entry.x();
        double oz = motion.z(i) - entry.z();
        double length = DetMath.length(ox, oz);
        if (length > ENTRY_REACH) {
            travel.clear(i); // the prefix ended short of the entry (a long route's cap): the request pass asks again
            return;
        }
        if (length > MAX_OFFSET) {
            ox *= MAX_OFFSET / length;
            oz *= MAX_OFFSET / length;
        }
        travel.enter(i, s.tick(), ox, oz);
        paths.clear(i); // a result still in flight for the old route is dropped as superseded
        motion.setVelocity(i, 0, 0);
    }

    private void update(MatchState s, int i) {
        AbstractTravel travel = s.abstractTravel();
        CoarseStretch stretch = travel.stretchOf(i);
        List<CoarseStretch.Point> points = stretch.points();
        int last = points.size() - 1;
        SurfaceGrid grid = s.surfacesFor(i);
        long tick = s.tick();
        int leg = travel.leg(i);
        double progress = travel.progress(i);
        if (travel.redirect(i)) { // a new order or a stop: it leaves the stretch where it stands, once the page is held
            MotionStore motion = s.motion();
            int px = columnPage(motion.x(i));
            int pz = columnPage(motion.z(i));
            if (grid.resident(px, pz)) {
                materialise(s, i, grid, leg, Math.min(leg + 1, last), motion.x(i), motion.z(i), false);
            } // else the ranking wants the page it stands on (FollowRanking)
            return;
        }
        if (travel.waiting(i)) {
            CoarseStretch.Point end = points.get(last);
            if (grid.resident(pageX(grid, end), pageZ(grid, end))) {
                materialise(s, i, grid, last, last, end.x(), end.z(), true);
            } // else the ranking wants its page (FollowRanking)
            return;
        }
        double budget = (tick - travel.last(i)) * speed(s, i);
        while (budget > 0 && leg < last) {
            double rest = stretch.legCost(leg) - progress;
            if (budget >= rest) {
                budget -= rest;
                leg++;
                progress = 0;
                CoarseStretch.Point at = points.get(leg);
                if (grid.resident(pageX(grid, at), pageZ(grid, at))) {
                    materialise(s, i, grid, leg, leg, at.x(), at.z(), true);
                    return;
                }
            } else {
                progress += budget;
                budget = 0;
            }
        }
        travel.moved(i, leg, progress, tick);
        double t = leg >= last ? 0 : fraction(stretch, leg, progress);
        int to = Math.min(leg + 1, last);
        CoarseStretch.Point a = points.get(leg);
        CoarseStretch.Point b = points.get(to);
        double bx = a.x() + (b.x() - a.x()) * t;
        double bz = a.z() + (b.z() - a.z()) * t;
        double floor = a.absFloor() + (b.absFloor() - a.absFloor()) * t;
        double y = s.config().bounds().minY() + floor / 16.0;
        if (leg >= 1 && grid.resident(columnPage(bx), columnPage(bz))) {
            materialise(s, i, grid, leg, to, bx, bz, true); // the page it is on came back while it crossed it
            return;
        }
        place(s, i, bx + travel.offsetX(i), y, bz + travel.offsetZ(i), b.x() - a.x(), b.z() - a.z());
        if (leg >= last) {
            travel.setWaiting(i, true); // the ranking wants its page (FollowRanking)
        } else if (leg >= 1) {
            sighting(s, i, grid, bx, bz);
        }
    }

    /** The speed a unit travels at: its walk speed, a formation member's formation's (its slowest member's). */
    private static double speed(MatchState s, int i) {
        if (s.orders().kind(i) == OrderKind.FORMATION) {
            FormationController c = s.play().formations().byId(s.orders().target(i));
            if (c != null && c.speed() > 0) {
                return c.speed();
            }
        }
        return s.stats().walkSpeed(i);
    }

    /**
     * Puts unit {@code i}, standing near the entry of {@code stretch}, on it at once: a formation's members take the
     * stretch together (M13 section 2.6). Its offset from the entry is its own, not capped as a lone unit's is, so that
     * it starts exactly where it stands and the formation keeps its shape; the formation stops a margin short of the
     * entry, which bounds the offset.
     */
    public static void begin(MatchState s, int i, CoarseStretch stretch) {
        AbstractTravel travel = s.abstractTravel();
        if (travel.active(i)) {
            return; // it is on a stretch already
        }
        MotionStore motion = s.motion();
        CoarseStretch.Point entry = stretch.points().getFirst();
        travel.pend(i, s.entities().handleAt(i), stretch);
        travel.enter(i, s.tick(), motion.x(i) - entry.x(), motion.z(i) - entry.z());
        s.paths().clear(i);
        motion.setVelocity(i, 0, 0);
    }

    /** One filter per faction, made again only when the faction's enemies change. */
    private UnitFilter enemies(MatchState s, int faction) {
        int mask = s.diplomacy().enemyMask(faction);
        UnitFilter f = filters[faction];
        if (f == null || f.factions() != mask) {
            f = new UnitFilter(mask, 0);
            filters[faction] = f;
        }
        return f;
    }

    /** An enemy within sight of an abstract unit makes the core want the page it is on, once per sighting. */
    private void sighting(MatchState s, int i, SurfaceGrid grid, double bx, double bz) {
        AbstractTravel travel = s.abstractTravel();
        double x = s.motion().x(i);
        double z = s.motion().z(i);
        boolean seen = s.spatial()
                        .nearest(
                                x,
                                z,
                                s.stats().vision(i),
                                enemies(s, s.identity().faction(i)))
                >= 0;
        if (seen && !travel.alerted(i)) {
            s.wantPage(columnPage(bz) * grid.pagesX() + columnPage(bx));
        }
        travel.setAlerted(i, seen);
    }

    private static double fraction(CoarseStretch stretch, int leg, double progress) {
        double cost = stretch.legCost(leg);
        return cost <= 0 ? 1 : Math.min(1, progress / cost);
    }

    private static void place(MatchState s, int i, double x, double y, double z, double dx, double dz) {
        MotionStore motion = s.motion();
        float yaw = dx == 0 && dz == 0 ? motion.yaw(i) : DetMath.yawDegrees(dx, dz);
        motion.set(i, x, y, z, yaw);
        s.frame().add(s.entities().handleAt(i), x, y, z, yaw, STANDING);
    }

    /**
     * The unit leaves the stretch on the page of ({@code bx}, {@code bz}), standing on the surface {@link #snap} finds
     * there, of the component the stretch's points {@code from} and {@code to} lie in; it walks on to its target.
     */
    private static void materialise(
            MatchState s, int i, SurfaceGrid grid, int from, int to, double bx, double bz, boolean useOffset) {
        AbstractTravel travel = s.abstractTravel();
        MotionStore motion = s.motion();
        CoarseStretch stretch = travel.stretchOf(i);
        double tx = bx + (useOffset ? travel.offsetX(i) : 0);
        double tz = bz + (useOffset ? travel.offsetZ(i) : 0);
        int px = columnPage(bx);
        int pz = columnPage(bz);
        int toNode = stretch.points().get(to).node();
        int fromNode = stretch.points().get(from).node();
        int component = component(grid, toNode, px, pz);
        int portal = component >= 0 ? toNode : -1;
        if (component < 0) {
            component = component(grid, fromNode, px, pz);
            portal = component >= 0 ? fromNode : -1;
        }
        int node = component < 0 ? -1 : snap(s, grid, px, pz, tx, tz, motion.y(i), component);
        if (node < 0) {
            if (travel.failedLanding(i) < PATIENCE) {
                return; // it stays abstract, and tries again at its next update
            }
            s.wantPage(pz * grid.pagesX() + px);
            if (portal < 0) {
                return; // no node of the leg's component stands on this page: never another component's surface
            }
            node = portal; // the portal's own node
            tx = grid.nodeX(node) + 0.5;
            tz = grid.nodeZ(node) + 0.5;
        }
        int x = grid.nodeX(node);
        int z = grid.nodeZ(node);
        int floor = grid.absFloor(node);
        boolean inside = Math.floor(tx) == x && Math.floor(tz) == z;
        double nx = inside ? tx : x + 0.5;
        double nz = inside ? tz : z + 0.5;
        double ny = s.config().bounds().minY() + floor / 16.0;
        motion.set(i, nx, ny, nz, motion.yaw(i));
        motion.setFloor(i, floor);
        motion.setRising(i, false);
        motion.setVelocity(i, 0, 0);
        motion.setDetour(i, 0, 0, 0);
        motion.setGhostTicks(i, 0);
        motion.setNet(i, 0, 0, 0);
        motion.setSettle(i, 0);
        motion.setLatch(i, false, nx, nz);
        MotionMoves.passed(motion, i);
        travel.clear(i);
        s.frame().add(s.entities().handleAt(i), nx, ny, nz, motion.yaw(i), STANDING);
        int kind = s.orders().kind(i);
        if (kind == OrderKind.FORMATION) {
            Formations.landed(s, i); // its place is where the formation stands: it moves its anchor here, once
        } else if (s.ai().state(i) == UnitState.WALKING && kind != OrderKind.NONE) {
            s.paths().want(i); // the request pass of this tick asks for the path of the order it holds now
        }
    }

    /** The component of {@code node} if it lies on page ({@code px}, {@code pz}), resident, and still stands; else -1. */
    private static int component(SurfaceGrid grid, int node, int px, int pz) {
        int x = grid.nodeX(node);
        int z = grid.nodeZ(node);
        if ((x >> 4) != px || (z >> 4) != pz || !grid.resident(px, pz)) {
            return -1;
        }
        int layer = SurfaceGrid.nodeLayer(node);
        if (layer >= grid.count(x, z) || !Surface.passable(grid.surface(x, z, layer))) {
            return -1;
        }
        return grid.component(node);
    }

    /**
     * The standable surface of page ({@code px}, {@code pz}) nearest ({@code tx}, {@code tz}, {@code y}) in {@code
     * component} (any, when -1), as a grid node, or -1: the nearest column centre, then the nearest floor, the first in
     * column order (rows of Z, then X, then layer) on a tie.
     */
    static int snap(MatchState s, SurfaceGrid grid, int px, int pz, double tx, double tz, double y, int component) {
        int minY = s.config().bounds().minY();
        int best = -1;
        double bestD2 = Double.POSITIVE_INFINITY;
        double bestDy = Double.POSITIVE_INFINITY;
        for (int cz = pz * 16; cz < pz * 16 + 16; cz++) {
            for (int cx = px * 16; cx < px * 16 + 16; cx++) {
                int count = grid.count(cx, cz);
                for (int layer = 0; layer < count; layer++) {
                    if (!Surface.passable(grid.surface(cx, cz, layer))) {
                        continue;
                    }
                    int node = grid.node(cx, cz, layer);
                    if (component >= 0 && grid.component(node) != component) {
                        continue;
                    }
                    double dx = cx + 0.5 - tx;
                    double dz = cz + 0.5 - tz;
                    double d2 = dx * dx + dz * dz;
                    double dy = Math.abs(minY + grid.absFloor(cx, cz, layer) / 16.0 - y);
                    if (d2 < bestD2 || (d2 == bestD2 && dy < bestDy)) {
                        best = node;
                        bestD2 = d2;
                        bestDy = dy;
                    }
                }
            }
        }
        return best;
    }

    private static int pageX(SurfaceGrid grid, CoarseStretch.Point p) {
        return grid.nodeX(p.node()) >> 4;
    }

    private static int pageZ(SurfaceGrid grid, CoarseStretch.Point p) {
        return grid.nodeZ(p.node()) >> 4;
    }

    private static int columnPage(double v) {
        return (int) Math.floor(v) >> 4;
    }
}
