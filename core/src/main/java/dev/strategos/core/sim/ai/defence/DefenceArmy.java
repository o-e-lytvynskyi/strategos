package dev.strategos.core.sim.ai.defence;

import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.CommandSink;
import dev.strategos.core.sim.ai.ScoutKnowledge;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.Alerts;
import dev.strategos.core.sim.ai.board.ArmyRecord;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.CounterOffer;
import dev.strategos.core.sim.ai.board.Threat;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.replicate.BuildingMemory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;

/**
 * The defence armies of one think (M11 AI-13, §2.6): one saved {@link ArmyRecord} per {@link Threat}. Each think the
 * armies take the threats (the nearest within {@value #MATCH} blocks of where they last stood), a threat nobody has
 * gets a new army while fewer than {@link AiState#MAX_ARMIES} stand, and an army whose threat has not been seen for
 * {@value #DISBAND} ticks is disbanded: its units are released with no order, and when they beat the threat off with
 * a margin over what remains of it they are offered for a counter-attack. A matched army past the level's reaction
 * commits the soldiers nearest the threat until their strength (worth times health) reaches ratio times the threat's,
 * and orders them at it. A wounded unit leaves its army.
 */
final class DefenceArmy {
    /** Blocks from an army's last threat point within which it takes a threat. */
    static final double MATCH = 48;

    /** Ticks without a threat to answer after which an army is disbanded. */
    static final long DISBAND = 100;

    /** Blocks from the home centre within which the home base's own defence answers a threat. */
    static final double HOME_REACH = 64;

    /** Blocks from the threat within which a soldier may be committed. */
    static final double REACH = 128;

    /** An army and the threat it answers this think; null when none is in sight. */
    private record Pairing(ArmyRecord army, @Nullable Threat threat) {}

    /** What a think of the armies left for the manager: whether one was past its reaction, and the wounded who left. */
    record Outcome(boolean active, Set<Integer> wounded, List<Threat> committed) {}

    private final AiView view;
    private final AiBudget budget;
    private final CommandSink sink;
    private final Blackboard board;
    private final StrategyScript script;
    private final int reaction;
    private final long alertSince;
    private final int home;

    /**
     * The armies of a think. A level's {@code reaction} runs from the later of an army's raising and {@code alertSince},
     * the tick the base's current fight began (a blow, or an enemy soldier at the centre; 0 while none): a level that reacts
     * slowly does not act on a threat before the fight it is slow to notice. {@code home} is the handle of the home
     * base's civic centre.
     */
    DefenceArmy(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            Blackboard board,
            StrategyScript script,
            int reaction,
            long alertSince,
            int home) {
        this.view = view;
        this.budget = budget;
        this.sink = sink;
        this.board = board;
        this.script = script;
        this.reaction = reaction;
        this.alertSince = alertSince;
        this.home = home;
    }

    /** The army ids' threats: each army, in id order, takes the nearest threat not yet taken; the rest get new armies. */
    private static List<Pairing> match(List<ArmyRecord> armies, List<Threat> threats, long tick) {
        List<Pairing> out = new ArrayList<>();
        boolean[] taken = new boolean[threats.size()];
        for (ArmyRecord a : armies) {
            int best = -1;
            double bestD = MATCH;
            for (int j = 0; j < threats.size(); j++) {
                double d = DetMath.length(
                        threats.get(j).x() - a.threatX(), threats.get(j).z() - a.threatZ());
                if (!taken[j] && d <= bestD && (best < 0 || d < bestD)) {
                    best = j;
                    bestD = d;
                }
            }
            if (best >= 0) {
                taken[best] = true;
            }
            out.add(new Pairing(a, best >= 0 ? threats.get(best) : null));
        }
        for (int j = 0; j < threats.size() && out.size() < AiState.MAX_ARMIES; j++) {
            if (!taken[j]) {
                int id = 1;
                while (idUsed(out, id)) {
                    id++;
                }
                Threat t = threats.get(j);
                out.add(new Pairing(
                        new ArmyRecord(id, t.x(), t.z(), t.strength(), List.of(), tick, tick, List.of()), t));
            }
        }
        out.sort(Comparator.comparingInt(p -> p.army().id()));
        return out;
    }

