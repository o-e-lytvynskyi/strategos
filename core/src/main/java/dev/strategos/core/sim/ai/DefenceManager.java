package dev.strategos.core.sim.ai;

import dev.strategos.core.protocol.AllClear;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.Garrison;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.RingBell;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.DefenceLog;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.build.BuildingView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;

/**
 * The base's defence (AI-04, 04 §14): a computer player attacked (a blow on a unit or building of the last
 * {@value #ATTACK} ticks, or an enemy soldier within {@value #NEAR} blocks of its centre) commits every soldier within
 * {@value #REACH} blocks of the centre that is not wounded: at the enemy army if any stands near, else at its workers,
 * else at its buildings (army, economy, civic centre). Soldiers under {@value #WOUNDED_PERCENT} per cent health
 * walk back to the centre instead. When two distinct workers are hit within {@value #BELL_WINDOW} ticks the bell is
 * rung at the civic centre (BLD-16); {@value #QUIET} ticks with no enemy within {@value #NEAR} blocks end it with the all
 * clear. The think after an attack runs at once ({@code AiSlots.wake}), so the commit follows within the cadence;
 * a level's {@code reaction} (AI-05) holds the commit back that many ticks from the fight's first sight.
 */
final class DefenceManager implements AiModule {
    /** Ticks a blow counts as an attack going on: 10 seconds, the budget AI-04.2 gives a defence. */
    static final long ATTACK = 200;

    /** Blocks from the centre inside which an enemy is at the door, and the all clear waits on. */
    static final double NEAR = 32;

    /** Soldiers farther than this from the centre are out on a wave, not at home. */
    static final double REACH = 64;

    /** Ticks inside which two hit workers ring the bell: 5 seconds. */
    static final long BELL_WINDOW = 100;

    /** Ticks without an enemy near that end the bell: 20 seconds. */
    static final long QUIET = 400;

    /** Health under this share of the most sends a soldier home. */
    static final double WOUNDED = 0.30;

    static final int WOUNDED_PERCENT = 30;

    /** A blow on one of its own at home: where, when, and whether on a worker. */
    private record Hit(int handle, long tick, double x, double z, boolean worker) {}

    private final AiMemory memory;
    private final int reaction;

    /** A defence that commits {@code reaction} ticks after it first sees the attack (a level's reaction, AI-05). */
    DefenceManager(AiMemory memory, int reaction) {
        this.memory = memory;
        this.reaction = reaction;
    }

    /** Whether a defence is going on: a blow or an enemy soldier at home within {@value #ATTACK} ticks. */
    static boolean defending(AiMemory memory, long tick) {
        long threat = memory.get(Slots.THREAT);
        return threat != 0 && tick - (threat - 1) <= ATTACK;
    }

    @Override
    public void think(AiView view, AiBudget budget, CommandSink sink) {
        Base base = Base.of(view);
        if (base == null || budget.exhausted()) {
            return;
        }
        long tick = view.tick();
        List<Hit> blows = home(view, base);
        List<ScoutKnowledge.Target> enemies = new ArrayList<>();
        boolean soldierNear = false;
        for (ScoutKnowledge.Target e : view.enemyUnits()) {
            if (DetMath.length(e.x() - base.x(), e.z() - base.z()) <= NEAR) {
                enemies.add(e);
                soldierNear |= view.role(e) != AiView.ROLE_NONE;
            }
        }
        if (!enemies.isEmpty()) {
            memory.set(Slots.NEAR, tick + 1);
        }
        boolean hit = false;
        for (Hit b : blows) {
            hit |= tick - b.tick() <= ATTACK;
        }
        if (hit || soldierNear) {
            if (!defending(memory, tick)) {
                memory.set(Slots.ALERT_SINCE, tick + 1); // a new fight: the reaction delay runs from here
            }
            memory.set(Slots.THREAT, tick + 1);
            if (tick - (memory.get(Slots.ALERT_SINCE) - 1) >= reaction) {
                Set<Integer> held = garrison(view, budget, sink, tick);
                defend(view, budget, sink, base, blows, enemies, held);
            }
            bell(budget, sink, base, blows, tick);
        }
        allClear(budget, sink, base, enemies, tick);
    }

    /** Sends an idle army to a threat that its own faction observes near an allied civic centre. */
    static boolean assistAlly(AiView view, AiBudget budget, CommandSink sink, Base home) {
        return assistAlly(view, budget, sink, home, 0);
    }

