package dev.strategos.core.sim.ai.attack;

import dev.strategos.core.protocol.AnnounceWave;
import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.Base;
import dev.strategos.core.sim.ai.CommandSink;
import dev.strategos.core.sim.ai.ScoutKnowledge;
import dev.strategos.core.sim.ai.Seize;
import dev.strategos.core.sim.ai.Slots;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.Tactics;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.PlanRecord;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.replicate.BuildingMemory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;

/**
 * The small plan beside the wave (M11 AI-12, §2.6): the {@link PlanType#RAID}, a fast group at an exposed scouted
 * dropsite or field (the rush is the wave's own: the first wave of an opening that trains soldiers early, {@link
 * AttackManager}). At most one is out at a time (and the wave beside it makes the planner's two). Unlike the wave they keep no state in the player's memory: the saved
 * record is all they are, so a restored match plays on as the live one. A sortie goes through
 *
 * <ul>
 *   <li>{@link PlanState#STAGING}: the units stand at the staging point, a few blocks out toward the target, while the
 *       telegraph (the announcement the other players hear) runs;
 *   <li>{@link PlanState#MARCHING}: the units attack-move to the target, and burn the building there once it is in sight;
 *   <li>{@link PlanState#ENGAGED}: enemy soldiers stand near the group (it flips back to marching when none does);
 *   <li>{@link PlanState#RETREATING}: the group's strength fell below its type's threshold of the enemy's seen near it
 *       (or it stayed out too long): {@link Tactics#retreat}, veterans first;
 *   <li>done, the record removed: the units are home (or a retreat ran {@value #RETREAT_FOR} ticks), dead or have taken
 *       the target, and are free for the next plan.
 * </ul>
 *
 * The strength is the worth times health of the units, as the wave's; the enemy's is that of the soldiers in sight within
 * {@code battle.reach} of the group's middle.
 */
final class Sorties {
    /** How long a sortie may stay out before it falls back: four minutes. */
    static final long OUT_FOR = 4_800;

    /** How long a retreat may last before the sortie ends where its units stand: two minutes. */
    static final long RETREAT_FOR = 2_400;

    /** Blocks from the base's centre toward the target where the units stand during the telegraph. */
    static final double STAGE = 16;

    /** A unit this near the base is home; one this near the target has arrived. */
    static final double HOME = 20;

    static final double ARRIVED = 16;

    /** A soldier idle within this of the base's centre may be sent. */
    static final double AVAILABLE = 40;

    /** An enemy building this near the target is what the group burns. */
    static final double AT_SPOT = 12;

    private final StrategyScript script;
    private final AiMemory memory;
    private final Blackboard board;

    Sorties(StrategyScript script, AiMemory memory, Blackboard board) {
        this.script = script;
        this.memory = memory;
        this.board = board;
    }

    /** The saved record of the sortie that is out, null when none is. */
    static @Nullable PlanRecord out(List<PlanRecord> plans) {
        for (PlanRecord r : plans) {
            if (r.type() == PlanType.RAID.code()) {
                return r;
            }
        }
        return null;
    }

    /** The handles of the units the wave holds: no sortie takes them. */
    private static Set<Integer> waveHeld(List<PlanRecord> plans) {
        Set<Integer> out = new TreeSet<>();
        for (PlanRecord r : plans) {
            if (r.type() != PlanType.RAID.code()) {
                out.addAll(r.members());
            }
        }
        return out;
    }

    /** The handles of the units a sortie holds: no other plan takes them. */
    static Set<Integer> held(List<PlanRecord> plans) {
        Set<Integer> out = new TreeSet<>();
        PlanRecord r = out(plans);
        if (r != null) {
            out.addAll(r.members());
        }
        return out;
    }

    void think(AiView view, AiBudget budget, CommandSink sink, Base base) {
        PlanRecord saved = out(board.state().plans());
        if (saved == null && !budget.exhausted()) {
            saved = begin(view, budget, sink, base);
        }
        if (saved != null) {
            advance(view, budget, sink, base, saved);
        }
    }

    /** The seconds of a raid's telegraph: its own, and at least the level's promise. */
    private int telegraph() {
        return Math.max(script.plans().raid().announce(), script.plans().warn());
    }