    private static boolean idUsed(List<Pairing> pairs, int id) {
        for (Pairing p : pairs) {
            if (p.army().id() == id) {
                return true;
            }
        }
        return false;
    }

    /** Runs the armies against {@code threats}; {@code held} are the units sent into a building this think. */
    Outcome run(List<Threat> all, Set<Integer> held) {
        long tick = view.tick();
        List<Threat> threats = new ArrayList<>();
        for (Threat t : all) {
            if (answers(t)) {
                threats.add(t);
            }
        }
        AiState state = board.state();
        List<Pairing> pairs = match(state.armies(), threats, tick);
        Map<Integer, UnitView> units = new TreeMap<>();
        for (UnitView u : view.units()) {
            units.put(u.handle(), u);
        }
        Map<Integer, ScoutKnowledge.Target> seen = new TreeMap<>();
        for (ScoutKnowledge.Target e : view.enemyUnits()) {
            seen.put(e.handle(), e);
        }
        Set<Integer> taken = new TreeSet<>();
        for (Pairing p : pairs) {
            taken.addAll(p.army().members());
        }
        Pool pool = new Pool(units, taken, held);
        Set<Integer> wounded = new TreeSet<>();
        boolean active = false;
        List<Threat> committed = new ArrayList<>();
        StrategyScript.Defence rules = script.defence();
        for (Pairing p : pairs) {
            ArmyRecord a = p.army();
            Threat t = p.threat();
            List<Integer> keep = new ArrayList<>();
            double own = 0;
            for (int h : a.members()) {
                UnitView u = units.get(h);
                if (u == null || u.state() == UnitState.GARRISONED || view.garrisoning(u) || held.contains(h)) {
                    continue;
                }
                if (view.health(u) < Alerts.WOUNDED) {
                    wounded.add(h);
                    continue;
                }
                keep.add(h);
                own += view.worth(u) * view.health(u);
            }
            if (t == null) {
                if (tick - a.seen() >= DISBAND) {
                    state.removeArmy(a.id());
                    counter(a, keep, own, seen);
                } else {
                    save(a, a.threatX(), a.threatZ(), a.threat(), keep, a.since(), a.seen(), a.foes());
                }
                continue;
            }
            long since = a.since();
            boolean past = tick - Math.max(since, alertSince) >= reaction;
            if (past) {
                committed.add(t);
            }
            if (past) {
                active = true;
                int before = keep.size();
                double target = (t.ally() ? rules.allyRatio() : rules.ratio()) * t.strength() / 1_000.0;
                if (own + 1e-6 < target) {
                    own = pool.fill(keep, pool.free, own, target, t);
                }
                if (own + 1e-6 < target && stakes(t)) { // the base's value is at stake: plans not yet out give units up
                    pool.fill(keep, pool.home, own, target, t);
                }
                order(new ArrayList<>(keep.subList(before, keep.size())), seen, t);
            }
            keep.sort(Integer::compare);
            List<Integer> foes =
                    t.members().size() > ArmyRecord.MEMBERS ? t.members().subList(0, ArmyRecord.MEMBERS) : t.members();
            save(a, t.x(), t.z(), t.strength(), keep, since, tick, foes);
        }
        return new Outcome(active, wounded, committed);
    }