    /** Sends an idle army (excluding any dedicated start scout) to an observed threat near an allied civic centre. */
    static boolean assistAlly(AiView view, AiBudget budget, CommandSink sink, Base home, int scoutHandle) {
        List<BuildingView> centres = view.alliedCentres();
        if (centres.isEmpty()) return false;

        List<Integer> soldiers = new ArrayList<>();
        for (UnitView unit : view.units()) {
            if (unit.handle() == scoutHandle
                    || unit.state() == UnitState.GARRISONED
                    || view.role(unit) == AiView.ROLE_NONE) continue;
            if (!view.idle(unit)) return false;
            if (view.health(unit) >= WOUNDED) soldiers.add(unit.handle());
        }
        if (soldiers.isEmpty()) return false;

        ScoutKnowledge.Target threat = null;
        double closest = Double.POSITIVE_INFINITY;
        List<ScoutKnowledge.Target> enemies = view.enemyUnits();
        for (BuildingView centre : centres) {
            var footprint = centre.footprint();
            double x = footprint.anchorX() + footprint.spanX() / 2.0;
            double z = footprint.anchorZ() + footprint.spanZ() / 2.0;
            for (ScoutKnowledge.Target enemy : enemies) {
                if (!budget.spend(1)) return false;
                if (view.role(enemy) == AiView.ROLE_NONE || DetMath.length(enemy.x() - x, enemy.z() - z) > NEAR)
                    continue;
                double distance = DetMath.length(enemy.x() - home.x(), enemy.z() - home.z());
                if (distance < closest) {
                    closest = distance;
                    threat = enemy;
                }
            }
        }
        if (threat == null || !budget.spend(10)) return false;
        var units = UnitSet.of(soldiers.stream().mapToInt(Integer::intValue).toArray());
        sink.send(AttackMove.replace(units, new Vec2d(threat.x(), threat.z())));
        return true;
    }

    /** Commits the soldiers and sends the wounded home. */
    private void defend(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            Base base,
            List<Hit> blows,
            List<ScoutKnowledge.Target> enemies,
            Set<Integer> held) {
        Vec2d centre = new Vec2d(base.x(), base.z());
        Vec2d at = scene(base, blows);
        int scout = ScoutManager.scoutHandle(memory);
        List<Integer> go = new ArrayList<>();
        List<Integer> home = new ArrayList<>();
        for (UnitView u : view.units()) {
            if (view.role(u) == AiView.ROLE_NONE
                    || held.contains(u.handle())
                    || u.state() == UnitState.GARRISONED
                    || DetMath.length(u.x() - base.x(), u.z() - base.z()) > REACH) {
                continue;
            }
            Vec2d t = u.target();
            if (view.health(u) < WOUNDED) {
                if (DetMath.length(u.x() - centre.x(), u.z() - centre.z()) > 6
                        && (t == null || DetMath.length(t.x() - centre.x(), t.z() - centre.z()) > 6)) {
                    home.add(u.handle()); // already walking home or there: left alone
                }
            } else if (u.handle() != scout
                    && view.attackTarget(u) == 0
                    && (t == null || DetMath.length(t.x() - at.x(), t.z() - at.z()) > 8)) {
                go.add(u.handle());
            }
        }
        if (!home.isEmpty() && budget.spend(10)) {
            sink.send(Move.replace(
                    UnitSet.of(home.stream().mapToInt(Integer::intValue).toArray()), centre));
        }
        if (go.isEmpty() || !budget.spend(10)) {
            return;
        }
        UnitSet set = UnitSet.of(go.stream().mapToInt(Integer::intValue).toArray());
        ScoutKnowledge.Target target = nearest(view, enemies, at, true);
        if (target != null) { // the army in range: attack-move, so each soldier takes the nearest of it
            sink.send(AttackMove.replace(set, new Vec2d(target.x(), target.z())));
            return;
        }
        target = nearest(view, enemies, at, false);
        if (target != null) { // then the economy
            sink.send(Attack.replace(set, target.handle()));
            return;
        }
        BuildingView civic = null; // then the buildings, the civic centre first
        double best = Double.POSITIVE_INFINITY;
        for (BuildingView b : view.enemyBuildings()) {
            double d = DetMath.length(
                    b.footprint().anchorX() - base.x(), b.footprint().anchorZ() - base.z());
            if (d <= NEAR + 16 && (view.isCentre(b) ? d - 1_000 : d) < best) {
                best = view.isCentre(b) ? d - 1_000 : d;
                civic = b;
            }
        }
        if (civic != null) {
            sink.send(Attack.replace(set, civic.handle()));
        } else {
            sink.send(AttackMove.replace(set, at));
        }
    }

    /** Blocks from an attacked tower or house within which units go in to garrison it (AI-08). */
    static final double GARRISON_REACH = 24;

