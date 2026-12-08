package dev.strategos.core.sim.nav;

import dev.strategos.core.port.JobExecutor;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.Arrived;
import dev.strategos.core.sim.EntityStore;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.MotionStore;
import dev.strategos.core.sim.Notice;
import dev.strategos.core.sim.PathInvalidated;
import dev.strategos.core.sim.Stuck;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.order.OrderQueues;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Request bookkeeping and admission for {@link PathService}: per-tick move/repath/group requests and W-bounded job
 * submission in id order.
 */
final class PathRequests {
    private static final double SETTLED_WITHIN = 1.5;

    /** How near its place a member of a formation counts as on it, in blocks: nearer than a block, or it is walked to. */
    private static final double FORMATION_SETTLED_WITHIN = 0.5;

    /** How near its place a mover on its own, not of a group order, arrives (MotionSystem's latch). */
    private static final double ARRIVED_ALONE = 1.0;

    private static final long SETTLED_AFTER = 8;

    private final PathService service;
    private final JobExecutor jobs;
    private final MatchRules rules;
    private final double shortMoveSquared;
    private final PathService.Counters counters;

    PathRequests(
            PathService service,
            JobExecutor jobs,
            MatchRules rules,
            double shortMoveSquared,
            PathService.Counters counters) {
        this.service = service;
        this.jobs = jobs;
        this.rules = rules;
        this.shortMoveSquared = shortMoveSquared;
        this.counters = counters;
    }

    void request(MatchState s) {
        EntityStore entities = s.entities();
        PathStore paths = s.paths();
        OrderQueues orders = s.orders();
        long tick = s.tick();
        boolean changed = s.changedPageCount() > 0;
        int highWater = entities.highWater();
        Map<Long, IntList> groups = grouped(s);
        for (int i = 0; i < highWater; i++) {
            if (!entities.aliveAt(i)) {
                continue;
            }
            boolean wanted = paths.takeWanted(i);
            if (s.abstractTravel().active(i)) {
                continue; // CORE-09: it asks for a path of its own where it leaves the stretch
            }
            if (s.ai().state(i) != UnitState.WALKING || orders.kind(i) == OrderKind.NONE) {
                continue;
            }
            if (wanted) {
                IntList group = groups.get(groupKey(s, i));
                if (group == null || !group.contains(i)) {
                    request(s, i, false);
                }
                continue;
            }
            if (paths.request(i) == 0 && paths.status(i) == PathStatus.BUSY) {
                if (tick - paths.lastRequest(i) >= rules.busyRetry()) {
                    request(s, i, true); // the queue was full: ask again
                }
                continue;
            }
            if (paths.request(i) == 0) {
                PathStore.Waypoints w = paths.path(i);
                int cursor = paths.cursor(i);
                if (cursor >= w.count() && paths.status(i) != PathStatus.NO_PATH && settled(s, i, tick)) {
                    failSettled(s, i);
                    continue;
                }
                if ((w.truncated() && cursor >= PathService.REASK_AT)
                        || (cursor >= w.count() && paths.status(i) != PathStatus.NO_PATH)) {
                    request(s, i, true);
                    continue;
                }
            }
            if (changed && !paths.repath(i) && PathRoutes.crosses(s, i)) {
                s.bus().publish(new PathInvalidated(entities.handleAt(i))); // the unit's machine marks it to ask again
            }
            long last = paths.lastRequest(i);
            if (paths.repath(i) && (last == PathStore.NEVER || tick - last >= PathService.REPATH_EVERY)) {
                request(s, i, true);
            }
        }
        for (Map.Entry<Long, IntList> group : groups.entrySet()) {
            groupRequest(s, orders.group(group.getValue().getInt(0)), group.getValue());
        }
    }

