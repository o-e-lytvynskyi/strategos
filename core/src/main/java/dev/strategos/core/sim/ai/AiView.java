package dev.strategos.core.sim.ai;

import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.content.ValuePath;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.DefenceLog;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.civ.AiHint;
import dev.strategos.core.sim.civ.MercenaryRule.Hire;
import dev.strategos.core.sim.civ.PhaseRule.Landmark;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.order.OrderQueues;
import dev.strategos.core.sim.replicate.BuildingMemory;
import it.unimi.dsi.fastutil.ints.Int2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * What a computer player may read (AI-01, AI-07, AI-18, 04 §14): its own faction in full, everything else as its
 * faction sees it under fog ({@code VisibilityIndex} for units, a visible footprint cell for buildings), unless the map
 * is revealed or the labelled top difficulty has opted into AI vision. Read-only: it wraps the match's queries. Each
 * list it gives spends a unit of the budget per entry, once a think: the list is kept for the rest of it.
 */
public final class AiView {
    /** Bounded timing from another bot's own wave schedule. Zero means it has no matching wave. */
    @FunctionalInterface
    public interface WaveForecast {
        long launch(int faction, long wave);
    }

    private final MatchQueries q;
    private final int faction;
    private final int hostileFactions;
    private final int alliedFactions;
    private final AiBudget budget;
    private final WaveForecast waves;
    private final BuildingMemory memory;
    private final boolean omniscient;
    private final long scoutedStarts;
    private final IntOpenHashSet ownHandles = new IntOpenHashSet();
    private final Int2DoubleOpenHashMap observedHealth = new Int2DoubleOpenHashMap();
    private @Nullable List<UnitView> units;
    private @Nullable ScoutKnowledge knowledge;
    private boolean soughtRememberedDestination;
    private double rememberedFromX = Double.NaN;
    private double rememberedFromZ = Double.NaN;
    private @Nullable Vec2d rememberedDestination;
    private @Nullable List<BuildingView> all;
    private @Nullable List<NodeView> nodes;
    private int @Nullable [] roles;
    private double @Nullable [] worths;

    /** A unit that is no soldier: a worker, an animal. */
    public static final int ROLE_NONE = 0;
    /** A melee foot soldier: the spearman. */
    public static final int ROLE_SPEAR = 1;
    /** A ranged foot soldier: the archer. */
    public static final int ROLE_ARCHER = 2;
    /** A mounted soldier: the horseman. */
    public static final int ROLE_HORSE = 3;

    public AiView(MatchQueries q, int faction, AiBudget budget) {
        this(q, faction, budget, (other, wave) -> 0);
    }

    public AiView(MatchQueries q, int faction, AiBudget budget, WaveForecast waves) {
        this(q, faction, budget, waves, BuildingMemory.empty(), false, 0L);
    }

    public AiView(
            MatchQueries q,
            int faction,
            AiBudget budget,
            WaveForecast waves,
            BuildingMemory memory,
            boolean topDifficulty) {
        this(q, faction, budget, waves, memory, topDifficulty, 0L);
    }

    public AiView(
            MatchQueries q,
            int faction,
            AiBudget budget,
            WaveForecast waves,
            BuildingMemory memory,
            boolean topDifficulty,
            long scoutedStarts) {
        this.q = q;
        this.faction = faction;
        this.budget = budget;
        this.waves = waves;
        this.memory = memory;
        this.omniscient = topDifficulty && q.config().rules().play().aiVision();
        this.scoutedStarts = scoutedStarts;
        var diplomacy = q.diplomacy();
        int hostile = 0;
        int allied = 0;
        for (int candidate = 0; candidate < diplomacy.factions(); candidate++) {
            if (candidate == faction) continue;
            if (diplomacy.hostile(faction, candidate)) hostile |= 1 << candidate; // the matrix of an open match
            if (diplomacy.allied(new FactionSlot(faction), new FactionSlot(candidate))) allied |= 1 << candidate;
        }
        hostileFactions = hostile;
        alliedFactions = allied;
    }