    /**
     * Whether the armies answer the threat: the home base's defence ({@code DefenceManager}) meets what comes within
     * {@value #HOME_REACH} blocks of the home centre as it always did, so the armies take what it never did: a threat in
     * an ally's land, and one whose soldiers stand within {@value Alerts#NEAR} blocks of another civic centre of ours. A
     * threat out in our land that has not come to a door is no army's (met at once it draws the soldiers from their waves
     * for an enemy that has not come).
     */
    private boolean answers(Threat t) {
        double hx = Double.NaN;
        double hz = Double.NaN;
        for (BuildingView b : view.buildings()) {
            if (b.handle() == home) {
                hx = b.footprint().anchorX() + b.footprint().spanX() / 2.0;
                hz = b.footprint().anchorZ() + b.footprint().spanZ() / 2.0;
            }
        }
        if (!Double.isNaN(hx) && DetMath.length(hx - t.x(), hz - t.z()) <= HOME_REACH) {
            return false;
        }
        if (t.ally()) {
            return true;
        }
        for (BuildingView b : view.buildings()) {
            if (b.state() == 2
                    && view.isCentre(b)
                    && b.handle() != home
                    && t.soldiers() > 0
                    && DetMath.length(
                                    b.footprint().anchorX() + b.footprint().spanX() / 2.0 - t.x(),
                                    b.footprint().anchorZ() + b.footprint().spanZ() / 2.0 - t.z())
                            <= Alerts.NEAR) {
                return true;
            }
        }
        return false;
    }

    private void save(
            ArmyRecord was,
            int x,
            int z,
            long threat,
            List<Integer> members,
            long since,
            long seenAt,
            List<Integer> foes) {
        ArmyRecord next = new ArmyRecord(was.id(), x, z, threat, members, since, seenAt, foes);
        if (!next.equals(was) || !board.state().armies().contains(was)) {
            board.state().putArmy(next);
        }
    }

    /** Whether a base's centre stands within {@code Alerts.NEAR + 16} of the threat: what is there is worth plans' units. */
    private boolean stakes(Threat t) {
        for (BuildingView b : view.buildings()) {
            if (b.state() == 2
                    && view.isCentre(b)
                    && DetMath.length(
                                    b.footprint().anchorX() + b.footprint().spanX() / 2.0 - t.x(),
                                    b.footprint().anchorZ() + b.footprint().spanZ() / 2.0 - t.z())
                            <= Alerts.NEAR + 16) {
                return true;
            }
        }
        return false;
    }

    /**
     * The soldiers an army may take. {@code free} are own soldiers in no army or plan, {@code home} those of the plans
     * that have not left; neither holds the scout, a wounded or garrisoned unit, or one sent into a building this think.
     */
    private final class Pool {
        final List<UnitView> free = new ArrayList<>();
        final List<UnitView> home = new ArrayList<>();
        private final Set<Integer> taken;

        Pool(Map<Integer, UnitView> units, Set<Integer> taken, Set<Integer> held) {
            this.taken = taken;
            Set<Integer> planned = board.planned();
            Set<Integer> atHome = board.plannedAtHome();
            int scout = board.scoutHandle();
            for (UnitView u : view.units()) {
                int h = u.handle();
                if (view.role(u) == AiView.ROLE_NONE
                        || h == scout
                        || taken.contains(h)
                        || held.contains(h)
                        || u.state() == UnitState.GARRISONED
                        || view.garrisoning(u)
                        || u.state() == UnitState.COMBAT // a soldier in a fight is left to it, not pulled off it
                        || view.health(u) < Alerts.WOUNDED) {
                    continue;
                }
                if (!planned.contains(h)) {
                    free.add(u);
                } else if (atHome.contains(h)) {
                    home.add(u);
                }
            }
            budget.spend(AiBudget.listing(units.size()));
        }

        /** Adds from {@code from}, nearest the threat first, until {@code target}; the strength then. */
        double fill(List<Integer> keep, List<UnitView> from, double own, double target, Threat t) {
            List<UnitView> near = new ArrayList<>();
            for (UnitView u : from) {
                if (!taken.contains(u.handle()) && DetMath.length(u.x() - t.x(), u.z() - t.z()) <= REACH) {
                    near.add(u);
                }
            }
            near.sort(Comparator.comparingDouble((UnitView u) -> DetMath.length(u.x() - t.x(), u.z() - t.z()))
                    .thenComparingInt(UnitView::handle));
            double strength = own;
            for (int k = 0; k < near.size() && strength + 1e-6 < target; k++) {
                UnitView u = near.get(k);
                taken.add(u.handle());
                keep.add(u.handle());
                strength += view.worth(u) * view.health(u);
            }
            return strength;
        }
    }