    /**
     * QA-12: a unit that stands within {@value #SETTLED_WITHIN} blocks of its place, its path spent, and asked for one a
     * moment ago, is not helped by another: the place is taken (the path to it was empty, the unit is as near as it
     * gets), and asking again, every few ticks, never ended.
     */
    private static boolean settled(MatchState s, int i, long tick) {
        long last = s.paths().lastRequest(i);
        if (s.orders().kind(i)
                == OrderKind.FORMATION) { // ORD-06: a member is settled only on its place, or it asks again
            return last != PathStore.NEVER
                    && tick - last <= SETTLED_AFTER
                    && DetMath.length(
                                    s.motion().x(i) - s.orders().targetX(i),
                                    s.motion().z(i) - s.orders().targetZ(i))
                            <= FORMATION_SETTLED_WITHIN;
        }
        return s.orders().kind(i) != OrderKind.BURN // a burner within reach of its place burns (Burning)
                && last != PathStore.NEVER
                && tick - last <= SETTLED_AFTER
                && ((s.paths().path(i).count() == 0 && chasing(s, i)) // no waypoint at all: no way nearer, near or far
                        || DetMath.length(
                                        s.motion().x(i) - s.orders().targetX(i),
                                        s.motion().z(i) - s.orders().targetZ(i))
                                <= SETTLED_WITHIN);
    }

    /** A chase (an attack the player ordered, or one the unit took up): its place is a moving target's. */
    private static boolean chasing(MatchState s, int i) {
        int kind = s.orders().kind(i);
        return kind == OrderKind.ENGAGE || kind == OrderKind.ATTACK;
    }

    /**
     * Its order fails once, as the stuck ladder's last rung fails one; a move that has come within reach of its place
     * (1.5 blocks for a member of a group order, 1.0 for one alone) has not failed: it has arrived, where it stands, and is counted for no one (QA-12: a unit standing on its place,
     * its place taken, was counted a given-up order).
     */
    private static void failSettled(MatchState s, int i) {
        int handle = s.entities().handleAt(i);
        MotionStore motion = s.motion();
        int kind = s.orders().kind(i);
        if ((kind == OrderKind.MOVE || kind == OrderKind.FORMATION) // a member of a formation stands on its place
                && DetMath.length(
                                motion.x(i) - s.orders().targetX(i),
                                motion.z(i) - s.orders().targetZ(i))
                        <= (s.orders().group(i) != 0 ? SETTLED_WITHIN : ARRIVED_ALONE)) {
            motion.setLatch(i, true, motion.x(i), motion.z(i));
            motion.setVelocity(i, 0, 0);
            motion.setDetour(i, 0, 0, 0);
            motion.setGhostTicks(i, 0);
            s.bus().publish(new Arrived(handle));
            s.paths().decided(i, s.tick());
            return;
        }
        s.scratch().countRung(Stuck.GIVE_UP);
        s.outputs()
                .add(new Notice(
                        new FactionSlot(s.identity().faction(i)),
                        NoticeKind.STUCK,
                        handle,
                        "no way nearer its place; the order failed"));
        s.bus().publish(new Stuck(handle, Stuck.GIVE_UP));
        s.paths().decided(i, s.tick()); // not asked for again at once
    }

    /**
     * The groups that ask for one path this tick (PATH-09): of the units given a move order this tick, those of one
     * group order whose own target lies beyond {@code shortMove}, when they are {@code groupMin} or more; by group id,
     * each with its members in index order.
     */
    private Map<Long, IntList> grouped(MatchState s) {
        Map<Long, IntList> groups = new TreeMap<>();
        if (s.surfaces().version() == 0) {
            return groups;
        }
        OrderQueues orders = s.orders();
        MotionStore motion = s.motion();
        for (int i = 0; i < s.entities().highWater(); i++) {
            if (!s.entities().aliveAt(i)
                    || !s.paths().wanted(i)
                    || orders.group(i) == 0
                    || s.ai().state(i) != UnitState.WALKING
                    || (orders.kind(i) != OrderKind.MOVE && orders.kind(i) != OrderKind.ATTACK_MOVE)) {
                continue;
            }
            double dx = orders.targetX(i) - motion.x(i);
            double dz = orders.targetZ(i) - motion.z(i);
            if (dx * dx + dz * dz > shortMoveSquared) {
                groups.computeIfAbsent(groupKey(s, i), g -> new IntArrayList()).add(i);
            }
        }
        groups.values().removeIf(members -> members.size() < rules.groupMin());
        return groups;
    }

