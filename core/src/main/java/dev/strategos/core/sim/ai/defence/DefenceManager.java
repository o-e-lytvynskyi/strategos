package dev.strategos.core.sim.ai.defence;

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
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiModule;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.Base;
import dev.strategos.core.sim.ai.CommandSink;
import dev.strategos.core.sim.ai.ScoutKnowledge;
import dev.strategos.core.sim.ai.Slots;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.board.Alerts;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.Threat;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.garrison.Bell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;

/**
 * The base's defence (AI-04, 04 §14; M11 AI-13). The home base is defended as it always was: a computer player attacked
 * (a blow on a unit or building of the last {@value Alerts#ATTACK} ticks, or an enemy soldier within {@value Alerts#NEAR}
 * blocks of its centre) commits every soldier within {@value #REACH} blocks of the centre that is not wounded, at the
 * enemy army if any stands near, else its workers, else its buildings; the wounded walk back to the centre. Two distinct
 * workers hit within {@value #BELL_WINDOW} ticks ring the bell at the civic centre (BLD-16), and {@value #QUIET} ticks with
 * no enemy near end it with the all clear. A level's {@code reaction} (AI-05) holds the commit back that many ticks from
 * the fight's first sight. A blow on an own tower or house sends units in to garrison it (AI-08).
 *
 * <p>The defence armies ({@link DefenceArmy}) cover what the home defence never did: each think finds the threats
 * ({@link ThreatJob}) and answers those in an ally's land, or at the door of another own civic centre, with the soldiers
 * nearest them until their strength is {@code defence.ratio} times the threat's (the ally ratio in an ally's land). A
 * threat of {@code defence.raidSoldiers} enemy soldiers within {@link Bell#REACH} blocks of such a centre rings its bell
 * (AI-13.2); that bell ends {@value #QUIET} ticks after the last threat within {@link Bell#REACH} of it.
 */
public final class DefenceManager implements AiModule {
    /** Soldiers farther than this from the centre are out on a wave, not at home. */
    static final double REACH = 64;

    /** Ticks inside which two hit workers ring the bell: 5 seconds. */
    static final long BELL_WINDOW = 100;

    /** Ticks without an enemy near that end the bell: 20 seconds. */
    static final long QUIET = 400;

    /** A blow on one of its own at home: where, when, and whether on a worker. */
    private record Hit(int handle, long tick, double x, double z, boolean worker) {}

    /** A civic centre: its handle and middle. */
    private record Centre(int handle, double x, double z) {}

    private final StrategyScript script;
    private final AiMemory memory;
    private final Blackboard board;
    private final int reaction;