    /** Whether a sortie may leave now: no wave musters or is out (its camp stands), the base is not under attack. */
    private boolean mayLeave() {
        return !board.defending() && memory.get(Slots.MUSTER) == 0 && memory.get(Slots.FIGHT) == 0;
    }

    // ---- the trigger ----

    /** The record of a sortie that starts this think (a raid that left), null when none does. */
    private @Nullable PlanRecord begin(AiView view, AiBudget budget, CommandSink sink, Base base) {
        StrategyScript.Plans plans = script.plans();
        long tick = view.tick();
        if (board.state().plans().size() >= AttackPlan.MOST_AT_ONCE) {
            return null; // the planner is full
        }
        long last = memory.get(Slots.LAST_SORTIE);
        StrategyScript.Plans.Raid raid = plans.raid();
        boolean raids = plans.raids() && tick - Math.max(0, last - 1) >= 20L * raid.every();
        if (!raids || !mayLeave() || board.treasury().phase() != null) {
            return null;
        }
        List<UnitView> idle = available(view, base, waveHeld(board.state().plans()), board.defenders());
        budget.spend(idle.size());
        if (idle.size() >= raid.min()) {
            Vec2d at = economy(view, base, true);
            if (at != null) {
                send(view, budget, sink, base, PlanType.RAID, pick(view, idle, raid.max(), true), at);
                return out(board.state().plans());
            }
        }
        return null;
    }

    /** The soldiers that stand idle at home and are in neither {@code not} nor {@code also}. */
    private List<UnitView> available(AiView view, Base base, Set<Integer> not, Set<Integer> also) {
        int scout = board.scoutHandle();
        List<UnitView> out = new ArrayList<>();
        for (UnitView u : view.units()) {
            if (u.handle() != scout
                    && !not.contains(u.handle())
                    && !also.contains(u.handle())
                    && u.state() == UnitState.IDLE
                    && view.role(u) != AiView.ROLE_NONE
                    && DetMath.length(u.x() - base.x(), u.z() - base.z()) <= AVAILABLE
                    && !(script.depth().veterans().on()
                            && board.resting(u, script.depth().veterans()))) {
                out.add(u);
            }
        }
        return out;
    }

    /** Up to {@code most} of {@code idle}: the fastest first (horsemen, archers, spearmen) when {@code fast}, else by handle. */
    private static List<UnitView> pick(AiView view, List<UnitView> idle, int most, boolean fast) {
        List<UnitView> sorted = new ArrayList<>(idle);
        sorted.sort(
                Comparator.<UnitView>comparingInt(u -> fast ? -view.role(u) : 0).thenComparingInt(UnitView::handle));
        return sorted.subList(0, Math.min(most, sorted.size()));
    }

    /**
     * The enemy's economy building nearest the base, in sight or remembered through fog: a dropsite (not its centre) or
     * a field. With {@code exposed}, only one farther than {@value Tactics#ARROWS} blocks from the enemy's centre (or its
     * start): out of the arrows. The enemy's own ground when none is known and the economy is not asked for exposed;
     * null when there is nothing to go to.
     */
    static @Nullable Vec2d economy(AiView view, Base base, boolean exposed) {
        TreeMap<Integer, Vec2d> spots = new TreeMap<>();
        for (BuildingMemory.Seen s : view.rememberedEnemyBuildings()) {
            if ((view.isDropsite(s.template()) || view.is(s.template(), "Field"))
                    && !view.isCentre(s.template(), s.owner())) {
                spots.put(s.handle(), new Vec2d(s.x() + s.spanX() / 2.0, s.z() + s.spanZ() / 2.0));
            }
        }
        for (BuildingView b : view.enemyBuildings()) {
            if ((view.isDropsite(b.template()) || view.is(b.template(), "Field")) && !view.isCentre(b)) {
                spots.put(
                        b.handle(),
                        new Vec2d(
                                b.footprint().anchorX() + b.footprint().spanX() / 2.0,
                                b.footprint().anchorZ() + b.footprint().spanZ() / 2.0));
            }
        }
        Vec2d best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (Vec2d s : spots.values()) {
            double d = DetMath.length(s.x() - base.x(), s.z() - base.z());
            if (d < bestD
                    && (!exposed || DetMath.length(s.x() - base.enemyX(), s.z() - base.enemyZ()) > Tactics.ARROWS)) {
                bestD = d;
                best = s;
            }
        }
        if (best == null
                && !exposed
                && DetMath.length(base.enemyX() - base.x(), base.enemyZ() - base.z()) > Tactics.ARROWS) {
            best = new Vec2d(base.enemyX(), base.enemyZ());
        }
        return best;
    }

