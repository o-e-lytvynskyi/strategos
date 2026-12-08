package dev.strategos.core.sim.nav;

import dev.strategos.core.diag.RingHistogram;
import dev.strategos.core.port.Clock;
import dev.strategos.core.port.JobExecutor;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.Arrived;
import dev.strategos.core.sim.EntityStore;
import dev.strategos.core.sim.JobDelivery;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.MatchSystem;
import dev.strategos.core.sim.MotionStore;
import dev.strategos.core.sim.Notice;
import dev.strategos.core.sim.OrderReceived;
import dev.strategos.core.sim.PathDelivered;
import dev.strategos.core.sim.PathInvalidated;
import dev.strategos.core.sim.Phase;
import dev.strategos.core.sim.PlaceMoved;
import dev.strategos.core.sim.StopOrdered;
import dev.strategos.core.sim.Stuck;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.order.OrderQueues;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.IntPredicate;

/**
 * Paths for walking units (ADR-0015 stage 1, 04 §9.3, spec §5.7), in two passes a tick.
 *
 * <p><b>Requests</b> ({@code UNIT_AI}, after the unit AI), in index order: a unit that got a move order this tick asks
 * for a path to its target; one whose truncated path reached its {@value #REASK_AT}th waypoint, or whose path ran out
 * short of the goal, asks again from where it stands; one whose route crosses a page republished with another slice is
 * sent a {@link PathInvalidated}, which its machine answers by marking it (WALKING does), and a marked unit asks again,
 * at most once every {@value #REPATH_EVERY} ticks (PATH-15). While no terrain is published a request does nothing: the
 * unit walks M0's straight line, and a match without terrain keeps M0's state and hashes. A request is decided at once
 * when the unit stands on no surface ({@code NO_PATH}), or when the target lies within {@code shortMove} blocks with
 * line of walk. Any other request takes the next id and waits for admission; meanwhile a unit with no path left steers
 * straight at its target (provisional steering), so every ordered unit moves on the tick its order applies. With
 * {@code maxOutstanding} requests already waiting or in flight, a request is answered {@code BUSY} at once: the unit
 * keeps its path, or steers at its target, and asks again {@code busyRetry} ticks later.
 *
 * <p><b>Admission</b> (PATH-16, at the end of the request pass): waiting requests in id order, while the expansion caps
 * admitted this tick fit the window W ({@code admissionW}); each admitted request becomes a {@link PathJob} over the
 * grid as it is now, from where its unit now stands, submitted to the {@link JobExecutor} and due {@code pathK} ticks
 * later. A request whose unit died or asked again meanwhile is dropped as superseded.
 *
 * <p><b>Delivery</b> ({@code INGEST}, after the inputs), in id order: {@code STRICT} joins every job due at this tick,
 * running it here if no worker has; {@code ADAPTIVE} applies the due jobs the tick's {@link JobDelivery} lists, which
 * the adapter found finished ({@link #finished}), and joins any due {@value #HELP_AFTER} ticks ago. The result becomes
 * the unit's path if the unit still waits for that id, and is dropped as superseded otherwise. A page that changed
 * while a job was in flight may break the path it found on the grid before: such a path is walked on the current grid,
 * and if it fails the unit is sent a {@link PathInvalidated}. Every answer, decided at once or delivered, is posted as
 * a {@link PathDelivered}. The executor's threads never change a result, and in {@code ADAPTIVE} the journaled
 * delivery fixes the timing, so a match plays the same on any number of threads.
 */
public final class PathService {
    /** A truncated path is asked for again when the unit reaches this waypoint. */
    public static final int REASK_AT = 48;

    /** Changed terrain makes a unit ask again at most once in this many ticks (PATH-15). */
    public static final int REPATH_EVERY = 20;

    /** The delivered results whose latency {@link Stats#latencyP95()} covers, and the ticks {@code workP99} does. */
    public static final int LATENCY_WINDOW = 600;

    /** {@code ADAPTIVE} joins a job this many ticks after it was due, finished or not. */
    public static final int HELP_AFTER = 8;

    private final JobExecutor jobs;
    private final Clock clock;
    private final MatchRules rules;
    private final double shortMoveSquared;
    private final Counters counters = new Counters();

