package dev.strategos.core.sim.ai;

import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.nav.MaterialKind;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The mop-up (QA-12, M6 §2.21): once an enemy centre has fallen, the army no longer marches as a wave on one target. Its
 * idle soldiers, in squads of {@value #SQUAD} by handle, each burn a different enemy building (the nearest one no one
 * burns yet), one squad hunts the enemy's units in sight, and, with no building or unit in sight, the squads sweep the
 * resource nodes near the enemy's start, where its last workers and storehouses stand, a different one each; the rams
 * go one to a building too. A pure function of the match in a think: no squad is remembered, a squad is whoever stands
 * idle. Without it the winner's army stood idle at the fallen centre for the rest of the match.
 */
public final class MopUp {
    /** Soldiers to a squad. */
    static final int SQUAD = 4;

    /** The resource nodes within this of the enemy's start are the sweep's places. */
    static final double SWEEP_REACH = 160;

    /** How many places a sweep has, and how long a squad stays at one: ticks. */
    static final int SWEEP_PLACES = 40;

    static final long SWEEP_STAY = 400;

    /** The grid of the unexplored-land sweep, blocks. */
    static final int CELL = 32;

    private MopUp() {}

    /** Thinks the mop-up; true when it gave orders (the think is done). */
    public static boolean run(AiView view, AiBudget budget, CommandSink sink, Base base, List<UnitView> soldiers) {
        List<BuildingView> buildings = new ArrayList<>();
        for (BuildingView b : view.enemyBuildings()) {
            if (!view.is(b.template(), "Field") && !view.is(b.template(), "Decoration")) {
                buildings.add(b);
            }
        }
        List<ScoutKnowledge.Target> enemies = view.enemyUnits();
        List<UnitView> idle = new ArrayList<>();
        List<UnitView> rams = new ArrayList<>();
        Map<Integer, Integer> burners = new TreeMap<>(); // building -> own units on it
        java.util.Set<Integer> taking = new java.util.TreeSet<>(); // the buildings own units capture
        // the soldiers are units of this view, one a handle (M13 T1: a list scan of record equality a unit before)
        java.util.Set<Integer> soldierHandles = new java.util.TreeSet<>();
        for (UnitView u : soldiers) {
            soldierHandles.add(u.handle());
        }
        for (UnitView u : view.units()) {
            boolean ram = view.is(u.template(), "Ram");
            if (!ram && !soldierHandles.contains(u.handle())) {
                continue;
            }
            if (u.state() == UnitState.GARRISONED) {
                continue;
            }
            if (u.state() == UnitState.IDLE) {
                (ram ? rams : idle).add(u);
            }
            for (BuildingView b : buildings) {
                if (view.capturing(u, b.handle())) {
                    taking.add(b.handle());
                } else if (view.burning(u, b.handle()) || view.attackTarget(u) == b.handle()) {
                    burners.merge(b.handle(), 1, Integer::sum);
                }
            }
        }
        buildings.removeIf(b -> taking.contains(b.handle())); // what is being captured is not burnt meanwhile
        budget.spend(soldiers.size() + buildings.size());
        if (idle.isEmpty() && rams.isEmpty()) {
            return false;
        }
        idle.sort(Comparator.comparingInt(UnitView::handle));
        rams.sort(Comparator.comparingInt(UnitView::handle));
        boolean sent = false;
        for (UnitView ram : rams) {
            // a ram is slow and the squads are quick: it takes the building the squads are farthest from
            BuildingView b = farthestFrom(buildings, burners, idle, ram.x(), ram.z());
            if (b == null || budget.exhausted()) {
                break;
            }
            burners.merge(b.handle(), 1, Integer::sum);
            budget.spend(10);
            sink.send(Attack.replace(UnitSet.of(ram.handle()), b.handle()));
            sent = true;
        }
        List<Vec2d> places = null;
        List<UnitView> left = new ArrayList<>(idle);
        for (int squad = 0; !left.isEmpty(); squad++) {
            if (budget.exhausted()) {
                break;
            }
            // a squad forms round the soldier nearest an unburned building and takes that building: the nearest
            // one from where it stands, not from the army's centre
            UnitView seed = seed(left, buildings, burners);
            left.remove(seed);
            List<UnitView> group = new ArrayList<>();
            group.add(seed);
            left.sort(Comparator.comparingDouble((UnitView u) -> DetMath.length(u.x() - seed.x(), u.z() - seed.z()))
                    .thenComparingInt(UnitView::handle));
            while (group.size() < SQUAD && !left.isEmpty()) {
                group.add(left.remove(0));
            }
            double cx = seed.x();
            double cz = seed.z();
            ScoutKnowledge.Target prey = squad == 0 ? nearestUnit(enemies, cx, cz) : null;
            BuildingView b = prey == null ? nearest(buildings, burners, cx, cz) : null;
            budget.spend(10);
            if (prey != null) {
                sink.send(Attack.replace(handles(group), prey.handle()));
            } else if (b != null) {
                List<UnitView> more = captured(view, b) ? reinforce(view, b, group, left) : null;
                if (more != null) {
                    group.addAll(more);
                    sink.send(Seize.order(handles(group).toArray(), b, true));
                    buildings.remove(b); // the other squads leave it be
                } else {
                    sendAtBuilding(sink, group, view, b);
                }
                burners.merge(b.handle(), group.size(), Integer::sum);
            } else {
                if (places == null) {
                    places = sweepPlaces(view, budget, base);
                }
                Vec2d at = sweepAt(places, base, view.tick(), squad);
                sink.send(AttackMove.replace(handles(group), at));
            }
            sent = true;
        }
        return sent;
    }

