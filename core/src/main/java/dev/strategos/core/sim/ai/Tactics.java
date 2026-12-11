package dev.strategos.core.sim.ai;

import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.nav.MaterialKind;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A wave's fight (AI-03, M5 §2.11), thought at the bot's cadence while the wave is out. The wave is the soldiers
 * beyond {@link #home} blocks of the base. Its strength is the sum of its soldiers' worth (what they cost to train,
 * food, wood, stone and iron together) times their health fraction; the enemy's is the same sum over the enemy soldiers
 * within {@code reach} blocks of the wave's middle, plus {@code defence} when the wave stands within {@link #ARROWS}
 * of the enemy's civic centre. Below {@code retreat} times the enemy's the wave goes home, every soldier, and stays
 * out of the fight until it is there. Otherwise the melee soldiers share one target in reach, the most wounded or the
 * dearest, kept until it dies or leaves reach, so a command goes out only when the choice changes; the archers
 * stand {@code behind} blocks behind the melee line's middle toward the base, and shoot at the target when it is in
 * their range (an archer's own stance shoots whatever else comes near).
 */
public final class Tactics {
    /** Blocks from the enemy centre inside which its arrows count as defenders. */
    public static final double ARROWS = 40;

    /** Farther than this from the target an archer holding the line does not take it up. */
    static final double SHOT = 18;

    /** Within this many blocks of its base a reserved spearman counts as home. */
    public static final double HOME_RESERVE = 30;

    private static final double SLACK = 1.5;
    private static final double SETTLED = 2.5;

    private Tactics() {}

    /** How near its base a soldier is not in a wave: it stands at home. */
    public static double home(StrategyScript.Attack attack) {
        return Math.min(12, attack.muster() / 2.0);
    }

    /**
     * Thinks the wave's fight; false when no wave is out (the fight is over, the caller schedules the next wave), true
     * when the tactics took this think.
     */
    private static final double ARROWS_FRONT = 16;

    public static boolean fight(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            AiMemory memory,
            Base base,
            StrategyScript script,
            List<UnitView> soldiers) {
        return fight(
                view,
                budget,
                sink,
                memory,
                base,
                script,
                soldiers,
                script.battle().retreat());
    }

    /** As {@link #fight}, the wave falling back below {@code retreat} (its plan type's threshold) of the enemy's strength. */
    public static boolean fight(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            AiMemory memory,
            Base base,
            StrategyScript script,
            List<UnitView> soldiers,
            double retreat) {
        StrategyScript.Battle battle = script.battle();
        double home = home(script.attack());
        List<UnitView> wave = new ArrayList<>();
        double cx = 0;
        double cz = 0;
        for (UnitView u : soldiers) {
            if (DetMath.length(u.x() - base.x(), u.z() - base.z()) > home) {
                wave.add(u);
                cx += u.x();
                cz += u.z();
            }
        }
        if (wave.isEmpty() || straggling(script, base, wave)) {
            memory.set(Slots.FIGHT, 0);
            memory.set(Slots.FOCUS, 0);
            memory.set(Slots.CLEAR, 0);
            return false;
        }
        cx /= wave.size();
        cz /= wave.size();
        budget.spend(wave.size());
        // the enemy near the wave, and the strengths
        List<ScoutKnowledge.Target> near = new ArrayList<>();
        double enemy = 0;
        for (ScoutKnowledge.Target e : view.enemyUnits()) {
            if (view.role(e) != AiView.ROLE_NONE && DetMath.length(e.x() - cx, e.z() - cz) <= battle.reach()) {
                near.add(e);
                enemy += view.worth(e) * view.health(e);
            }
        }
        budget.spend(near.size());
        boolean arrived = base.enemy() != null && DetMath.length(base.enemyX() - cx, base.enemyZ() - cz) <= ARROWS;
        if (arrived) {
            enemy += battle.defence();
        }
        double own = 0;
        for (UnitView u : wave) {
            own += view.worth(u) * view.health(u);
        }
        long state = memory.get(Slots.FIGHT);
        memory.set(Slots.CLEAR, state != 2 && arrived && near.isEmpty() ? 1 : 0);
        if (state == 2 || (retreat > 0 && enemy > 0 && own < retreat * enemy)) {
            retreat(view, budget, sink, memory, base, script.depth().veterans(), wave, state != 2);
            return true;
        }
        if (battle.fights()) {
            List<UnitView> fighting = wave;
            if (March.holding(script, base, wave, near)) { // AI-09: a formation on its march is left to walk
                fighting = new ArrayList<>(wave);
                fighting.removeIf(u -> view.formation(u) != 0);
            }
            if (!fighting.isEmpty()) {
                engage(view, budget, sink, memory, base, battle, fighting, near);
            }
            Charge.use(
                    view,
                    budget,
                    sink,
                    script.depth().charge(),
                    wave,
                    near); // after the orders: it goes in front of them
        }
        return true;
    }

    /**
     * QA-12: the wave is a few idle stragglers, fewer than half an attack's minimum and none near the enemy's centre or
     * in a fight: it is over. One soldier stuck 20 blocks from home would else hold the fight state for good, and no
     * wave would form again.
     */
    private static boolean straggling(StrategyScript script, Base base, List<UnitView> wave) {
        if (wave.size() * 2 >= script.attack().min()) {
            return false;
        }
        for (UnitView u : wave) {
            if (u.state() != UnitState.IDLE
                    || DetMath.length(u.x() - base.enemyX(), u.z() - base.enemyZ())
                            <= script.battle().reach()) {
                return false;
            }
        }
        return true;
    }

    /**
     * The wave goes home. With the script's veterans on (AI-09) the ranked soldiers are pulled back first: the first think
     * of a retreat orders only them, the rest of the wave holding the line a think longer, unless none is ranked.
     */
    private static void retreat(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            AiMemory memory,
            Base base,
            Depth.Veterans veterans,
            List<UnitView> wave,
            boolean first) {
        retreat(view, budget, sink, base, veterans, wave, first);
        memory.set(Slots.FIGHT, 2);
        memory.set(Slots.FOCUS, 0);
        if (first) {
            memory.set(Slots.RETREATS, memory.get(Slots.RETREATS) + 1);
        }
    }

    /**
     * Orders {@code group} home, veterans first as above ({@code first}: this is the first think of the retreat). Every
     * plan type falls back through this (AI-12); the wave keeps its own state in the memory.
     */
    public static void retreat(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            Base base,
            Depth.Veterans veterans,
            List<UnitView> group,
            boolean first) {
        Vec2d home = new Vec2d(base.x(), base.z());
        List<Integer> going = new ArrayList<>();
        boolean ranked = false;
        if (first && veterans.on()) {
            for (UnitView u : group) {
                ranked |= veterans.veteran(view.rank(u));
            }
        }
        for (UnitView u : group) {
            Vec2d t = u.target();
            if ((!first || !ranked || veterans.veteran(view.rank(u)))
                    && (t == null || DetMath.length(t.x() - home.x(), t.z() - home.z()) > SETTLED)) {
                going.add(u.handle());
            }
        }
        if (!going.isEmpty()) {
            budget.spend(10);
            sink.send(Move.replace(
                    UnitSet.of(going.stream().mapToInt(Integer::intValue).toArray()), home));
        }
    }

    private static void engage(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            AiMemory memory,
            Base base,
            StrategyScript.Battle battle,
            List<UnitView> wave,
            List<ScoutKnowledge.Target> near) {
        List<UnitView> melee = new ArrayList<>();
        List<UnitView> ranged = new ArrayList<>();
        double mx = 0;
        double mz = 0;
        for (UnitView u : wave) {
            if (view.role(u) == AiView.ROLE_ARCHER && battle.behind() > 0) {
                ranged.add(u);
            } else {
                melee.add(u);
                mx += u.x();
                mz += u.z();
            }
        }
        if (melee.isEmpty()) { // nothing to stand behind: the archers fight as the line
            melee.addAll(ranged);
            ranged.clear();
            for (UnitView u : melee) {
                mx += u.x();
                mz += u.z();
            }
        }
        mx /= melee.size();
        mz /= melee.size();
        ScoutKnowledge.@Nullable Target focus =
                battle.focus().equals(StrategyScript.Battle.OFF) ? null : pick(view, memory, battle, near, mx, mz);
        int target = focus == null ? 0 : focus.handle();
        memory.set(Slots.FOCUS, target == 0 ? 0 : target + 1L);
        // the melee line: one target, or back to the march when none stands in reach
        BuildingView centre = base.enemy();
        if (centre == null && near.isEmpty() && sweep(view, budget, sink, memory, base, wave)) {
            return;
        }
        List<Integer> orders = new ArrayList<>();
        List<Integer> marching = new ArrayList<>();
        Vec2d front = front(base);
        for (UnitView u : melee) {
            int t = view.attackTarget(u);
            if (target != 0) {
                if (t != target) {
                    orders.add(u.handle());
                }
            } else if (near.isEmpty() && view.is(u.template(), "Infantry")) {
                if (t == 0) { // the way is clear: those that can burn a building go for the centre
                    orders.add(u.handle());
                }
            } else if (t == 0 && !arrived(u, front)) { // the others attack-move to its front and hold there
                marching.add(u.handle());
            }
        }
        if (!orders.isEmpty()) {
            int goal = target != 0 ? target : centre == null ? 0 : centre.handle();
            if (goal != 0) {
                budget.spend(10);
                sink.send(Attack.replace(
                        UnitSet.of(orders.stream().mapToInt(Integer::intValue).toArray()), goal));
            }
        }
        if (!marching.isEmpty()) {
            budget.spend(10);
            sink.send(AttackMove.replace(
                    UnitSet.of(marching.stream().mapToInt(Integer::intValue).toArray()), front));
        }
        if (ranged.isEmpty()) {
            return;
        }
        if (near.isEmpty()) { // nothing to stand behind a line from: the archers march on to the front with the rest
            List<Integer> marchers = new ArrayList<>();
            for (UnitView u : ranged) {
                Vec2d t = u.target();
                if (!arrived(u, front)
                        && (t == null || DetMath.length(t.x() - front.x(), t.z() - front.z()) > SETTLED)) {
                    marchers.add(u.handle());
                }
            }
            if (!marchers.isEmpty()) {
                budget.spend(10);
                sink.send(AttackMove.replace(
                        UnitSet.of(marchers.stream().mapToInt(Integer::intValue).toArray()), front));
            }
            return;
        }
        // the archers: a step behind the line, taking the target up when it is in their range
        double dx = base.x() - mx;
        double dz = base.z() - mz;
        double d = Math.max(1, DetMath.length(dx, dz));
        double ux = dx / d;
        double uz = dz / d;
        Vec2d hold = new Vec2d(mx + ux * battle.behind(), mz + uz * battle.behind());
        List<Integer> back = new ArrayList<>();
        List<Integer> shoot = new ArrayList<>();
        for (UnitView u : ranged) {
            boolean forward = (u.x() - hold.x()) * ux + (u.z() - hold.z()) * uz < -SLACK;
            Vec2d t = u.target();
            if (forward) {
                if (t == null || DetMath.length(t.x() - hold.x(), t.z() - hold.z()) > SETTLED) {
                    back.add(u.handle());
                }
            } else if (focus != null
                    && view.attackTarget(u) != target
                    && DetMath.length(focus.x() - u.x(), focus.z() - u.z()) <= SHOT) {
                shoot.add(u.handle());
            }
        }
        if (!back.isEmpty()) {
            budget.spend(10);
            sink.send(Move.replace(
                    UnitSet.of(back.stream().mapToInt(Integer::intValue).toArray()), hold));
        }
        if (!shoot.isEmpty()) {
            budget.spend(10);
            sink.send(Attack.replace(
                    UnitSet.of(shoot.stream().mapToInt(Integer::intValue).toArray()), target));
        }
    }

    /** The most resource nodes a sweep visits before it starts over, and how far from the enemy's start they lie. */
    static final int SWEEP_NODES = 40;

    static final double SWEEP_REACH = 160;

    /**
     * The live nodes within {@value #SWEEP_REACH} blocks of the enemy's start that a worker could be gathering at,
     * the nearest to it first, at most {@value #SWEEP_NODES}: where a sweep looks for what is left of the enemy.
     */
    private static List<NodeView> sweepNodes(AiView view, Base base) {
        List<NodeView> out = new ArrayList<>();
        for (NodeView n : view.nodes()) {
            if (n.amount() > 0
                    && n.kind() != MaterialKind.CROP
                    && n.kind() != MaterialKind.CARCASS
                    && n.kind() != MaterialKind.FISH
                    && DetMath.length(n.anchorX() - base.enemyX(), n.anchorZ() - base.enemyZ()) <= SWEEP_REACH) {
                out.add(n);
            }
        }
        out.sort((a, b) -> {
            double da = DetMath.length(a.anchorX() - base.enemyX(), a.anchorZ() - base.enemyZ());
            double db = DetMath.length(b.anchorX() - base.enemyX(), b.anchorZ() - base.enemyZ());
            return da != db ? Double.compare(da, db) : Integer.compare(a.id(), b.id());
        });
        return out.size() > SWEEP_NODES ? new ArrayList<>(out.subList(0, SWEEP_NODES)) : out;
    }

    /** The eight directions of a sweep's waypoints, as (x, z) of a unit vector: east, then round by 45 degrees. */
    private static Vec2d compass(int k) {
        double r = 0.7071;
        return switch (k) {
            case 0 -> new Vec2d(1, 0);
            case 1 -> new Vec2d(r, r);
            case 2 -> new Vec2d(0, 1);
            case 3 -> new Vec2d(-r, r);
            case 4 -> new Vec2d(-1, 0);
            case 5 -> new Vec2d(-r, -r);
            case 6 -> new Vec2d(0, -1);
            default -> new Vec2d(r, -r);
        };
    }

    /** Blocks between a sweep's rings round the enemy's start. */
    static final double RING = 22;

    /**
     * QA-12: once the wave stands at the enemy's start and nothing of the enemy is in sight, it attack-moves from
     * waypoint to waypoint on rings round the start (eight a ring, three rings, over again), so what is left of the
     * enemy's buildings and units comes into sight and conquest can finish. True when it sent the wave on.
     */
    private static boolean sweep(
            AiView view, AiBudget budget, CommandSink sink, AiMemory memory, Base base, List<UnitView> wave) {
        int idle = 0;
        for (UnitView u : wave) {
            if (u.state() == UnitState.IDLE) {
                idle++;
            }
        }
        if (idle * 5 < wave.size() * 4) {
            return false; // still on its way, or fighting
        }
        boolean seen = false; // one of ours stands where it would see the centre
        for (UnitView u : wave) {
            seen |= DetMath.length(u.x() - base.enemyX(), u.z() - base.enemyZ()) <= Base.SIGHT;
        }
        if (!seen) { // look first: the centre may stand, out of sight
            budget.spend(10);
            sink.send(AttackMove.replace(
                    UnitSet.of(wave.stream().mapToInt(UnitView::handle).toArray()),
                    new Vec2d(base.enemyX(), base.enemyZ())));
            return true;
        }
        long k = memory.get(Slots.SWEEP);
        double x;
        double z;
        List<NodeView> places = sweepNodes(view, base);
        if (places.isEmpty()) {
            Vec2d dir = compass((int) (k % 8));
            double radius = RING * (1 + (k / 8) % 3);
            x = Math.max(4, Math.min(view.bounds().sizeX() - 4, base.enemyX() + dir.x() * radius));
            z = Math.max(4, Math.min(view.bounds().sizeZ() - 4, base.enemyZ() + dir.z() * radius));
        } else { // the enemy's last workers are at a resource: the nearest of them first, then on
            NodeView n = places.get((int) (k % places.size()));
            x = n.anchorX();
            z = n.anchorZ();
        }
        memory.set(Slots.SWEEP, k + 1);
        budget.spend(10);
        sink.send(AttackMove.replace(
                UnitSet.of(wave.stream().mapToInt(UnitView::handle).toArray()), new Vec2d(x, z)));
        return true;
    }

    /** Where a wave attack-moves to: {@value #ARROWS_FRONT} blocks from the enemy centre, toward our own. */
    public static Vec2d front(Base base) {
        double dx = base.x() - base.enemyX();
        double dz = base.z() - base.enemyZ();
        double d = Math.max(1, DetMath.length(dx, dz));
        return new Vec2d(base.enemyX() + dx / d * ARROWS_FRONT, base.enemyZ() + dz / d * ARROWS_FRONT);
    }

    private static boolean arrived(UnitView u, Vec2d front) {
        return DetMath.length(u.x() - front.x(), u.z() - front.z()) <= 2 * ARROWS_FRONT;
    }

    /** The target kept from the last think if it still stands in reach, else the policy's pick among {@code near}. */
    private static ScoutKnowledge.@Nullable Target pick(
            AiView view,
            AiMemory memory,
            StrategyScript.Battle battle,
            List<ScoutKnowledge.Target> near,
            double mx,
            double mz) {
        int kept = (int) memory.get(Slots.FOCUS) - 1;
        ScoutKnowledge.Target best = null;
        boolean value = battle.focus().equals(StrategyScript.Battle.VALUE);
        for (ScoutKnowledge.Target e : near) {
            if (e.handle() == kept) {
                return e;
            }
            if (best == null || better(view, value, e, best, mx, mz)) {
                best = e;
            }
        }
        return best;
    }

    /** Whether {@code a} beats {@code b}: the lower health fraction, or the higher worth; then the nearer; then the handle. */
    private static boolean better(
            AiView view, boolean value, ScoutKnowledge.Target a, ScoutKnowledge.Target b, double mx, double mz) {
        double ha = view.health(a);
        double hb = view.health(b);
        double wa = view.worth(a);
        double wb = view.worth(b);
        if (value ? wa != wb : ha != hb) {
            return value ? wa > wb : ha < hb;
        }
        if (value && ha != hb) {
            return ha < hb;
        }
        double da = DetMath.length(a.x() - mx, a.z() - mz);
        double db = DetMath.length(b.x() - mx, b.z() - mz);
        return da != db ? da < db : a.handle() < b.handle();
    }
}