    /**
     * Counts since the match started, for the debug command, the overlay and the perf tests; not part of the state.
     * {@code latencyP95}: the 95th percentile of the latency of the last {@value #LATENCY_WINDOW} results applied, in
     * ticks from the unit's request to delivery (PATH-10's panel). {@code waiting}: requests waiting for admission;
     * {@code busy}: requests answered {@code BUSY}; {@code workP99}: the 99th percentile of the main thread's path work
     * a tick (delivery, joins, requests and admission) over the last {@value #LATENCY_WINDOW} ticks, and {@code
     * lastWork} the last tick's, in nanoseconds; {@code unfinished}: results joined before their job had finished, so
     * the main thread ran the job or waited for it. {@code groupRequests}: the requests made for groups, each counted
     * once in {@code requests} too (PATH-09); {@code joins}: members that joined their group's path by a search;
     * {@code unjoined}: members that could not join it and asked for paths of their own.
     */
    @CoreApi
    public record Stats(
            long requests,
            long decided,
            long ok,
            long partial,
            long noPath,
            long superseded,
            long expansions,
            int maxExpansions,
            long latencyTicks,
            long joinNanos,
            int inFlight,
            long latencyP95,
            int waiting,
            long busy,
            long workP99,
            long lastWork,
            long unfinished,
            long groupRequests,
            long joins,
            long unjoined) {}

    private static final class Counters {
        long requests;
        long decided;
        long ok;
        long partial;
        long noPath;
        long superseded;
        long expansions;
        int maxExpansions;
        long latencyTicks;
        long joinNanos;
        long busy;
        long tickWork;
        long lastWork;
        long unfinished;
        long groupRequests;
        long joins;
        long unjoined;
        final RingHistogram latency = new RingHistogram(LATENCY_WINDOW);
        final RingHistogram work = new RingHistogram(LATENCY_WINDOW);
    }

    public PathService(MatchState state, JobExecutor jobs, Clock clock) {
        this.jobs = jobs;
        this.clock = clock;
        this.rules = state.config().rules();
        this.shortMoveSquared = (double) rules.shortMove() * rules.shortMove();
        state.bus().subscribe(OrderReceived.class, m -> state.paths().want(Handle.index(m.handle())));
        state.bus().subscribe(PlaceMoved.class, m -> state.paths().want(Handle.index(m.handle())));
        state.bus().subscribe(StopOrdered.class, m -> state.paths().clear(Handle.index(m.handle())));
        state.bus().subscribe(Arrived.class, m -> state.paths().clear(Handle.index(m.handle())));
    }

    /** {@code INGEST}: the results due this tick. */
    public MatchSystem delivery() {
        return new MatchSystem() {
            @Override
            public Phase phase() {
                return Phase.INGEST;
            }

            @Override
            public void run(MatchState state) {
                long start = clock.nanoTime();
                deliver(state);
                counters.tickWork += clock.nanoTime() - start;
            }
        };
    }

    /** {@code UNIT_AI}: this tick's requests. */
    public MatchSystem requests() {
        return new MatchSystem() {
            @Override
            public Phase phase() {
                return Phase.UNIT_AI;
            }

            @Override
            public void run(MatchState state) {
                long start = clock.nanoTime();
                request(state);
                admit(state);
                counters.lastWork = counters.tickWork + clock.nanoTime() - start;
                counters.work.record(counters.lastWork);
                counters.tickWork = 0;
            }
        };
    }

    public Stats stats(MatchState state) {
        Counters c = counters;
        return new Stats(
                c.requests,
                c.decided,
                c.ok,
                c.partial,
                c.noPath,
                c.superseded,
                c.expansions,
                c.maxExpansions,
                c.latencyTicks,
                c.joinNanos,
                state.paths().pending().size(),
                c.latency.percentile(0.95),
                state.paths().waiting().size(),
                c.busy,
                c.work.percentile(0.99),
                c.lastWork,
                c.unfinished,
                c.groupRequests,
                c.joins,
                c.unjoined);
    }