    /** AI-13: a defence army that beat its threat off becomes the raid at {@code at}: staged and announced as any raid. */
    void counter(AiView view, AiBudget budget, CommandSink sink, Base base, List<UnitView> group, Vec2d at) {
        send(view, budget, sink, base, PlanType.RAID, group, at);
    }

    private void send(
            AiView view, AiBudget budget, CommandSink sink, Base base, PlanType type, List<UnitView> group, Vec2d at) {
        double dx = at.x() - base.x();
        double dz = at.z() - base.z();
        double d = Math.max(1, DetMath.length(dx, dz));
        int sx = (int) Math.floor(base.x() + dx / d * STAGE);
        int sz = (int) Math.floor(base.z() + dz / d * STAGE);
        int[] handles = group.stream().mapToInt(UnitView::handle).toArray();
        budget.spend(20);
        sink.send(Move.replace(UnitSet.of(handles), new Vec2d(sx + 0.5, sz + 0.5)));
        sink.send(new AnnounceWave(sx, sz, 20 * telegraph()));
        long tick = view.tick();
        double retreat = script.plans().raid().retreat();
        board.state()
                .putPlan(new AttackPlan(
                                type,
                                PlanState.STAGING,
                                (int) Math.floor(at.x()),
                                (int) Math.floor(at.z()),
                                sx,
                                sz,
                                tick,
                                0,
                                AttackPlan.members(handles),
                                AttackPlan.permille(retreat))
                        .record());
        memory.set(Slots.LAST_SORTIE, tick + 1);
    }

    // ---- the plan in play ----

    private void advance(AiView view, AiBudget budget, CommandSink sink, Base base, PlanRecord saved) {
        AiState state = board.state();
        AttackPlan plan = AttackPlan.of(saved);
        long tick = view.tick();
        if (plan == null) {
            state.removePlan(saved.id());
            return;
        }
        Set<Integer> members = new TreeSet<>(plan.members());
        members.removeAll(board.defenders()); // a defence army holds these now
        List<UnitView> alive = new ArrayList<>();
        for (UnitView u : view.units()) {
            if (members.contains(u.handle()) && u.state() != UnitState.GARRISONED) {
                alive.add(u);
            }
        }
        budget.spend(alive.size());
        if (alive.isEmpty()) {
            end(plan, tick);
            return;
        }
        int[] handles = alive.stream().mapToInt(UnitView::handle).toArray();
        if (handles.length != plan.members().size()) {
            plan = plan.holding(AttackPlan.members(handles));
        }
        double cx = 0;
        double cz = 0;
        for (UnitView u : alive) {
            cx += u.x();
            cz += u.z();
        }
        cx /= alive.size();
        cz /= alive.size();
        Vec2d target = new Vec2d(plan.targetX() + 0.5, plan.targetZ() + 0.5);
        switch (plan.state()) {
            case STAGING -> {
                if (tick - plan.since() >= 20L * telegraph()) {
                    budget.spend(10);
                    sink.send(AttackMove.replace(UnitSet.of(handles), target));
                    plan = plan.launched(
                                    plan.targetX(), plan.targetZ(), AttackPlan.strengthOf(view, alive), plan.members())
                            .in(PlanState.MARCHING, tick);
                }
            }
            case MARCHING, ENGAGED -> {
                List<ScoutKnowledge.Target> near = new ArrayList<>();
                double enemy = 0;
                for (ScoutKnowledge.Target e : view.enemyUnits()) {
                    if (view.role(e) != AiView.ROLE_NONE
                            && DetMath.length(e.x() - cx, e.z() - cz)
                                    <= script.battle().reach()) {
                        near.add(e);
                        enemy += view.worth(e) * view.health(e);
                    }
                }
                budget.spend(near.size());
                double own = AttackPlan.strengthOf(view, alive) / 1_000.0;
                double threshold = plan.retreat() / 1_000.0;
                boolean outstayed = tick - (memory.get(Slots.LAST_SORTIE) - 1) > OUT_FOR;
                if (outstayed || (threshold > 0 && enemy > 0 && own < threshold * enemy)) {
                    Tactics.retreat(view, budget, sink, base, script.depth().veterans(), alive, true);
                    memory.set(Slots.RETREATS, memory.get(Slots.RETREATS) + 1);
                    plan = plan.in(PlanState.RETREATING, tick);
                } else {
                    plan = plan.in(near.isEmpty() ? PlanState.MARCHING : PlanState.ENGAGED, tick);
                    if (near.isEmpty() && hold(view, budget, sink, base, alive, target, cx, cz)) {
                        end(plan, tick);
                        return;
                    }
                }
            }
            case RETREATING -> {
                boolean home = true;
                for (UnitView u : alive) {
                    home &= DetMath.length(u.x() - base.x(), u.z() - base.z()) <= HOME;
                }
                if (home || tick - plan.since() > RETREAT_FOR) { // a unit that cannot get home frees the rest
                    end(plan, tick);
                    return;
                }
                Tactics.retreat(view, budget, sink, base, script.depth().veterans(), alive, false);
            }
            default -> {
                end(plan, tick);
                return;
            }
        }
        PlanRecord next = plan.record();
        if (!next.equals(saved)) {
            state.putPlan(next);
        }
    }