    /**
     * AI-08: whether the mop-up takes {@code b} rather than burns it: a barracks or a tower that can be captured; the
     * rest burn.
     */
    private static boolean captured(AiView view, BuildingView b) {
        return Seize.capturable(view, b) && (view.is(b.template(), "Barracks") || view.is(b.template(), "Tower"));
    }

    /**
     * The soldiers of {@code left}, nearest first (it is sorted so), that a squad {@code group} needs to take {@code b}
     * by half faster than it regenerates, removed from {@code left}; null when all of them would not do (the squad
     * burns it then).
     */
    private static @org.jspecify.annotations.Nullable List<UnitView> reinforce(
            AiView view, BuildingView b, List<UnitView> group, List<UnitView> left) {
        long strength = Seize.strength(view, handles(group).toArray());
        List<UnitView> more = new ArrayList<>();
        for (UnitView u : left) {
            if (Seize.beats(view, strength, b)) {
                break;
            }
            strength += view.captureStrength(u.handle());
            more.add(u);
        }
        if (!Seize.beats(view, strength, b)) {
            return null;
        }
        left.removeAll(more);
        return more;
    }

    /** The idle soldier nearest a building no own unit burns yet; the first by handle when none is unburned. */
    private static UnitView seed(List<UnitView> idle, List<BuildingView> buildings, Map<Integer, Integer> burners) {
        UnitView best = idle.get(0);
        double bestD = Double.POSITIVE_INFINITY;
        for (UnitView u : idle) {
            BuildingView b = nearest(buildings, burners, u.x(), u.z());
            if (b == null) {
                continue;
            }
            double d = DetMath.length(
                    b.footprint().anchorX() + b.footprint().spanX() / 2.0 - u.x(),
                    b.footprint().anchorZ() + b.footprint().spanZ() / 2.0 - u.z());
            boolean fresh = burners.getOrDefault(b.handle(), 0) == 0;
            if (fresh && d < bestD) {
                bestD = d;
                best = u;
            }
        }
        return best;
    }

    /**
     * The building no own unit burns yet that the idle soldiers are farthest from (the nearest to (x, z) among equals);
     * the nearest to (x, z) when none stands idle.
     */
    private static @org.jspecify.annotations.Nullable BuildingView farthestFrom(
            List<BuildingView> buildings, Map<Integer, Integer> burners, List<UnitView> idle, double x, double z) {
        if (idle.isEmpty()) {
            return nearest(buildings, burners, x, z);
        }
        BuildingView best = null;
        double bestFar = -1;
        for (BuildingView b : buildings) {
            if (burners.getOrDefault(b.handle(), 0) > 0) {
                continue;
            }
            double bx = b.footprint().anchorX() + b.footprint().spanX() / 2.0;
            double bz = b.footprint().anchorZ() + b.footprint().spanZ() / 2.0;
            double far = Double.POSITIVE_INFINITY;
            for (UnitView u : idle) {
                far = Math.min(far, DetMath.length(u.x() - bx, u.z() - bz));
            }
            if (far > bestFar) {
                bestFar = far;
                best = b;
            }
        }
        return best != null ? best : nearest(buildings, burners, x, z);
    }

    /** Foot soldiers burn the building; archers, which cannot, attack-move to it and shoot what defends it. */
    private static void sendAtBuilding(CommandSink sink, List<UnitView> group, AiView view, BuildingView b) {
        List<UnitView> burners = new ArrayList<>();
        List<UnitView> shooters = new ArrayList<>();
        for (UnitView u : group) {
            (view.role(u) == AiView.ROLE_ARCHER ? shooters : burners).add(u);
        }
        if (!burners.isEmpty()) {
            sink.send(Attack.replace(handles(burners), b.handle()));
        }
        if (!shooters.isEmpty()) {
            sink.send(AttackMove.replace(
                    handles(shooters),
                    new Vec2d(
                            b.footprint().anchorX() + b.footprint().spanX() / 2.0,
                            b.footprint().anchorZ() + b.footprint().spanZ() / 2.0)));
        }
    }