    /**
     * For an {@code ADAPTIVE} adapter, before it steps tick {@code tick}: the requests in flight due by then whose jobs
     * have finished, ascending; every one due when the executor has no threads, since its jobs run at their join. The
     * adapter hands them in as that tick's {@link JobDelivery}.
     */
    public int[] finished(MatchState state, long tick) {
        int n = 0;
        int[] ids = new int[state.paths().pending().size()];
        for (PathStore.Pending p : state.paths().pending()) {
            if (p.due() > tick) {
                break; // due ticks never fall as ids rise
            }
            if (jobs.threads() == 0 || p.job().isDone()) {
                ids[n++] = p.request().id();
            }
        }
        return Arrays.copyOf(ids, n);
    }

    private void deliver(MatchState s) {
        long tick = s.tick();
        PathStore paths = s.paths();
        if (rules.delivery() == DeliveryMode.STRICT) {
            PathStore.Pending p;
            while ((p = paths.pollDue(tick)) != null) {
                apply(s, p);
            }
            return;
        }
        int n = 0;
        int[] ready = new int[paths.pending().size()];
        for (PathStore.Pending p : paths.pending()) {
            if (p.due() > tick) {
                break;
            }
            if (p.due() + HELP_AFTER <= tick
                    || s.scratch().delivered(p.request().id())) {
                ready[n++] = p.request().id();
            }
        }
        for (int k = 0; k < n; k++) {
            apply(s, paths.take(ready[k]));
        }
    }

    /** A result joined and given to its unit, or a group's to its members, those that still wait for it. */
    private void apply(MatchState s, PathStore.Pending p) {
        if (!p.job().isDone()) {
            counters.unfinished++;
        }
        long start = clock.nanoTime();
        PathResult r = p.job().join();
        counters.joinNanos += clock.nanoTime() - start;
        counters.expansions += r.expansions();
        counters.maxExpansions = Math.max(counters.maxExpansions, r.expansions());
        PathRequest q = p.request();
        if (q.groupId() != 0) {
            for (MemberPath m : r.members()) {
                give(s, m.handle(), q, r, m.fromNode(), m.fromX(), m.fromZ(), m.join(), m.waypoints());
            }
            return;
        }
        give(s, q.handle(), q, r, q.fromNode(), q.fromX(), q.fromZ(), MemberPath.LINE, r.waypoints());
    }

    /**
     * A result's path for one unit, from where it stood when the job was made, if the unit still waits for it; a group
     * member that could not join asks for a path of its own this tick.
     */
    private void give(
            MatchState s,
            int handle,
            PathRequest q,
            PathResult r,
            int fromNode,
            double fromX,
            double fromZ,
            int join,
            PathStore.Waypoints w) {
        PathStore paths = s.paths();
        int i = Handle.index(handle);
        if (!s.entities().isAlive(handle)
                || paths.request(i) != r.requestId()
                || s.abstractTravel().active(i)) {
            counters.superseded++;
            return;
        }
        if (join == MemberPath.NONE) {
            counters.unjoined++;
            paths.want(i); // this tick's request pass asks for its own
            return;
        }
        if (join == MemberPath.SEARCH) {
            counters.joins++;
        }
        long latency = s.tick() - paths.lastRequest(i);
        PathStore.Waypoints route = PathRoutes.startFrom(s, i, fromNode, fromX, fromZ, w);
        int badPage = firstNonResidentOnRoute(s, i, route);
        if (badPage >= 0) {
            // a page evicted while the job was in flight is no answer to the order: it was resident when the search
            // ran, and eviction is no change of the terrain. The route is dropped, the page wanted, and the unit asks
            // again after busyRetry, when the search sees a summary there and goes coarse, or the page is back
            s.wantPage(badPage);
            busy(s, i);
            counters.latencyTicks += latency;
            counters.latency.record(latency);
            return;
        }
        CoarseStretch stretch = r.coarse();
        // a route that ends at a coarse stretch's entry is a partial one: the unit goes on there (AbstractTravelSystem)
        PathStatus delivered = stretch != null && r.status() == PathStatus.OK ? PathStatus.PARTIAL : r.status();
        paths.follow(i, route, delivered);
        if (stretch != null && r.status() != PathStatus.NO_PATH) {
            s.abstractTravel().pend(i, handle, stretch); // CORE-09: the unit walks the prefix, then the stretch
        } else {
            s.abstractTravel().unpend(i);
        }
        boolean broken = paths.lastPageChange() > q.tick() && !PathRoutes.walkable(s, i);
        s.bus().publish(new PathDelivered(handle, delivered));
        if (broken) {
            s.bus().publish(new PathInvalidated(handle)); // terrain changed in flight and broke the route
        }
        count(delivered);
        counters.latencyTicks += latency;
        counters.latency.record(latency);
    }