    /** A mixed selection shares paths only among members with the same clearance. */
    private static long groupKey(MatchState s, int i) {
        return ((long) s.orders().group(i) << 1) | s.mobility(i).code();
    }

    /** One request for a group's members: they drop their paths and wait for its id, as one in the queue. */
    private void groupRequest(MatchState s, int group, IntList members) {
        SurfaceGrid grid = s.surfacesFor(members.getInt(0));
        if (grid.version() != 0) {
            IntList resident = null;
            for (int k = 0; k < members.size(); k++) {
                int m = members.getInt(k);
                int gpx = PathService.clampColumn(s.orders().targetX(m), grid.sizeX()) >> 4;
                int gpz = PathService.clampColumn(s.orders().targetZ(m), grid.sizeZ()) >> 4;
                if (PathService.goalBlocked(grid, gpx, gpz)) {
                    if (resident == null) {
                        resident = new IntArrayList(members.size());
                        for (int j = 0; j < k; j++) {
                            resident.add(members.getInt(j));
                        }
                    }
                    counters.requests++;
                    service.decide(s, m, PathStore.Waypoints.NONE, PathStatus.NO_PATH);
                    s.wantPage(gpz * grid.pagesX() + gpx);
                } else if (resident != null) {
                    resident.add(m);
                }
            }
            if (resident != null) {
                if (resident.isEmpty()) {
                    return;
                }
                if (resident.size() < rules.groupMin()) {
                    for (int k = 0; k < resident.size(); k++) {
                        request(s, resident.getInt(k), false);
                    }
                    return;
                }
                members = resident;
            }
        }
        PathStore paths = s.paths();
        counters.requests++;
        for (int k = 0; k < members.size(); k++) {
            paths.follow(members.getInt(k), PathStore.Waypoints.NONE, PathStatus.OK);
        }
        if (paths.outstanding() >= rules.maxOutstanding()) {
            for (int k = 0; k < members.size(); k++) {
                service.busy(s, members.getInt(k));
            }
            return;
        }
        counters.groupRequests++;
        int id = paths.nextRequestId();
        for (int k = 0; k < members.size(); k++) {
            paths.awaiting(members.getInt(k), id, s.tick());
        }
        paths.enqueue(new PathStore.Waiting(id, s.entities().handleAt(members.getInt(0)), group));
    }

    /**
     * Unit {@code i} asks for a path to its move target. {@code keepPath}: it follows its current path until the
     * result (a re-ask or a repath); a new order drops the old path at once.
     */
    private void request(MatchState s, int i, boolean keepPath) {
        PathStore paths = s.paths();
        MotionStore motion = s.motion();
        long tick = s.tick();
        double gx = s.orders().targetX(i);
        double gz = s.orders().targetZ(i);
        SurfaceGrid grid = s.surfacesFor(i);
        if (grid.version() == 0) {
            return; // no terrain yet: M0's straight line, and no path state, so such a match hashes as in M0
        }
        int gpx = PathService.clampColumn(gx, grid.sizeX()) >> 4;
        int gpz = PathService.clampColumn(gz, grid.sizeZ()) >> 4;
        if (PathService.goalBlocked(grid, gpx, gpz)) {
            counters.requests++;
            service.decide(s, i, PathStore.Waypoints.NONE, PathStatus.NO_PATH);
            s.wantPage(gpz * grid.pagesX() + gpx);
            return;
        }
        counters.requests++;
        double x = motion.x(i);
        double z = motion.z(i);
        int from = PathService.startNode(s, grid, x, motion.y(i), z);
        if (from < 0) {
            if (inAlliedGate(s, grid, i, x, z)) {
                if (!keepPath) {
                    paths.follow(i, PathStore.Waypoints.NONE, PathStatus.OK);
                }
                service.busy(s, i);
                return;
            }
            service.decide(s, i, PathStore.Waypoints.NONE, PathStatus.NO_PATH);
            return;
        }
        double dx = gx - x;
        double dz = gz - z;
        if (dx * dx + dz * dz <= shortMoveSquared) {
            int end = LineOfWalk.walk(grid, from, x, z, gx, gz);
            if (end >= 0) {
                int floor = grid.absFloor(end);
                service.decide(s, i, PathStore.Waypoints.of(gx, gz, floor), PathStatus.OK);
                return;
            }
        }
        if (!keepPath) {
            paths.follow(i, PathStore.Waypoints.NONE, PathStatus.OK);
        }
        if (paths.outstanding() >= rules.maxOutstanding()) {
            service.busy(s, i);
            return;
        }
        int id = paths.nextRequestId();
        paths.awaiting(i, id, tick);
        paths.enqueue(new PathStore.Waiting(id, s.entities().handleAt(i)));
    }