    private static UnitSet handles(List<UnitView> units) {
        return UnitSet.of(units.stream().mapToInt(UnitView::handle).toArray());
    }

    /** The building no own unit burns yet, nearest to (x, z); the least burned, nearest, when all are. */
    private static @org.jspecify.annotations.Nullable BuildingView nearest(
            List<BuildingView> buildings, Map<Integer, Integer> burners, double x, double z) {
        BuildingView best = null;
        int bestBurners = Integer.MAX_VALUE;
        double bestD = Double.POSITIVE_INFINITY;
        for (BuildingView b : buildings) {
            int n = burners.getOrDefault(b.handle(), 0);
            double d = DetMath.length(
                    b.footprint().anchorX() + b.footprint().spanX() / 2.0 - x,
                    b.footprint().anchorZ() + b.footprint().spanZ() / 2.0 - z);
            if (n < bestBurners || (n == bestBurners && d < bestD)) {
                bestBurners = n;
                bestD = d;
                best = b;
            }
        }
        return best;
    }

    private static ScoutKnowledge.@org.jspecify.annotations.Nullable Target nearestUnit(
            List<ScoutKnowledge.Target> units, double x, double z) {
        ScoutKnowledge.Target best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (ScoutKnowledge.Target u : units) {
            double d = DetMath.length(u.x() - x, u.z() - z);
            if (d < bestD) {
                bestD = d;
                best = u;
            }
        }
        return best;
    }

    /** The live nodes near the enemy's start a worker could be at, nearest first. */
    static List<Vec2d> sweepPlaces(AiView view, AiBudget budget, Base base) {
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
        out.sort(Comparator.comparingDouble(
                        (NodeView n) -> DetMath.length(n.anchorX() - base.enemyX(), n.anchorZ() - base.enemyZ()))
                .thenComparingInt(NodeView::id));
        List<Vec2d> places = new ArrayList<>();
        for (NodeView n : out.size() > SWEEP_PLACES ? out.subList(0, SWEEP_PLACES) : out) {
            places.add(new Vec2d(n.anchorX(), n.anchorZ()));
        }
        places.addAll(unexplored(view, budget, base));
        return places;
    }

    /**
     * M11 T8: the cells of a {@value #CELL}-block grid this faction has not explored, nearest the enemy's start first
     * (ties by x, then z), at most {@value #SWEEP_PLACES}: where an enemy centre founded out of sight can stand. The
     * finish is found by looking; the fog is never read through. Each cell costs a unit.
     */
    static List<Vec2d> unexplored(AiView view, AiBudget budget, Base base) {
        int sx = view.bounds().sizeX();
        int sz = view.bounds().sizeZ();
        if (!budget.spend((sx / CELL + 1) * (sz / CELL + 1))) {
            return new ArrayList<>(); // the think has no work left for the sweep: it waits for one that has
        }
        long[] keys =
                new long[(sx / CELL + 1) * (sz / CELL + 1)]; // distance squared, then x, then z: sorts as the cells do
        int n = 0;
        for (int x = CELL / 2; x < sx; x += CELL) {
            for (int z = CELL / 2; z < sz; z += CELL) {
                if (!view.explored(x, z)) {
                    long d = Math.round(
                            (x - base.enemyX()) * (x - base.enemyX()) + (z - base.enemyZ()) * (z - base.enemyZ()));
                    keys[n++] = (d << 32) | ((long) x << 16) | z;
                }
            }
        }
        Arrays.sort(keys, 0, n);
        List<Vec2d> cells = new ArrayList<>(Math.min(n, SWEEP_PLACES));
        for (int i = 0; i < n && i < SWEEP_PLACES; i++) {
            cells.add(new Vec2d((keys[i] >>> 16) & 0xFFFF, keys[i] & 0xFFFF));
        }
        return cells;
    }

    /** Where squad {@code squad} sweeps at {@code tick}: a different place each, the next after {@value #SWEEP_STAY} ticks. */
    private static Vec2d sweepAt(List<Vec2d> places, Base base, long tick, int squad) {
        if (places.isEmpty()) {
            return new Vec2d(base.enemyX(), base.enemyZ());
        }
        return places.get((int) ((tick / SWEEP_STAY + squad) % places.size()));
    }
}