    private static int firstNonResidentOnRoute(MatchState s, int i, PathStore.Waypoints route) {
        if (route.count() == 0) {
            return -1;
        }
        SurfaceGrid grid = s.surfacesFor(i);
        int pagesX = grid.pagesX();
        int pagesZ = grid.pagesZ();
        IntPredicate nonResident = p -> !grid.resident(p % pagesX, p / pagesX);
        double prevX = s.motion().x(i);
        double prevZ = s.motion().z(i);
        for (int k = 0; k < route.count(); k++) {
            double nextX = route.x(k);
            double nextZ = route.z(k);
            int bad = walkSegmentPages(prevX, prevZ, nextX, nextZ, pagesX, pagesZ, nonResident);
            if (bad >= 0) {
                return bad;
            }
            prevX = nextX;
            prevZ = nextZ;
        }
        return -1;
    }

    /**
     * Walks the page grid along the straight segment from ({@code x0}, {@code z0}) to ({@code x1}, {@code z1}),
     * invoking {@code stop} for each crossed page index ({@code pz * pagesX + px}) in traversal order and returning
     * the first index for which {@code stop} returns {@code true}, or {@code -1} if none does.
     */
    public static int walkSegmentPages(
            double x0, double z0, double x1, double z1, int pagesX, int pagesZ, IntPredicate stop) {
        double px0 = x0 / 16.0;
        double pz0 = z0 / 16.0;
        double px1 = x1 / 16.0;
        double pz1 = z1 / 16.0;
        int px = clampPage((int) Math.floor(px0), pagesX);
        int pz = clampPage((int) Math.floor(pz0), pagesZ);
        int epx = clampPage((int) Math.floor(px1), pagesX);
        int epz = clampPage((int) Math.floor(pz1), pagesZ);
        int start = pz * pagesX + px;
        if (stop.test(start)) {
            return start;
        }
        if (px == epx && pz == epz) {
            return -1;
        }
        double dx = px1 - px0;
        double dz = pz1 - pz0;
        int sx = dx > 0 ? 1 : dx < 0 ? -1 : 0;
        int sz = dz > 0 ? 1 : dz < 0 ? -1 : 0;
        double deltaX = sx != 0 ? 1.0 / Math.abs(dx) : Double.POSITIVE_INFINITY;
        double deltaZ = sz != 0 ? 1.0 / Math.abs(dz) : Double.POSITIVE_INFINITY;
        double nextX = sx > 0 ? (px + 1 - px0) * deltaX : sx < 0 ? (px0 - px) * deltaX : Double.POSITIVE_INFINITY;
        double nextZ = sz > 0 ? (pz + 1 - pz0) * deltaZ : sz < 0 ? (pz0 - pz) * deltaZ : Double.POSITIVE_INFINITY;
        int steps = Math.abs(epx - px) + Math.abs(epz - pz) + 2;
        for (int taken = 0; (px != epx || pz != epz) && taken < steps; taken++) {
            if (nextX < nextZ) {
                px += sx;
                nextX += deltaX;
            } else if (nextZ < nextX) {
                pz += sz;
                nextZ += deltaZ;
            } else {
                if (px + sx >= 0 && px + sx < pagesX) {
                    int sideX = pz * pagesX + (px + sx);
                    if (stop.test(sideX)) {
                        return sideX;
                    }
                }
                if (pz + sz >= 0 && pz + sz < pagesZ) {
                    int sideZ = (pz + sz) * pagesX + px;
                    if (stop.test(sideZ)) {
                        return sideZ;
                    }
                }
                px += sx;
                pz += sz;
                nextX += deltaX;
                nextZ += deltaZ;
            }
            if (px >= 0 && px < pagesX && pz >= 0 && pz < pagesZ) {
                int p = pz * pagesX + px;
                if (stop.test(p)) {
                    return p;
                }
            }
        }
        if (px != epx || pz != epz) {
            int end = epz * pagesX + epx;
            if (stop.test(end)) {
                return end;
            }
        }
        return -1;
    }

    private static int clampPage(int p, int limit) {
        return Math.max(0, Math.min(limit - 1, p));
    }