    /**
     * Admission: waiting requests in id order while the caps admitted this tick fit W, each a job over the grid as it is
     * now, from where its unit now stands.
     */
    void admit(MatchState s) {
        PathStore paths = s.paths();
        long spent = 0;
        PathStore.Waiting w;
        while ((w = paths.peekWaiting()) != null) {
            if (w.group() != 0) {
                IntList members = awaiting(s, w.id());
                if (members.size() == 0) {
                    paths.pollWaiting();
                    counters.superseded++;
                    continue;
                }
                int joins = Math.min(members.size(), maxJoins());
                long cost = rules.searchCap() + (long) joins * rules.joinCap();
                if (spent + cost > rules.admissionW()) {
                    return;
                }
                paths.pollWaiting();
                spent += cost;
                submitGroup(s, w, members, joins);
                continue;
            }
            int i = Handle.index(w.handle());
            if (!s.entities().isAlive(w.handle()) || paths.request(i) != w.id()) {
                paths.pollWaiting();
                counters.superseded++;
                continue;
            }
            if (spent + rules.searchCap() > rules.admissionW()) {
                return;
            }
            paths.pollWaiting();
            spent += rules.searchCap();
            submit(s, i, w);
        }
    }

    /** The joins one group's job may search: as many as fit W beside the group's own search. */
    private int maxJoins() {
        return Math.max(0, (rules.admissionW() - rules.searchCap()) / rules.joinCap());
    }

    /** The live units waiting for request {@code id}, in index order. */
    private static IntList awaiting(MatchState s, int id) {
        IntList members = new IntArrayList();
        for (int i = 0; i < s.entities().highWater(); i++) {
            if (s.entities().aliveAt(i) && s.paths().request(i) == id) {
                members.add(i);
            }
        }
        return members;
    }