    public int faction() {
        return faction;
    }

    /** Whether faction {@code candidate} is an enemy (not this faction nor an ally). */
    public boolean hostileFaction(int candidate) {
        return candidate >= 0 && candidate <= FactionSlot.MAX && (hostileFactions & (1 << candidate)) != 0;
    }

    public boolean hasAlliedFaction() {
        return alliedFactions != 0;
    }

    public long latestAlliedLaunch(long wave) {
        long latest = 0;
        for (int ally = 0; ally < q.config().factions(); ally++) {
            if (ally != faction && (alliedFactions & (1 << ally)) != 0) {
                latest = Math.max(latest, waves.launch(ally, wave));
            }
        }
        return latest;
    }

    public long tick() {
        return q.tick();
    }

    /** The match's seed, for a draw that must replay (AI-04's opening). */
    public long seed() {
        return q.config().seed();
    }

    /** The blows on its units and buildings of the last 30 seconds, one a unit (AI-04); each spends a unit. */
    public List<DefenceLog.Blow> blows() {
        List<DefenceLog.Blow> out = q.blows(faction);
        budget.spend(out.size());
        return out;
    }

    /** Its buildings destroyed lately, oldest first (AI-04); each spends a unit. */
    public List<DefenceLog.Loss> losses() {
        List<DefenceLog.Loss> out = q.losses(faction);
        budget.spend(out.size());
        return out;
    }

    /** The id of the template with net index {@code index}, null for none. */
    public @Nullable TemplateId templateId(int index) {
        return index >= 0 && index < q.templates().indexCount() && q.templates().has(index)
                ? q.templates().byIndex(index).id()
                : null;
    }

    public TemplateSet templates() {
        return q.templates();
    }

    public MatchBounds bounds() {
        return q.config().bounds();
    }

    /** Whether building {@code b} is a centre of its owner: it has the class its owner's civilisation names (CIV-01). */
    public boolean isCentre(BuildingView b) {
        return isCentre(b.template(), b.faction());
    }

    /** Whether a building of {@code template} owned by faction {@code owner} is one of its centres. */
    public boolean isCentre(TemplateId template, int owner) {
        return is(template, q.centreClass(new FactionSlot(owner)));
    }

    /**
     * The template its faction's civilisation gives {@code role} (a {@code CivRoles} name), null when it has none:
     * the behaviour that needs the role is then skipped (CIV-05).
     */
    public @Nullable TemplateId civRole(String role) {
        return q.role(new FactionSlot(faction), role);
    }

    /**
     * Whether the rules its faction plays imply {@code hint} (CIV-05): the AI branches on this, never on a rule or a
     * civilisation id. The default civilisation has only the original needs.
     */
    public boolean needs(AiHint hint) {
        return hint.in(q.aiHints(new FactionSlot(faction)));
    }

    public boolean placementNeedsSight() {
        return q.aiPlacementNeedsSight(new FactionSlot(faction));
    }

    public @Nullable Landmark nextLandmark() {
        return q.nextLandmark(new FactionSlot(faction));
    }

    public int phase() {
        return q.phase(new FactionSlot(faction));
    }

    public List<Hire> mercenaries() {
        return q.mercenaries(new FactionSlot(faction));
    }

    public @Nullable String premiumResource() {
        return q.premiumResource(new FactionSlot(faction));
    }

    public int trainingPopulation(TemplateId unit) {
        UnitTemplate template = java.util.Objects.requireNonNull(q.templates().byId(unit));
        return q.trainingPopulation(new FactionSlot(faction), template.netIndex());
    }

    /** Whether building template {@code id} takes in resources as a dropsite. */
    public boolean isDropsite(TemplateId id) {
        UnitTemplate t = q.templates().byId(id);
        ValuePath p = q.templates().tokenPaths().byPath("Dropsite/resources");
        if (t == null || p == null) {
            return false;
        }
        String text = q.templates().text(t.netIndex(), p.id());
        return text != null && !text.isBlank();
    }