    /**
     * AI-08: an own tower or house of the base that took a blow within {@value #ATTACK} ticks and has room is garrisoned
     * by the units nearest it (within {@value #GARRISON_REACH} blocks) that it admits: infantry a tower, workers a house.
     * Towers come first, then houses, the lower handle first; at most one building in {@value #ATTACK} ticks. Returns
     * the units sent in, which the defence leaves alone this think.
     */
    private Set<Integer> garrison(AiView view, AiBudget budget, CommandSink sink, long tick) {
        Set<Integer> sent = new TreeSet<>();
        long last = memory.get(Slots.GARRISONED);
        if (last != 0 && tick - (last - 1) < ATTACK) {
            return sent;
        }
        List<BuildingView> attacked = new ArrayList<>();
        for (DefenceLog.Blow blow : view.blows()) {
            if (tick - blow.tick() > ATTACK) {
                continue;
            }
            for (BuildingView b : view.buildings()) {
                if (b.handle() == blow.handle()
                        && b.state() == 2
                        && (view.is(b.template(), "Tower") || view.is(b.template(), "House"))
                        && !attacked.contains(b)) {
                    attacked.add(b);
                }
            }
        }
        attacked.sort(Comparator.comparingInt((BuildingView b) -> view.is(b.template(), "Tower") ? 0 : 1)
                .thenComparingInt(BuildingView::handle));
        for (BuildingView b : attacked) {
            double bx = b.footprint().anchorX() + b.footprint().spanX() / 2.0;
            double bz = b.footprint().anchorZ() + b.footprint().spanZ() / 2.0;
            List<UnitView> near = new ArrayList<>();
            for (UnitView u : view.units()) {
                if (u.state() != UnitState.GARRISONED
                        && DetMath.length(u.x() - bx, u.z() - bz) <= GARRISON_REACH
                        && view.garrisonRoom(u.handle(), b.handle()) > 0) {
                    near.add(u);
                }
            }
            if (near.isEmpty() || !budget.spend(10)) {
                continue;
            }
            near.sort(Comparator.comparingDouble((UnitView u) -> DetMath.length(u.x() - bx, u.z() - bz))
                    .thenComparingInt(UnitView::handle));
            int room = view.garrisonRoom(near.get(0).handle(), b.handle());
            int[] going = near.subList(0, Math.min(room, near.size())).stream()
                    .mapToInt(UnitView::handle)
                    .toArray();
            sink.send(new Garrison(UnitSet.of(going), b.handle()));
            memory.set(Slots.GARRISONED, tick + 1);
            for (int h : going) {
                sent.add(h);
            }
            break;
        }
        return sent;
    }

    /** The blows of the log that fell on its own within {@value #REACH} blocks of the centre; the fights of a wave far away are not the base's. */
    private static List<Hit> home(AiView view, Base base) {
        List<DefenceLog.Blow> log = view.blows();
        List<Hit> out = new ArrayList<>();
        if (log.isEmpty()) {
            return out;
        }
        for (DefenceLog.Blow b : log) {
            Hit hit = null;
            for (UnitView u : view.units()) {
                if (u.handle() == b.handle()) {
                    hit = new Hit(b.handle(), b.tick(), u.x(), u.z(), view.role(u) == AiView.ROLE_NONE);
                    break;
                }
            }
            if (hit == null) {
                for (BuildingView bv : view.buildings()) {
                    if (bv.handle() == b.handle()) {
                        hit = new Hit(
                                b.handle(),
                                b.tick(),
                                bv.footprint().anchorX() + bv.footprint().spanX() / 2.0,
                                bv.footprint().anchorZ() + bv.footprint().spanZ() / 2.0,
                                false);
                        break;
                    }
                }
            }
            if (hit != null && DetMath.length(hit.x() - base.x(), hit.z() - base.z()) <= REACH) {
                out.add(hit);
            }
        }
        return out;
    }

    /** Where the fight is: the newest blow's place, else the centre. */
    private static Vec2d scene(Base base, List<Hit> blows) {
        Hit newest = null;
        for (Hit b : blows) {
            if (newest == null
                    || b.tick() > newest.tick()
                    || (b.tick() == newest.tick() && b.handle() < newest.handle())) {
                newest = b;
            }
        }
        return newest == null ? new Vec2d(base.x(), base.z()) : new Vec2d(newest.x(), newest.z());
    }

    /** The enemy nearest {@code at}: a soldier when {@code army}, else one that is none, ties by handle. */
    private static ScoutKnowledge.@Nullable Target nearest(
            AiView view, List<ScoutKnowledge.Target> enemies, Vec2d at, boolean army) {
        ScoutKnowledge.Target best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (ScoutKnowledge.Target e : enemies) {
            if ((view.role(e) != AiView.ROLE_NONE) != army) {
                continue;
            }
            double d = DetMath.length(e.x() - at.x(), e.z() - at.z());
            if (d < bestD || (d == bestD && best != null && e.handle() < best.handle())) {
                bestD = d;
                best = e;
            }
        }
        return best;
    }

    /** Rings the bell when two workers were hit within the window and it is not already rung. */
    private void bell(AiBudget budget, CommandSink sink, Base base, List<Hit> blows, long tick) {
        if (memory.get(Slots.BELL) != 0) {
            return;
        }
        int hit = 0;
        for (Hit b : blows) {
            if (b.worker() && tick - b.tick() <= BELL_WINDOW) {
                hit++;
            }
        }
        if (hit >= 2 && budget.spend(10)) {
            sink.send(new RingBell(base.centre().handle()));
            memory.set(Slots.BELL, tick + 1);
        }
    }

    /** Ends the bell {@value #QUIET} ticks after the last enemy near. */
    private void allClear(AiBudget budget, CommandSink sink, Base base, List<ScoutKnowledge.Target> near, long tick) {
        long bell = memory.get(Slots.BELL);
        if (bell == 0 || !near.isEmpty()) {
            return;
        }
        long last = Math.max(bell, memory.get(Slots.NEAR));
        if (tick - (last - 1) >= QUIET && budget.spend(10)) {
            sink.send(new AllClear(base.centre().handle()));
            memory.set(Slots.BELL, 0);
        }
    }
}