    /**
     * A group's job: from the surface nearest its members' centroid (or the member nearest it, when the centroid stands
     * on none) to the place nearest the centroid of their places, each member from where it stands now; a member that
     * stands on no surface is answered {@code NO_PATH} at once.
     */
    private void submitGroup(MatchState s, PathStore.Waiting w, IntList members, int joins) {
        MotionStore motion = s.motion();
        OrderQueues orders = s.orders();
        SurfaceGrid grid = s.surfacesFor(members.getInt(0));
        List<GroupPaths.Member> standing = new ArrayList<>(members.size());
        double cx = 0;
        double cy = 0;
        double cz = 0;
        double px = 0;
        double pz = 0;
        for (int k = 0; k < members.size(); k++) {
            int i = members.getInt(k);
            int from = PathService.startNode(s, grid, motion.x(i), motion.y(i), motion.z(i));
            if (from < 0) {
                if (inAlliedGate(s, grid, i, motion.x(i), motion.z(i))) {
                    service.busy(s, i);
                } else {
                    service.decide(s, i, PathStore.Waypoints.NONE, PathStatus.NO_PATH);
                }
                continue;
            }
            standing.add(new GroupPaths.Member(
                    s.entities().handleAt(i), from, motion.x(i), motion.z(i), orders.targetX(i), orders.targetZ(i)));
            cx += motion.x(i);
            cy += motion.y(i);
            cz += motion.z(i);
            px += orders.targetX(i);
            pz += orders.targetZ(i);
        }
        if (standing.isEmpty()) {
            return;
        }
        int n = standing.size();
        cx /= n;
        cy /= n;
        cz /= n;
        px /= n;
        pz /= n;
        int from = PathService.startNode(s, grid, cx, cy, cz);
        double fromX = cx;
        double fromZ = cz;
        GroupPaths.Member goal = standing.get(0);
        GroupPaths.Member nearest = standing.get(0);
        for (GroupPaths.Member m : standing) {
            if (DetMath.length(m.placeX() - px, m.placeZ() - pz)
                    < DetMath.length(goal.placeX() - px, goal.placeZ() - pz)) {
                goal = m;
            }
            if (DetMath.length(m.x() - cx, m.z() - cz) < DetMath.length(nearest.x() - cx, nearest.z() - cz)) {
                nearest = m;
            }
        }
        if (from < 0) {
            from = nearest.fromNode();
            fromX = nearest.x();
            fromZ = nearest.z();
        }
        int gpx = PathService.clampColumn(goal.placeX(), grid.sizeX()) >> 4;
        int gpz = PathService.clampColumn(goal.placeZ(), grid.sizeZ()) >> 4;
        if (PathService.goalBlocked(grid, gpx, gpz)) {
            for (GroupPaths.Member m : standing) {
                service.decide(s, Handle.index(m.handle()), PathStore.Waypoints.NONE, PathStatus.NO_PATH);
            }
            s.wantPage(gpz * grid.pagesX() + gpx);
            return;
        }
        PathRequest r = new PathRequest(
                w.id(),
                w.handle(),
                s.tick(),
                from,
                fromX,
                fromZ,
                goal.placeX(),
                goal.placeZ(),
                rules.searchCap(),
                w.group(),
                false);
        s.paths()
                .put(new PathStore.Pending(
                        r,
                        s.tick() + rules.pathK(),
                        jobs.submit(new GroupJob(
                                grid,
                                r,
                                standing,
                                rules.joinCap(),
                                joins,
                                s.play().gates().passFor(grid, s.identity().faction(members.getInt(0)), s.allies())))));
    }

    private void submit(MatchState s, int i, PathStore.Waiting w) {
        PathStore paths = s.paths();
        MotionStore motion = s.motion();
        SurfaceGrid grid = s.surfacesFor(i);
        long tick = s.tick();
        double x = motion.x(i);
        double z = motion.z(i);
        int from = PathService.startNode(s, grid, x, motion.y(i), z);
        if (from < 0) {
            if (inAlliedGate(s, grid, i, x, z)) {
                service.busy(
                        s,
                        i); // in a gate's columns at ground level: keep the path across and ask again on the far side
                return;
            }
            service.decide(s, i, PathStore.Waypoints.NONE, PathStatus.NO_PATH); // it stands on no surface now
            return;
        }
        GateLinks.Pass gates =
                s.play().gates().passFor(grid, s.identity().faction(i), s.allies()); // PATH-12; null: none
        double gx = s.orders().targetX(i);
        double gz = s.orders().targetZ(i);
        int gpx = PathService.clampColumn(gx, grid.sizeX()) >> 4;
        int gpz = PathService.clampColumn(gz, grid.sizeZ()) >> 4;
        if (PathService.goalBlocked(grid, gpx, gpz)) {
            service.decide(s, i, PathStore.Waypoints.NONE, PathStatus.NO_PATH);
            s.wantPage(gpz * grid.pagesX() + gpx);
            return;
        }
        PathRequest r = new PathRequest(w.id(), w.handle(), tick, from, x, z, gx, gz, rules.searchCap(), 0, false);
        paths.put(new PathStore.Pending(r, tick + rules.pathK(), jobs.submit(new PathJob(grid, r, gates))));
    }

    private static boolean inAlliedGate(MatchState s, SurfaceGrid grid, int i, double x, double z) {
        GateLinks.Pass gates = s.play().gates().passFor(grid, s.identity().faction(i), s.allies());
        return gates != null && gates.gate((int) Math.floor(x), (int) Math.floor(z));
    }
}