    /** Whether its faction's civilisation uses resource {@code id}: it gathers none it does not (CIV-05). */
    public boolean uses(String id) {
        return q.usesResource(new FactionSlot(faction), id);
    }

    /** The match's resources in order. */
    public List<String> resources() {
        List<String> out = new ArrayList<>();
        q.config().rules().economy().resources().forEach(r -> out.add(r.id()));
        return out;
    }

    /** Its stock of resource {@code id}, in thousandths; 0 for one the match does not have. */
    public long stock(String id) {
        int r = q.config().rules().economy().indexOf(id);
        return r < 0 ? 0 : q.treasury(new FactionSlot(faction)).stock().get(r);
    }

    public int populationUsed() {
        return q.populationUsed(new FactionSlot(faction));
    }

    public int populationCap() {
        return q.populationCap(new FactionSlot(faction));
    }

    /** Its gatherers per resource, in the match's order, and last its idle ones. */
    public int[] gatherers() {
        return q.workers(new FactionSlot(faction));
    }

    /** The map's start slots (AI-18); known under fog. */
    public List<StartSlot> startPositions() {
        return q.startPositions();
    }

    /** Its own units. */
    public List<UnitView> units() {
        if (units == null) {
            List<UnitView> own = new ArrayList<>();
            List<UnitView> others = new ArrayList<>();
            int read = 0;
            for (int h : q.unitHandles()) {
                UnitView u = q.unit(h);
                if (u == null) continue;
                read++;
                if (u.faction().value() == faction) {
                    own.add(u);
                    ownHandles.add(h);
                } else if (u.state() != UnitState.GARRISONED
                        && hostileFaction(u.faction().value())
                        && visibleUnit(h)) {
                    others.add(u);
                    observedHealth.put(h, currentHealth(h));
                }
            }
            budget.spend(read);
            units = own;
            List<StartSlot> rawStarts = startPositions();
            List<Vec2d> starts = new ArrayList<>(rawStarts.size());
            for (StartSlot start : rawStarts) {
                starts.add(new Vec2d(start.x() + 0.5, start.z() + 0.5));
            }
            int[] index = {0};
            knowledge = ScoutKnowledge.capture(
                    tick(),
                    new FactionSlot(faction),
                    others,
                    (viewer, candidate) -> true,
                    other -> hostileFaction(other.value()),
                    memory,
                    starts,
                    point -> {
                        int slot = index[0]++;
                        return (slot < 63 && (scoutedStarts & (1L << slot)) != 0)
                                || positivelySees(point.x(), point.z());
                    });
        }
        return units;
    }

    /** Opposing units this faction can see, projected to public target fields only (AI-06, AI-07, AI-18). */
    public List<ScoutKnowledge.Target> enemyUnits() {
        return scoutKnowledge().targets(tick());
    }

    ScoutKnowledge scoutKnowledge() {
        units();
        return Objects.requireNonNull(knowledge);
    }

    /** Whether this faction (or an ally) currently has positive live sight on ({@code x}, {@code z}) (AI-07). */
    public boolean positivelySees(double x, double z) {
        return q.visibleCell(faction, x, z);
    }

    /** A remembered enemy building coordinate, never a building handle to attack (AI-07). */
    public @Nullable Vec2d rememberedDestination(double x, double z) {
        if (soughtRememberedDestination && rememberedFromX == x && rememberedFromZ == z) {
            return rememberedDestination;
        }
        soughtRememberedDestination = true;
        rememberedFromX = x;
        rememberedFromZ = z;
        rememberedDestination = null;
        boolean foundCentre = false;
        double best = Double.POSITIVE_INFINITY;
        for (var building : memory.buildings()) {
            if (!budget.spend(1)) break;
            if (!hostileFaction(building.owner())) continue;
            boolean centre = is(building.template(), q.centreClass(new FactionSlot(building.owner())));
            double bx = building.x() + building.spanX() / 2.0;
            double bz = building.z() + building.spanZ() / 2.0;
            double distance = DetMath.length(bx - x, bz - z);
            if ((centre && !foundCentre) || (centre == foundCentre && distance < best)) {
                best = distance;
                foundCentre = centre;
                rememberedDestination = new Vec2d(bx, bz);
            }
        }
        return rememberedDestination;
    }

