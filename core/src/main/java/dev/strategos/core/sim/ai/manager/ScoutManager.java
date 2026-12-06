package dev.strategos.core.sim.ai.manager;

import dev.strategos.core.content.StartSlot;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiModule;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.Base;
import dev.strategos.core.sim.ai.CommandSink;
import dev.strategos.core.sim.ai.Slots;
import dev.strategos.core.sim.ai.board.Alerts;
import dev.strategos.core.sim.ai.board.Blackboard;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Early start-slot scouting under fog (AI-07): records each public map start positively observed by this faction or its
 * allies in {@link Slots#STARTS_SCOUTED}, and while unscouted starts remain dispatches one fast unit (preferring
 * cavalry, then a spare soldier, then a spare gatherer) via ordinary {@link Move} orders until every start has been
 * seen, then recalls the scout home.
 */
final class ScoutManager implements AiModule {
    /** Stop this many blocks short of a start centre so the scout avoids walking into a civic centre footprint. */
    static final double APPROACH_SHORT = 6.0;

    /** Distance within which a standing scout retries the exact start coordinate. */
    private static final double CLOSE_RETRY = 10.0;

    /** Tolerance for recognising that the scout is already walking to its assigned start waypoint. */
    private static final double TARGET_TOLERANCE = 6.0;

    /** Distance from home beyond which a finished scout is recalled to its base. */
    private static final double RECALL_DISTANCE = 16.0;

    /** Minimum tick before borrowing a lone soldier or scarce gatherer as a fallback scout. */
    private static final long FALLBACK_TICK = 1_200;

    /** Early scouting window (5 minutes); after this, waves explore without bleeding solo workers. */
    private static final long EARLY_SCOUT_WINDOW = 6_000;

    private final AiMemory memory;
    private final Blackboard board;

    ScoutManager(AiMemory memory, Blackboard board) {
        this.memory = memory;
        this.board = board;
    }

    @Override
    public void think(AiView view, AiBudget budget, CommandSink sink) {
        List<StartSlot> starts = view.startPositions();
        int count = Math.min(63, starts.size());
        if (count == 0) {
            clear();
            return;
        }
        long mask = memory.get(Slots.STARTS_SCOUTED);
        for (int i = 0; i < count; i++) {
            long bit = 1L << i;
            if ((mask & bit) != 0) continue;
            StartSlot start = starts.get(i);
            if (view.positivelySees(start.x() + 0.5, start.z() + 0.5)) {
                mask |= bit;
            }
        }
        memory.set(Slots.STARTS_SCOUTED, mask);
        long allMask = count == 63 ? Long.MAX_VALUE : (1L << count) - 1L;
        if ((mask & allMask) == allMask
                || view.tick() > EARLY_SCOUT_WINDOW
                || memory.get(Slots.WAVE) > 0
                || memory.get(Slots.MUSTER) != 0
                || memory.get(Slots.FIGHT) != 0
                || board.defending()) {
            recall(view, budget, sink);
            return;
        }
        if (budget.exhausted()) {
            return;
        }
        UnitView scout = activeScout(view);
        if (scout == null) {
            scout = chooseScout(view, starts, count, mask);
        }
        if (scout == null) {
            clear();
            return;
        }
        int targetIdx = nearestUnscouted(starts, count, mask, scout.x(), scout.z());
        if (targetIdx < 0) {
            recall(view, budget, sink);
            return;
        }
        StartSlot target = starts.get(targetIdx);
        double sx = target.x() + 0.5;
        double sz = target.z() + 0.5;
        double dx = scout.x() - sx;
        double dz = scout.z() - sz;
        double dist = DetMath.length(dx, dz);
        boolean sameTarget =
                memory.get(Slots.SCOUT_UNIT) == scout.handle() && memory.get(Slots.SCOUT_TARGET) == targetIdx + 1L;
        double tx;
        double tz;
        if (sameTarget && scout.state() == UnitState.IDLE && dist <= CLOSE_RETRY) {
            tx = sx;
            tz = sz;
        } else if (dist > 1.0) {
            double back = Math.min(APPROACH_SHORT, Math.max(0.0, dist - 1.0));
            tx = sx + dx / dist * back;
            tz = sz + dz / dist * back;
        } else {
            tx = sx;
            tz = sz;
        }
        tx = clamp(tx, view.bounds().sizeX());
        tz = clamp(tz, view.bounds().sizeZ());
        Vec2d current = scout.target();
        boolean walkingThere = sameTarget
                && scout.state() != UnitState.IDLE
                && current != null
                && DetMath.length(current.x() - tx, current.z() - tz) <= TARGET_TOLERANCE;
        memory.set(Slots.SCOUT_UNIT, scout.handle());
        memory.set(Slots.SCOUT_TARGET, targetIdx + 1L);
        if (!walkingThere && budget.spend(10)) {
            sink.send(Move.replace(UnitSet.of(scout.handle()), new Vec2d(tx, tz)));
        }
    }