    private void request(MatchState s) {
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
                if ((w.truncated() && cursor >= REASK_AT)
                        || (cursor >= w.count() && paths.status(i) != PathStatus.NO_PATH)) {
                    request(s, i, true);
                    continue;
                }
            }
            if (changed && !paths.repath(i) && PathRoutes.crosses(s, i)) {
                s.bus().publish(new PathInvalidated(entities.handleAt(i))); // the unit's machine marks it to ask again
            }
            long last = paths.lastRequest(i);
            if (paths.repath(i) && (last == PathStore.NEVER || tick - last >= REPATH_EVERY)) {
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

    private static final double SETTLED_WITHIN = 1.5;

    /** How near its place a member of a formation counts as on it, in blocks: nearer than a block, or it is walked to. */
    private static final double FORMATION_SETTLED_WITHIN = 0.5;

    /** How near its place a mover on its own, not of a group order, arrives (MotionSystem's latch). */
    private static final double ARRIVED_ALONE = 1.0;

    /** A chase (an attack the player ordered, or one the unit took up): its place is a moving target's. */
    private static boolean chasing(MatchState s, int i) {
        int kind = s.orders().kind(i);
        return kind == OrderKind.ENGAGE || kind == OrderKind.ATTACK;
    }

    private static final long SETTLED_AFTER = 8;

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
                int gpx = clampColumn(s.orders().targetX(m), grid.sizeX()) >> 4;
                int gpz = clampColumn(s.orders().targetZ(m), grid.sizeZ()) >> 4;
                if (goalBlocked(grid, gpx, gpz)) {
                    if (resident == null) {
                        resident = new IntArrayList(members.size());
                        for (int j = 0; j < k; j++) {
                            resident.add(members.getInt(j));
                        }
                    }
                    counters.requests++;
                    decide(s, m, PathStore.Waypoints.NONE, PathStatus.NO_PATH);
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
                busy(s, members.getInt(k));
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
        MatchBounds bounds = s.config().bounds();
        long tick = s.tick();
        double gx = s.orders().targetX(i);
        double gz = s.orders().targetZ(i);
        SurfaceGrid grid = s.surfacesFor(i);
        if (grid.version() == 0) {
            return; // no terrain yet: M0's straight line, and no path state, so such a match hashes as in M0
        }
        int gpx = clampColumn(gx, grid.sizeX()) >> 4;
        int gpz = clampColumn(gz, grid.sizeZ()) >> 4;
        if (goalBlocked(grid, gpx, gpz)) {
            counters.requests++;
            decide(s, i, PathStore.Waypoints.NONE, PathStatus.NO_PATH);
            s.wantPage(gpz * grid.pagesX() + gpx);
            return;
        }
        counters.requests++;
        double x = motion.x(i);
        double z = motion.z(i);
        int from = startNode(grid, x, motion.y(i), z, bounds.minY());
        if (from < 0) {
            decide(s, i, PathStore.Waypoints.NONE, PathStatus.NO_PATH);
            return;
        }
        double dx = gx - x;
        double dz = gz - z;
        if (dx * dx + dz * dz <= shortMoveSquared) {
            int end = LineOfWalk.walk(grid, from, x, z, gx, gz);
            if (end >= 0) {
                int floor = grid.absFloor(end);
                decide(s, i, PathStore.Waypoints.of(gx, gz, floor), PathStatus.OK);
                return;
            }
        }
        if (!keepPath) {
            paths.follow(i, PathStore.Waypoints.NONE, PathStatus.OK);
        }
        if (paths.outstanding() >= rules.maxOutstanding()) {
            busy(s, i);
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
    private void admit(MatchState s) {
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
        int minY = s.config().bounds().minY();
        List<GroupPaths.Member> standing = new ArrayList<>(members.size());
        double cx = 0;
        double cy = 0;
        double cz = 0;
        double px = 0;
        double pz = 0;
        for (int k = 0; k < members.size(); k++) {
            int i = members.getInt(k);
            int from = startNode(grid, motion.x(i), motion.y(i), motion.z(i), minY);
            if (from < 0) {
                decide(s, i, PathStore.Waypoints.NONE, PathStatus.NO_PATH);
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
        int from = startNode(grid, cx, cy, cz, minY);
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
        int gpx = clampColumn(goal.placeX(), grid.sizeX()) >> 4;
        int gpz = clampColumn(goal.placeZ(), grid.sizeZ()) >> 4;
        if (goalBlocked(grid, gpx, gpz)) {
            for (GroupPaths.Member m : standing) {
                decide(s, Handle.index(m.handle()), PathStore.Waypoints.NONE, PathStatus.NO_PATH);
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
        int from = startNode(grid, x, motion.y(i), z, s.config().bounds().minY());
        GateLinks.Pass gates =
                s.play().gates().passFor(grid, s.identity().faction(i), s.allies()); // PATH-12; null: none
        if (from < 0) {
            if (gates != null && gates.gate((int) Math.floor(x), (int) Math.floor(z))) {
                busy(s, i); // in a gate's columns: it keeps its path across and asks again on the far side
                return;
            }
            decide(s, i, PathStore.Waypoints.NONE, PathStatus.NO_PATH); // it stands on no surface now
            return;
        }
        double gx = s.orders().targetX(i);
        double gz = s.orders().targetZ(i);
        int gpx = clampColumn(gx, grid.sizeX()) >> 4;
        int gpz = clampColumn(gz, grid.sizeZ()) >> 4;
        if (goalBlocked(grid, gpx, gpz)) {
            decide(s, i, PathStore.Waypoints.NONE, PathStatus.NO_PATH);
            s.wantPage(gpz * grid.pagesX() + gpx);
            return;
        }
        PathRequest r = new PathRequest(w.id(), w.handle(), tick, from, x, z, gx, gz, rules.searchCap(), 0, false);
        paths.put(new PathStore.Pending(r, tick + rules.pathK(), jobs.submit(new PathJob(grid, r, gates))));
    }

    /** The queue is full: the unit keeps its path, or steers at its target, and asks again after {@code busyRetry}. */
    private void busy(MatchState s, int i) {
        s.paths().busy(i, s.tick());
        counters.busy++;
        s.bus().publish(new PathDelivered(s.entities().handleAt(i), PathStatus.BUSY));
    }

    /** A request answered at once, without an id. */
    private void decide(MatchState s, int i, PathStore.Waypoints w, PathStatus status) {
        s.paths().follow(i, w, status);
        s.paths().decided(i, s.tick());
        counters.decided++;
        count(status);
        s.bus().publish(new PathDelivered(s.entities().handleAt(i), status));
    }

    private void count(PathStatus status) {
        switch (status) {
            case OK -> counters.ok++;
            case PARTIAL -> counters.partial++;
            case NO_PATH -> counters.noPath++;
            case BUSY -> {}
        }
    }

    /**
     * The surface a unit at ({@code x}, {@code y}, {@code z}) stands on: of its column's passable surfaces, the one
     * whose floor is nearest its feet, the upper on a tie; -1 if the column has none.
     */
    public static int startNode(SurfaceGrid grid, double x, double y, double z, int minY) {
        int cx = clampColumn(x, grid.sizeX());
        int cz = clampColumn(z, grid.sizeZ());
        int count = grid.count(cx, cz);
        int best = -1;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int layer = 0; layer < count; layer++) {
            int surface = grid.surface(cx, cz, layer);
            if (!Surface.passable(surface)) {
                continue;
            }
            double distance = Math.abs(minY + grid.absFloor(cx, cz, layer) / 16.0 - y);
            if (distance < bestDistance) {
                best = layer;
                bestDistance = distance;
            }
        }
        return best < 0 ? -1 : grid.node(cx, cz, best);
    }

    /**
     * Whether a goal on page ({@code px}, {@code pz}) cannot be searched for: the page is not resident and the grid has
     * no clusters. On a masked grid a goal on a summary page is searched, and its path ends in a coarse stretch (PATH-13,
     * CORE-09); anywhere else it is refused and the page wanted (M13 §1.6 row 11).
     */
    private static boolean goalBlocked(SurfaceGrid grid, int px, int pz) {
        return !grid.resident(px, pz) && grid.clusters() == null;
    }

    /** The column holding coordinate {@code v}, kept inside {@code 0 .. limit - 1}. */
    static int clampColumn(double v, int limit) {
        return Math.max(0, Math.min(limit - 1, (int) Math.floor(v)));
    }
}