    /** The enemy buildings this faction has seen and remembers, in handle order: coordinates and templates, never handles to attack (AI-12). */
    public List<dev.strategos.core.sim.replicate.BuildingMemory.Seen> rememberedEnemyBuildings() {
        List<dev.strategos.core.sim.replicate.BuildingMemory.Seen> out = new ArrayList<>();
        for (var building : memory.buildings()) {
            if (!budget.spend(1)) break;
            if (hostileFaction(building.owner())) {
                out.add(building);
            }
        }
        return out;
    }

    /** Its own buildings. */
    public List<BuildingView> buildings() {
        return buildingsOf(true);
    }

    /** Opposing buildings this faction can see (AI-06, AI-18). */
    public List<BuildingView> enemyBuildings() {
        return buildingsOf(false);
    }

    /** Finished allied civic centres within this faction's own building visibility. */
    List<BuildingView> alliedCentres() {
        List<BuildingView> centres = new ArrayList<>();
        for (BuildingView building : allBuildings()) {
            if (building.faction() >= 0
                    && building.faction() != faction
                    && !hostileFaction(building.faction())
                    && building.state() == 2
                    && isCentre(building)
                    && visibleBuilding(building)) {
                centres.add(building);
            }
        }
        return centres;
    }

    boolean idle(UnitView unit) {
        return unit.state() == UnitState.IDLE
                && owns(unit)
                && q.orders(unit.handle()).isEmpty();
    }

    private boolean visibleUnit(int handle) {
        return omniscient || q.visibleUnit(faction, handle);
    }

    private boolean visibleBuilding(BuildingView building) {
        return omniscient || q.visibleBuilding(faction, building);
    }

    private List<BuildingView> allBuildings() {
        if (all == null) {
            all = q.buildings();
            budget.spend(all.size());
        }
        return all;
    }

    private List<BuildingView> buildingsOf(boolean own) {
        List<BuildingView> out = new ArrayList<>();
        for (BuildingView b : allBuildings()) {
            if (own ? b.faction() == faction : hostileFaction(b.faction()) && visibleBuilding(b)) {
                out.add(b);
            }
        }
        return out;
    }

    /** Whether its faction has explored the cell of ({@code x}, {@code z}): the ground a gather or a site needs (AI-18). */
    public boolean explored(double x, double z) {
        return q.explored(faction, x, z);
    }

    /** The resource nodes. */
    public List<NodeView> nodes() {
        if (nodes == null) {
            nodes = q.nodes();
            budget.spend(nodes.size());
            String premium = premiumResource();
            if (premium != null) {
                nodes = nodes.stream()
                        .filter(n -> !premium.equals(n.resource()))
                        .toList();
            }
        }
        return nodes;
    }

    /** Node {@code id}'s work slots as packed cells ({@code x << 16 | z}): where its gatherers stand. */
    public int[] nodeSlotCells(int id) {
        int[] cells = q.nodeSlotCells(id);
        budget.spend(cells.length);
        return cells;
    }

    /** Why a building of {@code id} at corner ({@code x}, {@code z}) breaks a rule of the ground, or null (AI-02). */
    public @Nullable String placementRefusal(TemplateId id, int x, int z) {
        UnitTemplate t = q.templates().byId(id);
        budget.spend(AiBudget.PROBE);
        return t == null ? "UNKNOWN_TEMPLATE" : q.placementRefusal(t.netIndex(), x, z, faction);
    }

    /** Column ({@code x}, {@code z})'s standing height, NaN for none. */
    public double floorAt(int x, int z) {
        return q.floorAt(x, z);
    }

    /** Whether a footprint blocks column ({@code x}, {@code z}). */
    public boolean footprintAt(int x, int z) {
        return q.footprintAt(x, z);
    }

