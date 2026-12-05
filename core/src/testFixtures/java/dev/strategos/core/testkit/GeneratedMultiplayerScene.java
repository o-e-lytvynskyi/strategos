package dev.strategos.core.testkit;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.content.ValuePath;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.AttackSpread;
import dev.strategos.core.protocol.Build;
import dev.strategos.core.protocol.CancelTrain;
import dev.strategos.core.protocol.Capture;
import dev.strategos.core.protocol.FormationMove;
import dev.strategos.core.protocol.Garrison;
import dev.strategos.core.protocol.Gather;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.Patrol;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SetAi;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.Levels;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.prod.Population;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntUnaryOperator;

/** PERF-12's four AI towns on an imported package. All positions and resources come from the live match. */
public final class GeneratedMultiplayerScene implements SoakScene {
    public static final int FACTIONS = 4;
    public static final int REFILL_TICKS = 5;
    private static final int HOUSING_BUFFER_HOUSES = 6;
    private static final int ATTACK_TICKS = 100;
    private static final int ATTACKERS = 24;
    private static final int YARD_RADIUS = 5;
    private static final int SITE_STEP = 4;
    private static final int MAX_SITE_RADIUS = 56;
    private static final List<TemplateId> ROSTER =
            List.of(TemplateSet.WORKER, TemplateSet.INFANTRY, BattleScene.ARCHER, BattleScene.HORSEMAN);

    public record Config(MvpScene.Config scale) implements SoakScene.Spec {
        @Override
        public SoakScene create(List<StartSlot> starts) {
            return new GeneratedMultiplayerScene(this, starts);
        }

        @Override
        public int units() {
            return scale.population() * FACTIONS;
        }

        @Override
        public int unitsAtStart() {
            return units();
        }
    }

    /** Orders that can drive a unit into the movement ladder, including orders issued by the live AI. */
    public static int acceptedTravelOrders(CommandResult result) {
        var source = result.source();
        if (source == null) return 0;
        return switch (source.command()) {
            case Move ignored -> result.accepted();
            case Attack ignored -> result.accepted();
            case AttackMove ignored -> result.accepted();
            case AttackSpread ignored -> result.accepted();
            case FormationMove ignored -> result.accepted();
            case Patrol ignored -> result.accepted();
            case Gather ignored -> result.accepted();
            case Build ignored -> result.accepted();
            case PlaceBuilding ignored -> result.accepted();
            case Capture ignored -> result.accepted();
            case Garrison ignored -> result.accepted();
            default -> 0;
        };
    }

    /** Tick-level proof that a real cohort holds the requested load despite transient combat losses. */
    public static final class PopulationRecovery {
        private final int target;
        private long lastTick = -1;
        private long deadline = -1;
        private int minimumLiving;
        private int maximumLiving;
        private int samples;
        private int deficitTicks;
        private int longestDeficit;
        private int consecutiveDeficit;
        private int overshootTicks;
        private int wrongCapTicks;
        private int missedDeadlines;

        public PopulationRecovery(int target) {
            this.target = target;
            this.minimumLiving = Integer.MAX_VALUE;
        }

        /**
         * At the first deficit the driver may submit on the next refill tick (including this one).
         * Its commands apply in the next core tick. After the measured window, close existing deadlines only.
         */
        public void observe(long tick, int living, int used, int cap, boolean measured) {
            observe(tick, living, used, cap, 0, measured);
        }

        /**
         * At the first deficit the driver may submit on the next refill tick (including this one).
         * Its commands apply in the next core tick. After the measured window, close existing deadlines only.
         * Fresh combat deaths on {@code deadline} itself can restore and re-open a new deadline if {@code living} and
         * {@code used} would otherwise have met {@code target}.
         */
        public void observe(long tick, int living, int used, int cap, int diedPopThisTick, boolean measured) {
            if (lastTick >= 0 && tick != lastTick + 1) {
                throw new IllegalArgumentException("population proof skipped a tick: " + lastTick + " -> " + tick);
            }
            lastTick = tick;
            boolean shortOfTarget = living < target || used < target;
            if (measured) {
                samples++;
                minimumLiving = Math.min(minimumLiving, living);
                maximumLiving = Math.max(maximumLiving, living);
                if (cap != target) wrongCapTicks++;
                if (living > target || used > target) overshootTicks++;
                if (shortOfTarget) {
                    deficitTicks++;
                    longestDeficit = Math.max(longestDeficit, ++consecutiveDeficit);
                    if (deadline < 0) {
                        long untilRefill = (REFILL_TICKS - tick % REFILL_TICKS) % REFILL_TICKS;
                        deadline = tick + untilRefill + 1;
                    }
                }
            }
            if (!shortOfTarget) {
                deadline = -1;
                consecutiveDeficit = 0;
            } else if (tick == deadline) {
                if (diedPopThisTick > 0 && living + diedPopThisTick >= target && used + diedPopThisTick >= target) {
                    if (measured) {
                        long untilRefill = (REFILL_TICKS - tick % REFILL_TICKS) % REFILL_TICKS;
                        deadline = tick + untilRefill + 1;
                        consecutiveDeficit = 1;
                    } else {
                        deadline = -1;
                        consecutiveDeficit = 0;
                    }
                } else {
                    missedDeadlines++;
                }
            }
        }