    /** A defence playing {@code script} that commits {@code reaction} ticks after it first sees the threat (a level's reaction, AI-05). */
    public DefenceManager(StrategyScript script, AiMemory memory, int reaction, Blackboard board) {
        this.script = script;
        this.memory = memory;
        this.board = board;
        this.reaction = reaction;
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
            if (DetMath.length(e.x() - base.x(), e.z() - base.z()) <= Alerts.NEAR) {
                enemies.add(e);
                soldierNear |= view.role(e) != AiView.ROLE_NONE;
            }
        }
        if (!enemies.isEmpty()) {
            memory.set(Slots.NEAR, tick + 1);
        }
        boolean hit = false;
        for (Hit b : blows) {
            hit |= tick - b.tick() <= Alerts.ATTACK;
        }
        Set<Integer> held = new TreeSet<>();
        if (hit || soldierNear) {
            if (!board.defending()) {
                memory.set(Slots.ALERT_SINCE, tick + 1); // a new fight: the reaction delay runs from here
            }
            memory.set(Slots.THREAT, tick + 1);
            if (tick - (memory.get(Slots.ALERT_SINCE) - 1) >= reaction) {
                held = garrison(view, budget, sink, tick);
                defend(view, budget, sink, base, blows, enemies, held);
            }
            bell(budget, sink, base, blows, tick);
        }
        // the armies: what the home defence above never met (an ally's land, the door of another centre of ours)
        List<Threat> threats = ThreatJob.run(view, budget);
        board.publishThreats(threats);
        DefenceArmy.Outcome armies = new DefenceArmy(
                        view,
                        budget,
                        sink,
                        board,
                        script,
                        reaction,
                        board.defending() ? memory.get(Slots.ALERT_SINCE) - 1 : 0,
                        base.centre().handle())
                .run(threats, held);
        if (!armies.wounded().isEmpty()) {
            sendHome(view, budget, sink, armies.wounded(), held);
        }
        raidBell(budget, sink, view, base, armies.committed(), tick);
        allClear(view, budget, sink, base, enemies, threats, tick);
    }

    /** The civic centres of the player that stand finished, by handle. */
    private static List<Centre> centres(AiView view) {
        List<Centre> out = new ArrayList<>();
        for (BuildingView b : view.buildings()) {
            if (b.state() == 2 && view.isCentre(b)) {
                out.add(new Centre(
                        b.handle(),
                        b.footprint().anchorX() + b.footprint().spanX() / 2.0,
                        b.footprint().anchorZ() + b.footprint().spanZ() / 2.0));
            }
        }
        out.sort(Comparator.comparingInt(Centre::handle));
        return out;
    }

    /** The centre nearest ({@code x}, {@code z}), the lower handle on a tie; null with none. */
    private static @Nullable Centre nearest(List<Centre> centres, double x, double z) {
        Centre best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (Centre c : centres) {
            double d = DetMath.length(c.x() - x, c.z() - z);
            if (d < bestD) {
                bestD = d;
                best = c;
            }
        }
        return best;
    }

    /** Sends the soldiers that left an army wounded to the nearest civic centre. */
    private void sendHome(AiView view, AiBudget budget, CommandSink sink, Set<Integer> left, Set<Integer> held) {
        List<Centre> centres = centres(view);
        TreeMap<Integer, List<Integer>> bound = new TreeMap<>();
        for (UnitView u : view.units()) {
            if (!left.contains(u.handle()) || held.contains(u.handle()) || u.state() == UnitState.GARRISONED) {
                continue;
            }
            Centre c = nearest(centres, u.x(), u.z());
            if (c == null) {
                continue;
            }
            Vec2d t = u.target();
            if (DetMath.length(u.x() - c.x(), u.z() - c.z()) > 6
                    && (t == null || DetMath.length(t.x() - c.x(), t.z() - c.z()) > 6)) {
                bound.computeIfAbsent(c.handle(), k -> new ArrayList<>())
                        .add(u.handle()); // else already there or on its way
            }
        }
        for (Centre c : centres) {
            List<Integer> go = bound.get(c.handle());
            if (go != null && budget.spend(10)) {
                sink.send(Move.replace(
                        UnitSet.of(go.stream().mapToInt(Integer::intValue).toArray()), new Vec2d(c.x(), c.z())));
            }
        }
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
        int scout = board.scoutHandle();
        Set<Integer> army = board.defenders();
        List<Integer> go = new ArrayList<>();
        List<Integer> home = new ArrayList<>();
        for (UnitView u : view.units()) {
            if (view.role(u) == AiView.ROLE_NONE
                    || army.contains(u.handle())
                    || held.contains(u.handle())
                    || u.state() == UnitState.GARRISONED
                    || DetMath.length(u.x() - base.x(), u.z() - base.z()) > REACH) {
                continue;
            }
            Vec2d t = u.target();
            if (view.health(u) < Alerts.WOUNDED) {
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
        ScoutKnowledge.Target target = nearestEnemy(view, enemies, at, true);
        if (target != null) { // the army in range: attack-move, so each soldier takes the nearest of it
            sink.send(AttackMove.replace(set, new Vec2d(target.x(), target.z())));
            return;
        }
        target = nearestEnemy(view, enemies, at, false);
        if (target != null) { // then the economy
            sink.send(Attack.replace(set, target.handle()));
            return;
        }
        BuildingView civic = null; // then the buildings, the civic centre first
        double best = Double.POSITIVE_INFINITY;
        for (BuildingView b : view.enemyBuildings()) {
            double d = DetMath.length(
                    b.footprint().anchorX() - base.x(), b.footprint().anchorZ() - base.z());
            if (d <= Alerts.NEAR + 16 && (view.isCentre(b) ? d - 1_000 : d) < best) {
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
     * AI-08: an own tower or house of the base that took a blow within {@value Alerts#ATTACK} ticks and has room is garrisoned
     * by the units nearest it (within {@value #GARRISON_REACH} blocks) that it admits: infantry a tower, workers a house.
     * Towers come first, then houses, the lower handle first; at most one building in {@value Alerts#ATTACK} ticks. Returns
     * the units sent in, which the defence leaves alone this think.
     */
    private Set<Integer> garrison(AiView view, AiBudget budget, CommandSink sink, long tick) {
        Set<Integer> sent = new TreeSet<>();
        long last = memory.get(Slots.GARRISONED);
        if (last != 0 && tick - (last - 1) < Alerts.ATTACK) {
            return sent;
        }
        List<BuildingView> attacked = new ArrayList<>();
        for (DefenceLog.Blow blow : view.blows()) {
            if (tick - blow.tick() > Alerts.ATTACK) {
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
    private static ScoutKnowledge.@Nullable Target nearestEnemy(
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

    /**
     * AI-13.2: a threat of {@code raidSoldiers} enemy soldiers within {@link Bell#REACH} of a civic centre, once its army
     * is past the reaction, rings that centre's bell (the nearest to the threat); not while a bell rings already, and
     * not for a threat in an ally's land.
     */
    private void raidBell(
            AiBudget budget, CommandSink sink, AiView view, Base base, List<Threat> committed, long tick) {
        int size = script.defence().raidSoldiers();
        if (size <= 0 || memory.get(Slots.BELL) != 0) {
            return;
        }
        List<Centre> centres = centres(view);
        for (Threat t : committed) {
            Centre c = t.ally() || t.soldiers() < size ? null : nearest(centres, t.x(), t.z());
            if (c != null
                    && c.handle() != base.centre().handle()
                    && DetMath.length(c.x() - t.x(), c.z() - t.z()) <= Bell.REACH
                    && budget.spend(10)) {
                sink.send(new RingBell(c.handle()));
                memory.set(Slots.BELL, tick + 1);
                memory.set(Slots.BELL_CENTRE, c.handle() + 1L);
                return;
            }
        }
    }

    /**
     * Ends the bell {@value #QUIET} ticks after the last enemy within {@value Alerts#NEAR} blocks of the rung centre (the
     * main one, until another rings) or, at another centre, the last threat within {@link Bell#REACH} of it.
     */
    private void allClear(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            Base base,
            List<ScoutKnowledge.Target> near,
            List<Threat> threats,
            long tick) {
        long bell = memory.get(Slots.BELL);
        if (bell == 0) {
            return;
        }
        double cx = base.x();
        double cz = base.z();
        int handle = base.centre().handle();
        boolean away = memory.get(Slots.BELL_CENTRE) != 0;
        if (away) {
            for (Centre c : centres(view)) {
                if (c.handle() == memory.get(Slots.BELL_CENTRE) - 1) {
                    cx = c.x();
                    cz = c.z();
                    handle = c.handle();
                }
            }
            boolean any = false;
            for (ScoutKnowledge.Target e : view.enemyUnits()) {
                any |= DetMath.length(e.x() - cx, e.z() - cz) <= Alerts.NEAR;
            }
            for (Threat t : threats) {
                any |= DetMath.length(t.x() - cx, t.z() - cz) <= Bell.REACH;
            }
            if (any) {
                memory.set(Slots.NEAR, tick + 1);
                return;
            }
        } else if (!near.isEmpty()) {
            return;
        }
        long last = Math.max(bell, memory.get(Slots.NEAR));
        if (tick - (last - 1) >= QUIET && budget.spend(10)) {
            sink.send(new AllClear(handle));
            memory.set(Slots.BELL, 0);
            memory.set(Slots.BELL_CENTRE, 0);
        }
    }
}