    /** Whether template {@code id} carries class {@code token}. */
    public boolean is(TemplateId id, String token) {
        UnitTemplate t = q.templates().byId(id);
        return t != null && t.classes().contains(token);
    }

    /** Template {@code id}'s cost in resource {@code resource}, thousandths. */
    public long cost(TemplateId id, String resource) {
        UnitTemplate t = q.templates().byId(id);
        ValuePath path = q.templates().valuePaths().byPath("Cost/resources/" + resource);
        if (t == null || path == null) {
            return 0;
        }
        double v = q.templates().value(t.netIndex(), path.id());
        return Double.isFinite(v) && v > 0 ? Math.round(v * 1000) : 0;
    }

    /** Whether its stock covers template {@code id}'s cost. */
    public boolean affords(TemplateId id) {
        for (String r : resources()) {
            if (stock(r) < cost(id, r)) {
                return false;
            }
        }
        return true;
    }

    /** Technology {@code tech}'s cost in resource {@code resource}, thousandths. */
    public long cost(TechDef tech, String resource) {
        Double units = tech.cost().get(resource);
        return units == null ? 0 : Math.max(0, Math.round(units * 1000));
    }

    /** Whether its stock covers technology {@code tech}'s cost. */
    public boolean affords(TechDef tech) {
        for (String r : resources()) {
            if (stock(r) < cost(tech, r)) {
                return false;
            }
        }
        return true;
    }

    /** Whether the faction has researched the technology {@code id}. */
    public boolean researched(String id) {
        for (TechId t : q.researched(new FactionSlot(faction))) {
            if (t.value().equals(id)) {
                return true;
            }
        }
        return false;
    }

    /** Whether the faction has researched {@code tech}, or an own building holds it in its queue. */
    public boolean hasOrQueues(TechDef tech) {
        if (q.researched(new FactionSlot(faction)).contains(tech.id())) {
            return true;
        }
        int entry = dev.strategos.core.shared.QueueEntry.techEntry(tech.netIndex());
        for (BuildingView b : buildings()) {
            if (b.queue().contains(entry)) {
                return true;
            }
        }
        return false;
    }