    private void clear() {
        if (memory.get(Slots.SCOUT_UNIT) != 0) memory.set(Slots.SCOUT_UNIT, 0);
        if (memory.get(Slots.SCOUT_TARGET) != 0) memory.set(Slots.SCOUT_TARGET, 0);
    }

    private void recall(AiView view, AiBudget budget, CommandSink sink) {
        int handle = (int) memory.get(Slots.SCOUT_UNIT);
        clear();
        if (handle == 0 || budget.exhausted()) return;
        Base base = Base.of(view);
        if (base == null) return;
        for (UnitView u : view.units()) {
            if (u.handle() == handle
                    && u.state() != UnitState.GARRISONED
                    && DetMath.length(u.x() - base.x(), u.z() - base.z()) > RECALL_DISTANCE) {
                if (budget.spend(10)) {
                    sink.send(Move.replace(UnitSet.of(handle), new Vec2d(base.x(), base.z())));
                }
                return;
            }
        }
    }

    private @Nullable UnitView activeScout(AiView view) {
        int handle = (int) memory.get(Slots.SCOUT_UNIT);
        if (handle == 0) return null;
        for (UnitView u : view.units()) {
            if (u.handle() == handle
                    && u.state() != UnitState.GARRISONED
                    && !view.building(u)
                    && view.health(u) >= Alerts.WOUNDED) {
                return u;
            }
        }
        return null;
    }

    private static @Nullable UnitView chooseScout(AiView view, List<StartSlot> starts, int count, long mask) {
        UnitView bestHorse = null;
        double bestHorseScore = Double.POSITIVE_INFINITY;
        UnitView bestSoldier = null;
        double bestSoldierScore = Double.POSITIVE_INFINITY;
        UnitView bestWorker = null;
        double bestWorkerScore = Double.POSITIVE_INFINITY;
        int soldiers = 0;
        int workers = 0;
        for (UnitView u : view.units()) {
            if (u.state() == UnitState.GARRISONED || view.health(u) < Alerts.WOUNDED) continue;
            int role = view.role(u);
            if (role != AiView.ROLE_NONE) {
                soldiers++;
                double score = score(u, starts, count, mask);
                if (role == AiView.ROLE_HORSE) {
                    if (better(u, score, bestHorse, bestHorseScore)) {
                        bestHorse = u;
                        bestHorseScore = score;
                    }
                } else if (better(u, score, bestSoldier, bestSoldierScore)) {
                    bestSoldier = u;
                    bestSoldierScore = score;
                }
            } else if (view.is(u.template(), "Gatherer") && !view.building(u)) {
                workers++;
                double score = score(u, starts, count, mask);
                if (better(u, score, bestWorker, bestWorkerScore)) {
                    bestWorker = u;
                    bestWorkerScore = score;
                }
            }
        }
        if (bestHorse != null) return bestHorse;
        if (bestSoldier != null && (soldiers >= 2 || view.tick() >= FALLBACK_TICK)) return bestSoldier;
        if (bestWorker != null && (workers >= 6 || view.tick() >= FALLBACK_TICK)) return bestWorker;
        return null;
    }

    private static double score(UnitView u, List<StartSlot> starts, int count, long mask) {
        int idx = nearestUnscouted(starts, count, mask, u.x(), u.z());
        double dist = idx < 0
                ? 0
                : DetMath.length(
                        starts.get(idx).x() + 0.5 - u.x(), starts.get(idx).z() + 0.5 - u.z());
        return dist + (u.state() == UnitState.IDLE ? 0 : 1_000);
    }

    private static boolean better(UnitView candidate, double score, @Nullable UnitView current, double currentScore) {
        return current == null
                || score < currentScore
                || (score == currentScore && candidate.handle() < current.handle());
    }

    private static int nearestUnscouted(List<StartSlot> starts, int count, long mask, double x, double z) {
        int best = -1;
        double bestDist = Double.POSITIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            if ((mask & (1L << i)) != 0) continue;
            StartSlot s = starts.get(i);
            double d = DetMath.length(s.x() + 0.5 - x, s.z() + 0.5 - z);
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        return best;
    }

    private static double clamp(double value, int limit) {
        if (limit <= 4) return Math.max(0.5, Math.min(limit - 0.5, value));
        return Math.max(2.0, Math.min(limit - 2.0, value));
    }
}