    /** Sends the soldiers just committed at the threat's nearest soldier, else at its nearest unit. */
    private void order(List<Integer> added, Map<Integer, ScoutKnowledge.Target> seen, Threat t) {
        Vec2d at = new Vec2d(t.x(), t.z());
        ScoutKnowledge.Target soldier = nearest(seen, t, at, true);
        ScoutKnowledge.Target any = soldier != null ? soldier : nearest(seen, t, at, false);
        Vec2d aim = any == null ? at : new Vec2d(any.x(), any.z());
        // only the soldiers just committed are sent: one already on its way is left to fight (an order sent again drops
        // the fight it is in), and one idle again has done what it was sent for. Sent again, they held two first-loop
        // bots from ever finishing one another (stalemates in 3 seeds of 10).
        List<Integer> go = new ArrayList<>(added);
        if (go.isEmpty() || !budget.spend(10)) {
            return;
        }
        UnitSet set = UnitSet.of(go.stream().mapToInt(Integer::intValue).toArray());
        sink.send(soldier == null && any != null ? Attack.replace(set, any.handle()) : AttackMove.replace(set, aim));
    }

    private ScoutKnowledge.@Nullable Target nearest(
            Map<Integer, ScoutKnowledge.Target> seen, Threat t, Vec2d at, boolean soldiers) {
        ScoutKnowledge.Target best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (int h : t.members()) { // ascending: a tie keeps the lower handle
            ScoutKnowledge.Target e = seen.get(h);
            if (e == null || (view.role(e) != AiView.ROLE_NONE) != soldiers) {
                continue;
            }
            double d = DetMath.length(e.x() - at.x(), e.z() - at.z());
            if (d < bestD) {
                bestD = d;
                best = e;
            }
        }
        return best;
    }

    /**
     * The army's threat is gone: when its living units are at least {@code counter} times the strength of the threat's
     * units still seen, and an enemy building is known (through fog too) to go for, they are offered as a counter-attack.
     */
    private void counter(ArmyRecord a, List<Integer> alive, double own, Map<Integer, ScoutKnowledge.Target> seen) {
        StrategyScript.Plans.Raid raid = script.plans().raid();
        double margin = script.defence().counter();
        if (margin <= 0 || !script.plans().raids() || alive.size() < raid.min() || board.counterOffer() != null) {
            return;
        }
        double left = 0;
        for (int h : a.foes()) {
            ScoutKnowledge.Target e = seen.get(h);
            if (e != null) {
                left += view.worth(e) * view.health(e);
            }
        }
        if (own + 1e-6 < margin * left) {
            return;
        }
        Vec2d goal = nearestBuilding(a.threatX(), a.threatZ());
        if (goal == null) {
            return;
        }
        List<Integer> go = new ArrayList<>(alive);
        go.sort(Integer::compare);
        board.offerCounter(
                new CounterOffer(go.subList(0, Math.min(go.size(), raid.max())), (int) Math.floor(goal.x()), (int)
                        Math.floor(goal.z())));
    }

    /** The enemy building nearest ({@code x}, {@code z}), in sight or remembered; null when none is known. */
    private @Nullable Vec2d nearestBuilding(int x, int z) {
        TreeMap<Integer, Vec2d> known = new TreeMap<>();
        for (BuildingMemory.Seen s : view.rememberedEnemyBuildings()) {
            if (!view.is(s.template(), "Decoration")) {
                known.put(s.handle(), new Vec2d(s.x() + s.spanX() / 2.0, s.z() + s.spanZ() / 2.0));
            }
        }
        for (BuildingView b : view.enemyBuildings()) {
            if (!view.is(b.template(), "Decoration")) {
                known.put(
                        b.handle(),
                        new Vec2d(
                                b.footprint().anchorX() + b.footprint().spanX() / 2.0,
                                b.footprint().anchorZ() + b.footprint().spanZ() / 2.0));
            }
        }
        Vec2d best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (Vec2d v : known.values()) {
            double d = DetMath.length(v.x() - x, v.z() - z);
            if (d < bestD) {
                bestD = d;
                best = v;
            }
        }
        return best;
    }
}