    /** Whether building template {@code building} researches {@code tech}: its {@code Researcher/techs}. */
    public boolean researches(TemplateId building, TechDef tech) {
        UnitTemplate t = q.templates().byId(building);
        ValuePath path = q.templates().tokenPaths().byPath("Researcher/techs");
        String techs = t == null || path == null ? null : q.templates().text(t.netIndex(), path.id());
        if (techs == null) {
            return false;
        }
        for (String id : techs.trim().split("\\s+", -1)) {
            if (id.equals(tech.id().value())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether this faction's building template {@code building} trains unit template {@code unit}: its effective
     * {@code Trainer/units} for the faction and its roster. Premium hires use {@link #mercenaries}.
     */
    public boolean trains(TemplateId building, TemplateId unit) {
        for (Hire hire : mercenaries()) {
            if (hire.unit().equals(unit)) {
                return false;
            }
        }
        return q.trains(new FactionSlot(faction), building, unit);
    }

    /** The building {@code u}'s current order builds, or 0 when it builds none. */
    public int buildingSite(UnitView u) {
        List<OrderQueues.Order> orders = ownOrders(u);
        return orders.isEmpty() || orders.get(0).kind() != OrderKind.BUILD
                ? 0
                : orders.get(0).target();
    }

    /** Whether {@code u}'s current order is to build: a builder on its way or at work. */
    public boolean building(UnitView u) {
        List<OrderQueues.Order> orders = ownOrders(u);
        return !orders.isEmpty() && orders.get(0).kind() == OrderKind.BUILD;
    }

    /** The resource unit {@code u} is set to gather, by its current order, or null when it gathers nothing. */
    public @Nullable String gathering(UnitView u) {
        List<OrderQueues.Order> orders = ownOrders(u);
        if (orders.isEmpty() || orders.get(0).kind() != OrderKind.GATHER) {
            return null;
        }
        int node = orders.get(0).target();
        List<NodeView> all = nodes(); // ids 1 to count in order (M13 T1: the read was a scan of every node)
        if (node >= 1 && node <= all.size() && all.get(node - 1).id() == node) {
            return all.get(node - 1).resource();
        }
        for (NodeView n : all) { // never in practice: the list is in id order
            if (n.id() == node) {
                return n.resource();
            }
        }
        return null;
    }

    private List<OrderQueues.Order> ownOrders(UnitView unit) {
        return owns(unit) ? q.orders(unit.handle()) : List.of();
    }

    private boolean owns(UnitView unit) {
        if (unit.faction().value() != faction) return false;
        units();
        return ownHandles.contains(unit.handle());
    }

    /** What template net index {@code index} fights as: one of the {@code ROLE_} constants (AI-03). */
    public int roleOf(int index) {
        int[] r = roles;
        if (r == null) {
            r = new int[q.templates().indexCount()];
            java.util.Arrays.fill(r, -1);
            roles = r;
        }
        if (index < 0 || index >= r.length || !q.templates().has(index)) {
            return ROLE_NONE;
        }
        if (r[index] < 0) {
            List<String> c = q.templates().byIndex(index).classes();
            r[index] = c.contains("Cavalry")
                    ? ROLE_HORSE
                    : c.contains("Archer") ? ROLE_ARCHER : c.contains("Infantry") ? ROLE_SPEAR : ROLE_NONE;
        }
        return r[index];
    }

    /** What unit {@code u} fights as. */
    public int role(UnitView u) {
        return roleOf(u.templateIndex());
    }

    public int role(ScoutKnowledge.Target target) {
        return roleOf(templateIndex(target.template()));
    }

    private int templateIndex(TemplateId id) {
        UnitTemplate template = q.templates().byId(id);
        return template == null ? -1 : template.netIndex();
    }

    /** What unit {@code u} cost to train, all resources together, whole units: its worth in a fight (AI-03). */
    public double worth(UnitView u) {
        return worth(u.template(), u.templateIndex());
    }

    public double worth(ScoutKnowledge.Target target) {
        return worth(target.template(), templateIndex(target.template()));
    }

    private double worth(TemplateId template, int index) {
        double[] w = worths;
        if (w == null) {
            w = new double[q.templates().indexCount()];
            java.util.Arrays.fill(w, Double.NaN);
            worths = w;
        }
        if (index < 0 || index >= w.length || !q.templates().has(index)) {
            return 0;
        }
        if (Double.isNaN(w[index])) {
            long sum = 0;
            for (String r : resources()) {
                sum += cost(template, r);
            }
            w[index] = sum / 1000.0;
        }
        return w[index];
    }

    /** Unit {@code u}'s health as a fraction of its most, 1 for a unit without a maximum. */
    public double health(UnitView u) {
        return owns(u) ? currentHealth(u.handle()) : 1;
    }

    public double health(ScoutKnowledge.Target target) {
        return scoutKnowledge().observedAt() == tick() ? observedHealth.getOrDefault(target.handle(), 1) : 1;
    }

    private double currentHealth(int handle) {
        double max = q.maxHitPoints(handle);
        return max > 0 ? Math.min(1, q.hitPoints(handle) / max) : 1;
    }

    /** The unit {@code u}'s current order attacks, or 0 when its first order attacks none. */
    public int attackTarget(UnitView u) {
        List<OrderQueues.Order> orders = ownOrders(u);
        return !orders.isEmpty() && orders.get(0).kind() == OrderKind.ATTACK
                ? orders.get(0).target()
                : 0;
    }

    /** Whether unit {@code u}'s current order is to burn building {@code building}. */
    public boolean burning(UnitView u, int building) {
        List<OrderQueues.Order> orders = ownOrders(u);
        return !orders.isEmpty()
                && orders.get(0).kind() == OrderKind.BURN
                && orders.get(0).target() == building;
    }

    /** Whether unit {@code u}'s current order is to capture building {@code building} (AI-08). */
    public boolean capturing(UnitView u, int building) {
        List<OrderQueues.Order> orders = ownOrders(u);
        return !orders.isEmpty()
                && orders.get(0).kind() == OrderKind.CAPTURE
                && orders.get(0).target() == building;
    }

    /** Building {@code building}'s capture points in thousandths, 0 when it cannot be captured (AI-08). */
    public long captureTotal(int building) {
        return q.captureTotal(building);
    }

    /** Building {@code building}'s owner's regeneration a second in thousandths, its garrison's included (AI-08). */
    public long captureRegen(int building) {
        return q.captureRegen(building);
    }

    /** Unit {@code handle}'s capture strength in thousandths a second (AI-08). */
    public long captureStrength(int handle) {
        return q.captureStrength(handle);
    }

    /** The places free in building {@code building} for unit {@code handle}; 0 when it does not admit it (AI-08). */
    public int garrisonRoom(int handle, int building) {
        return q.garrisonRoom(handle, building);
    }

    /** The faction owning the territory under column ({@code x}, {@code z}), -1 for neutral or unexplored enemy land (AI-08, AI-07). */
    public int territoryOwner(int x, int z) {
        int raw = q.territoryOwner(x, z);
        if (omniscient || raw < 0 || !hostileFaction(raw) || explored(x, z)) {
            return raw;
        }
        return -1;
    }

    /** The most own buildings of {@code id} the faction may have now, 0 for no limit (AI-08). */
    public int buildingLimit(TemplateId id) {
        UnitTemplate t = q.templates().byId(id);
        return t == null ? 0 : q.buildingLimit(t.netIndex(), faction);
    }

    /** Whether the research command's rule would take {@code tech} at own finished building {@code b} but for price and queue room (AI-09). */
    public boolean canResearch(BuildingView b, TechDef tech) {
        return q.researchable(b.handle(), tech);
    }

    /** Whether only {@code tech}'s requirements keep it from being researched at own building {@code b} (AI-09). */
    public boolean blockedByRequirements(BuildingView b, TechDef tech) {
        return q.researchBlockedByRequirements(b.handle(), tech);
    }

    /** Unit {@code u}'s rank (CMB-11): 0 for none. */
    public int rank(UnitView u) {
        return q.rank(u.handle());
    }

    /** The formation unit {@code u} keeps a place in (ORD-06), 0 for none. */
    public int formation(UnitView u) {
        return q.formationOf(u.handle());
    }

    /** Whether unit {@code u} has ability {@code ability} and it is off cooldown (UNIT-10). */
    public boolean abilityReady(UnitView u, String ability) {
        for (dev.strategos.core.content.AbilityDef def : q.templates().abilitiesOf(u.templateIndex())) {
            if (def.id().equals(ability)) {
                return q.abilityCooldown(u.handle(), ability) == 0;
            }
        }
        return false;
    }

    /** Whether unit {@code u}'s current order is a fight: it attacks a target or engages one met on its way (AI-13). */
    public boolean fighting(UnitView u) {
        List<OrderQueues.Order> orders = ownOrders(u);
        return !orders.isEmpty()
                && (orders.get(0).kind() == OrderKind.ATTACK || orders.get(0).kind() == OrderKind.ENGAGE);
    }

    /** Whether unit {@code u}'s current order is to go into a building (BLD-16). */
    public boolean garrisoning(UnitView u) {
        List<OrderQueues.Order> orders = ownOrders(u);
        return !orders.isEmpty() && orders.get(0).kind() == OrderKind.GARRISON;
    }

    /** The own units inside building {@code building}, as the faction sees them (AI-09's healing). */
    public List<UnitView> occupants(int building) {
        List<UnitView> out = new ArrayList<>();
        for (int h : q.garrisonOccupants(building)) {
            UnitView u = q.unit(h);
            if (u != null && u.faction().value() == faction) {
                out.add(u);
            }
        }
        budget.spend(out.size());
        return out;
    }
}