    /**
     * No enemy soldier stands near the group: it burns the enemy building at the target once it is in sight, goes on
     * toward the target when its units idle short of it, and is done (true: it is sent home) once it stands at the target
     * with nothing left there.
     */
    private boolean hold(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            Base base,
            List<UnitView> alive,
            Vec2d target,
            double cx,
            double cz) {
        BuildingView spot = null;
        double best = AT_SPOT;
        for (BuildingView b : view.enemyBuildings()) {
            double d = DetMath.length(
                    b.footprint().anchorX() + b.footprint().spanX() / 2.0 - target.x(),
                    b.footprint().anchorZ() + b.footprint().spanZ() / 2.0 - target.z());
            if (d <= best && !view.is(b.template(), "Decoration")) {
                best = d;
                spot = b;
            }
        }
        if (spot != null) {
            List<Integer> going = new ArrayList<>();
            for (UnitView u : alive) {
                if (view.attackTarget(u) != spot.handle()
                        && !view.burning(u, spot.handle())
                        && !view.capturing(u, spot.handle())) {
                    going.add(u.handle());
                }
            }
            if (!going.isEmpty()) {
                budget.spend(10);
                sink.send(Seize.order(going.stream().mapToInt(Integer::intValue).toArray(), spot, false));
            }
            return false;
        }
        if (DetMath.length(cx - target.x(), cz - target.z()) <= ARRIVED) {
            List<Integer> far = new ArrayList<>();
            for (UnitView u : alive) {
                if (DetMath.length(u.x() - base.x(), u.z() - base.z()) > HOME) {
                    far.add(u.handle());
                }
            }
            if (!far.isEmpty()) {
                budget.spend(10);
                sink.send(Move.replace(
                        UnitSet.of(far.stream().mapToInt(Integer::intValue).toArray()), new Vec2d(base.x(), base.z())));
            }
            return true;
        }
        List<Integer> idle = new ArrayList<>();
        for (UnitView u : alive) {
            if (u.state() == UnitState.IDLE) {
                idle.add(u.handle());
            }
        }
        if (!idle.isEmpty()) {
            budget.spend(10);
            sink.send(AttackMove.replace(
                    UnitSet.of(idle.stream().mapToInt(Integer::intValue).toArray()), target));
        }
        return false;
    }

    /** The sortie is over: its record goes, its units are free, and the next one waits {@code every} seconds. */
    private void end(AttackPlan plan, long tick) {
        board.state().removePlan(plan.type().id());
        memory.set(Slots.LAST_SORTIE, tick + 1);
    }
}