        public boolean pending() {
            return deadline >= 0 && lastTick < deadline;
        }

        public boolean sustained() {
            return samples > 0 && !pending() && overshootTicks == 0 && wrongCapTicks == 0 && missedDeadlines == 0;
        }

        public int samples() {
            return samples;
        }

        public int minimumLiving() {
            return minimumLiving;
        }

        public int maximumLiving() {
            return maximumLiving;
        }

        public int deficitTicks() {
            return deficitTicks;
        }

        public int longestDeficit() {
            return longestDeficit;
        }

        public int overshootTicks() {
            return overshootTicks;
        }

        public int wrongCapTicks() {
            return wrongCapTicks;
        }

        public int missedDeadlines() {
            return missedDeadlines;
        }
    }

    private record Yard(Vec2d at, Vec2d front) {}

    private final Config config;
    private final List<StartSlot> starts;
    private final List<Yard> yards = new ArrayList<>();
    private final List<List<SpawnBuilding>> towns = new ArrayList<>();
    private final List<SpawnBuilding> construction = new ArrayList<>();
    private final long[] carrySamples = new long[FACTIONS];
    private long setupTick;
    private long placed;
    private long refused;
    private long unitReplacements;
    private long buildingReplacements;
    private int attacks;
    private boolean startedAi;
    private boolean placedInitial;

    private GeneratedMultiplayerScene(Config config, List<StartSlot> starts) {
        if (starts.size() != FACTIONS) throw new IllegalArgumentException("four generated starts required");
        this.config = config;
        this.starts = List.copyOf(starts);
    }

    @Override
    public List<Issue> setup(TemplateSet templates) {
        throw new UnsupportedOperationException("the generated scene needs published world terrain");
    }

    public List<Issue> setup(MatchQueries q) {
        setupTick = q.tick();
        Set<Integer> reserved = new HashSet<>();
        for (var node : q.nodes()) {
            if (node.hasBlock()) reserved.add(cell(node.topX(), node.topZ()));
            reserved.add(cell((int) node.anchorX(), (int) node.anchorZ()));
        }

        q.treasures().forEach(pile -> reserved.add(cell(pile.x(), pile.z())));

        List<Issue> out = new ArrayList<>();
        int population = config.scale().population();
        out.add(new Issue(PlayerSlot.ADMIN, new RuleChange("populationMax", Integer.toString(population))));
        SurfaceGrid grid = q.surfaces();
        for (int faction = 0; faction < FACTIONS; faction++) {
            StartSlot start = starts.get(faction);
            int node = groundNode(grid, start.x(), start.z());
            if (node < 0) throw new IllegalStateException("generated start is not walkable: " + start);
            BitSet reachable = grid.reachableFrom(node);
            IntUnaryOperator floor = c -> availableFloor(q, grid, reachable, reserved, c);
            Vec2d yard = yard(grid, start, reachable, reserved);
            Yard positions = new Yard(yard, front(grid, start, reachable));
            yards.add(positions);
            FactionSlot slot = new FactionSlot(faction);
            List<SpawnBuilding> town = new ArrayList<>();
            for (int i = 0; i < config.scale().buildings() + HOUSING_BUFFER_HOUSES; i++) {
                TemplateId type = switch (i) {
                    case 0 -> BattleScene.CIVIC_CENTRE;
                    case 1 -> MvpScene.STOREHOUSE;
                    case 2 -> MvpScene.BARRACKS;
                    case 3 -> MvpScene.ARSENAL;
                    default -> MvpScene.HOUSE;
                };
                SpawnBuilding site = site(q.templates(), start, slot, type, floor, reserved);
                town.add(site);
                out.add(new Issue(PlayerSlot.ADMIN, site));
                if (i == 0) construction.add(site(q.templates(), start, slot, MvpScene.HOUSE, floor, reserved));
            }
            towns.add(town);
            out.add(new Issue(PlayerSlot.ADMIN, new Grant(slot, "wood", 500)));
            for (int part = 0; part < ROSTER.size(); part++) {
                MvpScene.spawn(out, ROSTER.get(part), slot, yard, count(part), YARD_RADIUS);
            }
        }
        return out;
    }

    @Override
    public List<Issue> next(MatchQueries q) {
        List<Issue> out = new ArrayList<>();
        if (!startedAi) {
            startedAi = true;
            for (int i = 0; i < FACTIONS; i++) {
                out.add(new Issue(
                        PlayerSlot.ADMIN,
                        new SetAi(
                                new FactionSlot(i),
                                Levels.PROFILE,
                                config.scale().ai())));
            }
        }
        if (q.tick() % REFILL_TICKS != 0) return out;
        boolean issueConstruction = !placedInitial && q.tick() >= setupTick + 240;
        boolean attack = q.tick() % ATTACK_TICKS == 0;
        var buildings = q.buildings();
        for (int i = 0; i < FACTIONS; i++) {
            FactionSlot slot = new FactionSlot(i);
            int[] byTemplate = new int[ROSTER.size()];
            List<Integer> combat = new ArrayList<>();
            List<Integer> builders = new ArrayList<>();
            for (int handle : q.unitHandlesOf(slot)) {
                var unit = q.unit(handle);
                if (unit == null) continue;
                int part = ROSTER.indexOf(unit.template());
                if (part >= 0) byTemplate[part]++;
                if (unit.state() == UnitState.GARRISONED) continue;
                if (part == 0 && builders.size() < 6) builders.add(handle);
                if (part > 0 && combat.size() < ATTACKERS) combat.add(handle);
            }
            int livingPop = livingPopulation(q, slot);
            int deficit = Math.max(0, config.scale().population() - livingPop);
            if (deficit > 0) {
                if (q.populationUsed(slot) > livingPop) {
                    cancelUnitQueues(q, i, out);
                }
                for (int part = 0; part < ROSTER.size() && deficit > 0; part++) {
                    int replace = Math.min(deficit, count(part) - byTemplate[part]);
                    if (replace <= 0) continue;
                    MvpScene.spawn(out, ROSTER.get(part), slot, yards.get(i).at(), replace, YARD_RADIUS);
                    unitReplacements += replace;
                    deficit -= replace;
                }
                if (deficit > 0) {
                    MvpScene.spawn(out, TemplateSet.INFANTRY, slot, yards.get(i).at(), deficit, YARD_RADIUS);
                    unitReplacements += deficit;
                }
            }
            int faction = i;
            long finished = 0;
            double housing = 0;
            boolean hasCentre = false;
            for (BuildingView b : buildings) {
                if (b.faction() != faction) continue;
                if (b.template().equals(BattleScene.CIVIC_CENTRE)) hasCentre = true;
                if (b.state() == BuildingStore.COMPLETE) {
                    finished++;
                    if (Double.isFinite(b.housing()) && b.housing() > 0) housing += b.housing();
                }
            }
            double targetHousing = config.scale().population() + 20.0;
            if (finished < config.scale().buildings() || housing < targetHousing) {
                for (SpawnBuilding site : towns.get(i)) {
                    if (site.template().equals(BattleScene.CIVIC_CENTRE) && hasCentre) continue;
                    if (free(q, site)) {
                        out.add(new Issue(PlayerSlot.ADMIN, site));
                        buildingReplacements++;
                        finished++;
                        if (site.template().equals(BattleScene.CIVIC_CENTRE)) {
                            hasCentre = true;
                            housing += 20;
                        } else if (site.template().equals(MvpScene.HOUSE)) {
                            housing += 5;
                        }
                        if (finished >= config.scale().buildings() && housing >= targetHousing) break;
                    }
                }
            }
            if (issueConstruction && !builders.isEmpty()) {
                SpawnBuilding placement = placement(q, i);
                if (placement != null) {
                    construction.set(i, placement);
                    out.add(new Issue(
                            new PlayerSlot(i),
                            new PlaceBuilding(
                                    placement.template(),
                                    placement.x(),
                                    placement.z(),
                                    0,
                                    units(builders),
                                    QueueMode.REPLACE)));
                }
            }
            if (attack && !combat.isEmpty()) {
                out.add(new Issue(
                        PlayerSlot.ADMIN,
                        AttackMove.replace(units(combat), yards.get(i).front())));
                attacks++;
            }
        }
        placedInitial |= issueConstruction;
        return out;
    }

    public void sample(MatchQueries q) {
        for (int i = 0; i < FACTIONS; i++) {
            for (int handle : q.unitHandlesOf(new FactionSlot(i))) {
                if (q.carriedAmount(handle) > 0) {
                    carrySamples[i]++;
                    break;
                }
            }
        }
    }

    public static int unitPopulation(MatchQueries q, TemplateId template) {
        UnitTemplate unit = q.templates().byId(template);
        if (unit == null || unit.isBuilding()) return 0;
        ValuePath path = q.templates().valuePaths().byPath(Population.COST);
        if (path == null) return 0;
        double value = q.templates().value(unit.netIndex(), path.id());
        return Double.isFinite(value) && value > 0 ? (int) Math.round(value) : 0;
    }

    public static int livingPopulation(MatchQueries q, FactionSlot slot) {
        ValuePath path = q.templates().valuePaths().byPath(Population.COST);
        if (path == null) return 0;
        TemplateSet templates = q.templates();
        int total = 0;
        for (int handle : q.unitHandlesOf(slot)) {
            UnitView unit = q.unit(handle);
            if (unit == null) continue;
            UnitTemplate template = templates.byId(unit.template());
            if (template == null || template.isBuilding()) continue;
            double value = templates.value(template.netIndex(), path.id());
            if (Double.isFinite(value) && value > 0) total += (int) Math.round(value);
        }
        return total;
    }

    public long unitReplacements() {
        return unitReplacements;
    }

    public long buildingReplacements() {
        return buildingReplacements;
    }

    private static void cancelUnitQueues(MatchQueries q, int faction, List<Issue> out) {
        TemplateSet templates = q.templates();
        for (BuildingView b : q.buildings()) {
            if (b.faction() != faction || b.state() != BuildingStore.COMPLETE) continue;
            List<Integer> queue = b.queue();
            for (int idx = queue.size() - 1; idx >= 0; idx--) {
                int entry = queue.get(idx);
                if (entry >= 0
                        && templates.has(entry)
                        && !templates.byIndex(entry).isBuilding()) {
                    out.add(new Issue(PlayerSlot.ADMIN, new CancelTrain(b.handle(), idx)));
                }
            }
        }
    }

    public long[] carrySamples() {
        return carrySamples.clone();
    }

    public long completedConstruction(MatchQueries q) {
        return q.buildings().stream()
                .filter(b -> b.state() == BuildingStore.COMPLETE
                        && construction.stream()
                                .anyMatch(site -> site.faction().value() == b.faction()
                                        && site.x() == b.footprint().anchorX()
                                        && site.z() == b.footprint().anchorZ()))
                .count();
    }

    @Override
    public void placementResult(boolean accepted) {
        if (accepted) placed++;
        else refused++;
    }

    @Override
    public long placed() {
        return placed;
    }

    @Override
    public long refusedPlacements() {
        return refused;
    }

    @Override
    public int waves() {
        return attacks;
    }

    static boolean flatFootprint(int[] columns, IntUnaryOperator floor) {
        if (columns.length == 0) return false;
        int expected = floor.applyAsInt(columns[0]);
        if (expected < 0) return false;
        for (int i = 1; i < columns.length; i++) {
            if (floor.applyAsInt(columns[i]) != expected) return false;
        }
        return true;
    }

    private static int availableFloor(
            MatchQueries q, SurfaceGrid grid, BitSet reachable, Set<Integer> reserved, int c) {
        int x = c >>> 16;
        int z = c & 0xffff;
        if (reserved.contains(c) || q.footprintAt(x, z)) return -1;
        int node = groundNode(grid, x, z);
        return node >= 0 && reachable.get(grid.component(node)) ? Surface.floor(grid.surface(x, z, 0)) : -1;
    }

    private static int groundNode(SurfaceGrid grid, int x, int z) {
        if (grid.count(x, z) != 1) return -1;
        int surface = grid.surface(x, z, 0);
        return Surface.kind(surface) == Surface.GROUND && Surface.headroom(surface) >= 32 ? grid.node(x, z, 0) : -1;
    }

    private static Vec2d yard(SurfaceGrid grid, StartSlot start, BitSet reachable, Set<Integer> reserved) {
        int width = YARD_RADIUS + 1;
        for (int dx = -width; dx <= width; dx++) {
            for (int dz = -width; dz <= width; dz++) {
                int x = start.x() + dx;
                int z = start.z() + dz;
                int node = groundNode(grid, x, z);
                int c = cell(x, z);
                if (node < 0 || !reachable.get(grid.component(node)) || !reserved.add(c)) {
                    throw new IllegalStateException("generated start cannot host a walkable spawn yard: " + start);
                }
            }
        }
        return new Vec2d(start.x() + .5, start.z() + .5);
    }

    private static Vec2d front(SurfaceGrid grid, StartSlot start, BitSet reachable) {
        int x = grid.sizeX() / 2;
        int z = grid.sizeZ() / 2;
        int cornerX = start.x() < x ? -1 : 1;
        int cornerZ = start.z() < z ? -1 : 1;
        for (int distance = 0; distance <= 24; distance++) {
            int gx = x + cornerX * distance;
            int gz = z + cornerZ * distance;
            int node = groundNode(grid, gx, gz);
            if (node >= 0 && reachable.get(grid.component(node))) return new Vec2d(gx + .5, gz + .5);
        }
        throw new IllegalStateException("no walkable common combat front from " + start);
    }

    private static SpawnBuilding site(
            TemplateSet templates,
            StartSlot start,
            FactionSlot slot,
            TemplateId type,
            IntUnaryOperator floor,
            Set<Integer> reserved) {
        Blueprint blueprint = blueprint(templates, type);
        for (int radius = SITE_STEP; radius <= MAX_SITE_RADIUS; radius += SITE_STEP) {
            for (int dz = -radius; dz <= radius; dz += SITE_STEP) {
                for (int dx = -radius; dx <= radius; dx += SITE_STEP) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    int x = start.x() + dx;
                    int z = start.z() + dz;
                    Footprint candidate = Footprint.of(blueprint, x, z, 0);
                    if (!flatFootprint(candidate.columns(blueprint), floor)) continue;
                    for (int i = -1; i <= candidate.spanX(); i++) {
                        for (int j = -1; j <= candidate.spanZ(); j++) reserved.add(cell(x + i, z + j));
                    }
                    return new SpawnBuilding(type, slot, x, z, 0);
                }
            }
        }
        throw new IllegalStateException("no level " + type + " footprint within " + MAX_SITE_RADIUS + " of " + start);
    }

    private @org.jspecify.annotations.Nullable SpawnBuilding placement(MatchQueries q, int faction) {
        SpawnBuilding planned = construction.get(faction);
        int template =
                Objects.requireNonNull(q.templates().byId(planned.template())).netIndex();
        if (q.placementRefusal(template, planned.x(), planned.z(), faction) == null) return planned;
        StartSlot start = starts.get(faction);
        for (int radius = 8; radius <= 28; radius += 2) {
            for (int z = -radius; z <= radius; z += 2) {
                for (int x = -radius; x <= radius; x += 2) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != radius) continue;
                    int bx = start.x() + x;
                    int bz = start.z() + z;
                    if (q.placementRefusal(template, bx, bz, faction) == null) {
                        return new SpawnBuilding(planned.template(), planned.faction(), bx, bz, 0);
                    }
                }
            }
        }
        return null;
    }

    private static boolean free(MatchQueries q, SpawnBuilding site) {
        Blueprint bp = blueprint(q.templates(), site.template());
        for (int c : Footprint.of(bp, site.x(), site.z(), 0).columns(bp)) {
            if (q.footprintAt(c >>> 16, c & 0xffff)) return false;
        }
        return true;
    }

    private static Blueprint blueprint(TemplateSet templates, TemplateId type) {
        return Objects.requireNonNull(
                templates.blueprint(Objects.requireNonNull(templates.byId(type)).netIndex()));
    }

    private int count(int part) {
        var scale = config.scale();
        return switch (part) {
            case 0 -> scale.workers();
            case 1 -> scale.spearmen();
            case 2 -> scale.archers();
            default -> scale.population() - scale.workers() - scale.spearmen() - scale.archers();
        };
    }

    private static int cell(int x, int z) {
        return x << 16 | z & 0xffff;
    }

    private static UnitSet units(List<Integer> handles) {
        return UnitSet.of(handles.stream().mapToInt(Integer::intValue).toArray());
    }
}
