package dev.strategos.core.sim;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.ScenarioScript.Event;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.diag.MatchLog;
import dev.strategos.core.protocol.FactionPresentation;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.build.BuildingLife;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.civ.FactionCivs;
import dev.strategos.core.sim.civ.RuleCatalogue;
import dev.strategos.core.sim.combat.Damage;
import dev.strategos.core.sim.combat.HealthStore;
import dev.strategos.core.sim.combat.ShotStore;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.econ.CarryStore;
import dev.strategos.core.sim.econ.Costs;
import dev.strategos.core.sim.econ.EconomyChecks;
import dev.strategos.core.sim.econ.GatherRates;
import dev.strategos.core.sim.econ.Ledger;
import dev.strategos.core.sim.econ.NodeIndex;
import dev.strategos.core.sim.econ.NodeStore;
import dev.strategos.core.sim.econ.Treasury;
import dev.strategos.core.sim.garrison.GarrisonStore;
import dev.strategos.core.sim.nav.AbstractTravel;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.Material;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PathStore;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.nav.TerrainEdits;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.core.sim.order.OrderQueues;
import dev.strategos.core.sim.order.StanceStore;
import dev.strategos.core.sim.prod.Population;
import dev.strategos.core.sim.replicate.BuildingMemories;
import dev.strategos.core.sim.scenario.ScenarioRuntime;
import dev.strategos.core.sim.spatial.SpatialQueries;
import dev.strategos.core.sim.stats.StatService;
import dev.strategos.core.sim.vision.VisionSystem;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Everything a snapshot holds plus per-tick scratch, with no Minecraft reference. Public accessors, because the systems
 * live in {@code sim.*} subpackages; not {@code @CoreApi}, so the mod cannot reach it (B2).
 */
public final class MatchState {
    /** The first group id: 0 means an order given to one unit alone. */
    public static final int FIRST_GROUP = 1;

    private long tick;
    private final PendingFootprints pendingFootprints = new PendingFootprints();
    private MatchConfig config;
    private final PlayState play;
    private final MatchPlay matchPlay;
    private final MatchScratch scratch = new MatchScratch();
    private TemplateSet templates;
    private final EntityStore entities;
    private final MatchUnits units;
    private final ShotStore shots = new ShotStore();
    private final MatchEconomy economy;
    private final List<Damage> damage = new ArrayList<>();
    private final ScenarioRuntime scenario = new ScenarioRuntime();
    private final MatchBus bus = new MatchBus();
    private final StatService stats;
    private @Nullable VisionSystem visionSystem;
    /** The map's start slots (AI-18); not saved — a restored match sets them from the map again. */
    private final SpatialQueries spatial;

    private final ArrayDeque<CommandEnvelope> pendingCommands = new ArrayDeque<>();
    private final List<OutputEvent> outputs = new ArrayList<>();
    private final MatchLog log;
    private BodyFrame.Builder frame = BodyFrame.builder(0);
    private TickInputs input;
    private int nextGroup = FIRST_GROUP;
    private final MatchTerrain terrain;
    private final boolean legacyReplay;
    private final boolean territoryDecayEnabled;
    private final RuleCatalogue catalogue;
    private FactionCivs civs;
    private final MobilityCache mobilityCache = new MobilityCache(this);
    private final NodeStore nodes = new NodeStore();
    private final BuildingStore buildings = new BuildingStore();
    private final BuildingMemories buildingMemories;
    private final NodeIndexCache nodeIndex = new NodeIndexCache(this);

    MatchState(MatchConfig config, TemplateSet templates, EntityStore entities, MatchLog log) {
        this(config, templates, RuleCatalogue.DEFAULT, entities, log);
    }

    MatchState(MatchConfig config, TemplateSet templates, RuleCatalogue catalogue, EntityStore entities, MatchLog log) {
        this(config, templates, catalogue, entities, log, false, true);
    }

    MatchState(
            MatchConfig config,
            TemplateSet templates,
            RuleCatalogue catalogue,
            EntityStore entities,
            MatchLog log,
            boolean legacyReplay,
            boolean recordedTemplates) {
        this.config = config;
        this.legacyReplay = legacyReplay;
        this.territoryDecayEnabled = !legacyReplay || recordedTemplates;
        this.buildingMemories = new BuildingMemories(config);
        this.catalogue = catalogue;
        this.civs = FactionCivs.bind(config, templates, catalogue); // refuses a civilisation or a rule the set lacks
        this.matchPlay = new MatchPlay(config, templates);
        this.play = new PlayState(this, config);
        this.templates = templates;
        mobilityCache.rebuild();
        this.entities = entities;
        this.units = new MatchUnits(entities);
        this.log = log;
        this.stats =
                new StatService(templates, config.factions() + 1, units.identity(), bus); // the players' and Gaia's
        this.economy = new MatchEconomy(config.factions(), config.rules().economy(), stats);
        this.spatial = new SpatialQueries(config.bounds(), templates);
        this.input = TickInputs.empty(0);
        this.terrain = new MatchTerrain(this);
        MatchStateIo.init(this, entities.highWater());
    }

    /** Whether recorded inputs are replaying under the pre-M15 fog and placement rules. */
    public boolean legacyReplay() {
        return legacyReplay;
    }

    /** A legacy recording replayed with newer content cannot acquire newer template-driven decay. */
    public boolean territoryDecayEnabled() {
        return territoryDecayEnabled;
    }

    /** The published terrain: a copy-on-write grid, so a job keeps the one it captured. */
    public SurfaceGrid surfaces() {
        return terrain.surfaces();
    }

    /** The initial floor at match-local (x, z) before hidden edits or footprints, or live floor if unchanged. */
    public double baselineFloor(int x, int z) {
        return terrain.baselineFloor(x, z);
    }

    /** The original navigable water surface, or NaN where there was none. */
    public double baselineWaterFloor(int x, int z) {
        return terrain.baselineWaterFloor(x, z);
    }

    /** The derived grid whose clearance fits this unit, including the large class's page halo. */
    public SurfaceGrid surfacesFor(int index) {
        return terrain.surfaces(mobility(index));
    }

    public MobilityClass mobility(int index) {
        return mobilityCache.of(index);
    }

    public boolean hasLargeMobility() {
        return mobilityCache.hasLarge();
    }

    /**
     * Whether any live unit is of the large class: what the per-tick work for large bodies (UNIT-06) depends on, so a
     * match without horsemen pays nothing though the template set holds one. Kept by {@link #spawnUnit} and {@link
     * #removeUnit}; recounted once after a template swap or a build over restored units.
     */
    public boolean hasLiveLargeUnits() {
        return mobilityCache.hasLiveLarge();
    }

    /** Whether the template set has a naval template: content that can put a ship on the water (PATH-14). */
    public boolean hasNavalContent() {
        return mobilityCache.hasNaval();
    }

    /** Whether any live unit is of the naval class: what asks for the water grid. */
    public boolean hasLiveNavalUnits() {
        return mobilityCache.hasLiveNaval();
    }

    public boolean hasFootprints() {
        return terrain.hasFootprints();
    }

    public SurfaceGrid surfaces(MobilityClass mobility) {
        return terrain.surfaces(mobility);
    }

    public long navigationBytes() {
        return terrain.navigationBytes();
    }

    public int changedPageCount(MobilityClass mobility) {
        return terrain.changedPageCount(mobility);
    }

    public int changedPage(int k, MobilityClass mobility) {
        return terrain.changedPage(k, mobility);
    }

    /**
     * Publishes a rebuilt page; a page outside the match's grid is refused. A page whose slice differs from the one
     * last known there counts as changed this tick: routes across it are asked for again (PATH-15). The core's own
     * edits and footprints are laid over the slice (M3 spec §1.6 row 5): those up to the capture's sample tick are in
     * it already and are forgotten, the rest are applied by rebuilding the page here.
     */
    public void publish(TerrainPage page) {
        terrain.publish(page);
    }

    /** Publishes a tick's rebuilt pages at once, in their order, so the grid's components are joined once. */
    public void publishAll(List<TerrainPage> pages) {
        terrain.publishAll(pages);
    }

    /**
     * The materials in the box (x0..x1, y0..y1, z0..z1), match-local x and z, absolute y, as the core now sees its
     * terrain: each page's last slice, less every voxel the core has edited since (ECO-03). Positions are packed by
     * {@link NodeStore#pack}; the result is in position order.
     */
    public List<long[]> materialsIn(int x0, int y0, int z0, int x1, int y1, int z1, MaterialKind kind) {
        return terrain.materials().in(x0, y0, z0, x1, y1, z1, kind);
    }

    /**
     * The material at match-local (x, z) and absolute height y as the core now sees its terrain, or null: none, or one
     * the core has taken away.
     */
    public @Nullable Material materialAt(int x, int y, int z) {
        return terrain.materials().at(x, y, z);
    }

    /** Whether this local marker cell is dry and replaceable directly above a standable full-height support. */
    public boolean supportsMarker(int x, int y, int z) {
        return terrain.materials().supportsMarker(x, y, z);
    }

    /** The match's resource nodes (ECO-02). */
    public NodeStore nodes() {
        return nodes;
    }

    /** The match's buildings (BLD-01). */
    public BuildingMemories buildingMemories() {
        return buildingMemories;
    }

    public BuildingStore buildings() {
        return buildings;
    }

    /** Building {@code handle}'s blueprint. */
    public Blueprint blueprintOf(int handle) {
        return MatchStateIo.blueprintOf(this, handle);
    }

    /** The actual material of a building block, shared by construction, repair and restore. Owner zero is neutral. */
    public String buildingMaterial(int owner, Blueprint blueprint, int block) {
        return MatchStateIo.buildingMaterial(this, owner, blueprint, block);
    }

    /** Building {@code handle} of a computer player was destroyed: its rebuilder is told where it stood (AI-04). */
    public void recordLoss(int handle) {
        matchPlay.recordLoss(this, handle);
    }

    /** Where building {@code handle} stands. */
    public Footprint footprintOf(int handle) {
        Blueprint b = blueprintOf(handle);
        return buildings.footprint(handle, b.sizeX(), b.sizeZ());
    }

    /**
     * Building {@code handle}'s most hit points: {@code Health/max} through its faction's modifiers, rising with its
     * construction from a thousandth of it at the foundation (BLD-03).
     */
    public double buildingMaxHp(int handle) {
        return BuildingLife.maxHp(this, handle);
    }

    /**
     * A finished building at once (BLD-01's instant placement, for scenarios and tests): its footprint's columns are
     * blocked for units, and the writer is asked to clear its volume and place its blocks in build order. Its handle.
     */
    public int placeComplete(int template, int faction, Footprint at, int baseY) {
        return BuildingLife.placeComplete(this, template, faction, at, baseY);
    }

    /**
     * Building {@code handle} falls (BLD-01: 0 hit points): its blocks above its floor layer go, the floor stays as a
     * foundation; its columns are released, and the core's terrain gets the air the writer will leave.
     */
    public void destroyBuilding(int handle) {
        BuildingLife.destroy(this, handle);
    }

    /** A node added after discovery, a field's (ECO-09): its id; the index is built again on its next use. */
    public int addNode(
            MaterialKind kind,
            int resource,
            int subtype,
            long perBlock,
            long amount,
            double anchorX,
            double anchorZ,
            int baseY,
            long[] blocks,
            int[] slots) {
        return MatchStateIo.addNode(
                this, kind, resource, subtype, perBlock, amount, anchorX, anchorZ, baseY, blocks, slots);
    }

    /** Where the nodes are, built on first use after discovery or a restore. */
    public NodeIndex nodeIndex() {
        return nodeIndex.get();
    }

    void invalidateNodeIndex() {
        nodeIndex.invalidate();
    }

    /**
     * The core sets a voxel itself, at match-local column (x, z) and absolute height y: a log it removed, a footprint
     * it cleared. Its page is rebuilt in this tick's WORLD phase; the writer makes the block follow.
     */
    public void editVoxel(int x, int y, int z, short cls) {
        terrain.editVoxel(x, y, z, cls);
    }

    /** Whether a building's footprint blocks match-local column (x, z). */
    public boolean footprintAt(int x, int z) {
        return terrain.footprintAt(x, z);
    }

    /** Blocks a footprint column (BLD-01); its page is rebuilt in this tick's WORLD phase. */
    public void blockColumn(int x, int z) {
        pendingFootprints.note(this, PendingFootprints.BLOCK, x, z, 0);
        terrain.blockColumn(x, z);
    }

    /** Blocks a restored footprint's column, before the pages are published: no rebuild follows. */
    public void restoreColumn(int x, int z) {
        terrain.restoreColumn(x, z);
    }

    /** Releases a footprint column; its page is rebuilt in this tick's WORLD phase. */
    public void releaseColumn(int x, int z) {
        if (terrain.footprintAt(x, z)) pendingFootprints.note(this, PendingFootprints.RELEASE, x, z, 0);
        terrain.releaseColumn(x, z);
    }

    /**
     * Lays a walkable top at match-local height {@code y} over footprint column (x, z) (BLD-14), infantry only. A top
     * already there, or none that fits, changes nothing; one that evicts the lowest of a full column's tops is kept as
     * that top's lowering and then the raise, so that undoing both gives the column back exactly.
     */
    public void raiseTop(int x, int z, int y, boolean restored) {
        boolean had = terrain.topAt(x, z, y * 16);
        int lowest = terrain.footprints().fullColumnLowest(x, z);
        terrain.raiseTop(x, z, y, restored);
        if (!restored && !had && terrain.topAt(x, z, y * 16)) {
            if (lowest != 0 && !terrain.topAt(x, z, lowest * 16)) {
                pendingFootprints.note(this, PendingFootprints.LOWER, x, z, lowest);
            }
            pendingFootprints.note(this, PendingFootprints.RAISE, x, z, y);
        }
    }

    /** Takes that top away; its page is rebuilt in this tick's WORLD phase. */
    public void lowerTop(int x, int z, int y) {
        if (terrain.topAt(x, z, y * 16)) pendingFootprints.note(this, PendingFootprints.LOWER, x, z, y);
        terrain.lowerTop(x, z, y);
    }

    /** The footprint changes still waiting for a rebuild of their page, as a snapshot keeps them. */
    List<Integer> savePendingFootprints() {
        return pendingFootprints.save();
    }

    /** Takes a snapshot's waiting footprint changes off the overlay, before the pages are published. */
    void undoPendingFootprints(List<Integer> ops) {
        PendingFootprints.undo(terrain.footprints(), ops);
    }

    PendingFootprints pendingFootprints() {
        return pendingFootprints;
    }

    /** Whether footprint column (x, z) has a walkable top at floor {@code floor}, in 1/16 block above the match's floor. */
    public boolean topAt(int x, int z, int floor) {
        return terrain.topAt(x, z, floor);
    }

    /**
     * WORLD: rebuilds every page the core edited this tick, from its last slice, and publishes them as changed. A page
     * not captured yet gets its edits when it is first published.
     */
    public void rebuildEdited() {
        terrain.rebuildEdited();
    }

    /** The core's own terrain edits (M3 spec §1.6 row 5). */
    public TerrainEdits terrainEdits() {
        return terrain.terrainEdits();
    }

    /** How many pages changed this tick. */
    public int changedPageCount() {
        return terrain.changedPageCount();
    }

    /** This tick's {@code k}th changed page, by index {@code z * pagesX + x}, in publication order. */
    public int changedPage(int k) {
        return terrain.changedPage(k);
    }

    /** Pages whose slice is known, in page order, for snapshots. */
    public List<PageRef> pageRefs() {
        return terrain.pageRefs();
    }

    MatchTerrain terrain() {
        return terrain;
    }

    /** Whether column ({@code x}, {@code z}) holds a naval cell on the page's last slice; true for a page with none. */
    public boolean openWaterAt(int x, int z) {
        byte[] bytes = terrain.pageSlice(((z >> 4) * ((config.bounds().sizeX() + 15) >> 4)) + (x >> 4));
        return bytes == null || PageBuilder.hasNavalCell(VoxelSlice.decode(bytes), x & 15, z & 15);
    }

    /**
     * The absolute height of the lowest water voxel of the run directly under height {@code y} at column ({@code x},
     * {@code z}) (a fish shoal's bed, UNIT-08), or {@link Integer#MIN_VALUE} when the column's page is not resident or
     * the voxel under {@code y} is no water, the run reaches the band's floor, or the voxel under the run is not solid.
     */
    public int waterBedAt(int x, int y, int z) {
        byte[] bytes = terrain.pageSlice(((z >> 4) * ((config.bounds().sizeX() + 15) >> 4)) + (x >> 4));
        if (bytes == null) {
            return Integer.MIN_VALUE;
        }
        VoxelSlice slice = VoxelSlice.decode(bytes);
        int base = config.bounds().minY() + slice.base();
        int level = y - 1 - base;
        if (level < 0
                || level >= slice.height()
                || !BlockClass.is(slice.get(x & 15, level, z & 15), BlockClass.WATER)) {
            return Integer.MIN_VALUE;
        }
        while (level > 0 && BlockClass.is(slice.get(x & 15, level - 1, z & 15), BlockClass.WATER)) {
            level--;
        }
        if (level == 0) {
            return Integer.MIN_VALUE; // the band's floor, and no bed found: nothing is known to hold a pickle up
        }
        short below = slice.get(x & 15, level - 1, z & 15);
        if (BlockClass.is(below, BlockClass.PASSABLE) || BlockClass.is(below, BlockClass.HAZARD)) {
            return Integer.MIN_VALUE; // a bed that is not solid ground
        }
        return base + level;
    }

    /** Marks a non-resident page as wanted this tick (at most one {@link PageWanted} per tick). */
    public void wantPage(int pageIndex) {
        terrain.wantPage(pageIndex);
    }

    /** Marks a non-resident page as the next of a followed group (at most one follow {@link PageWanted} per tick). */
    public void followPage(int pageIndex) {
        terrain.followPage(pageIndex);
    }

    /** Starts a tick: its number and inputs, a cleared output list and a new body frame. */
    void beginTick(TickInputs in) {
        tick = in.tick();
        input = in;
        outputs.clear();
        terrain.beginTick();
        frame = BodyFrame.builder(entities.aliveCount());
        scratch.beginTick();
    }

    void setTick(long tick) {
        this.tick = tick;
    }

    /** Grows every per-unit store to hold {@code size} indices. */
    public void ensureCapacity(int size) {
        MatchStateIo.ensureCapacity(this, size);
    }

    /** The damage each unit has taken (CMB-01). */
    public HealthStore health() {
        return units.health();
    }

    /** What stances need beyond the templates: the ones players set, and the spots of defensive units (CMB-05). */
    public StanceStore stances() {
        return units.stances();
    }

    /** Who is inside which building (BLD-16). */
    public GarrisonStore garrison() {
        return units.garrison();
    }

    /**
     * Whether unit {@code index} is inside a building (BLD-16): it keeps its handle, hit points and orders but has no
     * place in the world, so the systems that move, target, hit or count bodies pass it by.
     */
    public boolean garrisoned(int index) {
        return units.ai().garrisoned(index);
    }

    public ShotStore shots() {
        return shots;
    }

    /** A damage packet for this tick's COMBAT phase, after those already queued. */
    public void queueDamage(Damage packet) {
        MatchStateIo.queueDamage(this, damage, packet);
    }

    /** This tick's damage packets, in their order; the queue is empty after. */
    public List<Damage> takeDamage() {
        return MatchStateIo.takeDamage(damage);
    }

    /**
     * Takes a dead unit out of the match: its index is freed with a new generation, so its handle is stale everywhere
     * (path results and waiting requests for it are dropped on arrival); a unit spawned there later resets every store.
     */
    public void removeUnit(int handle) {
        UnitLifecycle.remove(this, handle);
    }

    /**
     * A new unit of template {@code template} for {@code faction} at (x, y, z), facing {@code yaw}, idle, with every
     * store reset; it takes its population (ECO-06). Its handle; {@link UnitCreated} tells the mod.
     */
    public int spawnUnit(int template, int faction, double x, double y, double z, float yaw) {
        int handle = UnitLifecycle.spawn(this, template, faction, x, y, z, yaw);
        scenario.signal(Event.UNIT_CREATED);
        return handle;
    }

    /**
     * Gaia's slot (ECO-16): the one after the players', seated by nobody, whose units are the match's animals. It has
     * stats but no treasury, population, computer player or victory.
     */
    public int gaia() {
        return config.factions();
    }

    /** What the match derives or measures as it runs, neither hashed nor saved. */
    public MatchScratch scratch() {
        return scratch;
    }

    /** The territory, capture, gate and breach state of the match. */
    public PlayState play() {
        return play;
    }

    MatchPlay matchPlay() {
        return matchPlay;
    }

    /** Who is a friend (M9 spec §2.1): MATCH-06's teams, read live from the current diplomacy. */
    public Allies allies() {
        return matchPlay.allies();
    }

    /** What unit {@code i} takes of its faction's population: its {@code Cost/population}, 0 for none (ECO-06). */
    public int unitPopulation(int i) {
        return PopulationCost.ofUnit(stats, i);
    }

    /** What a unit of {@code template} for {@code faction} takes of the population. */
    public int templatePopulation(int template, int faction) {
        return PopulationCost.ofTemplate(stats, template, faction);
    }

    /** The most population {@code faction} may use now: its {@code PopulationRule}'s cap, the one source of it. */
    public int populationCap(int faction) {
        return civs.rules(faction).population().cap(economy.population(), faction);
    }

    /** The factions' population counters (ECO-06). */
    public Population population() {
        return economy.population();
    }

    /** Unit {@code i} ({@code handle}) gives up the work slot it holds, if any (ECO-05). */
    public void releaseClaim(int i, int handle) {
        UnitLifecycle.releaseClaim(this, i, handle);
    }

    /** Unit {@code i} drops what it carries: lost to everyone, as the ledger records. */
    public void dropLoad(int i) {
        UnitLifecycle.dropLoad(this, i);
    }

    /** What each unit carries and the slot it holds (ECO-05). */
    public CarryStore carry() {
        return economy.carry();
    }

    /** Where gathered resources come from and go (ECO-05). */
    public Ledger ledger() {
        return economy.ledger();
    }

    /** Gathering rates and carry capacities through the modifiers (ECO-05). */
    public GatherRates gatherRates() {
        return economy.gatherRates();
    }

    /**
     * The first resource balance that does not hold (ECO-05, {@link Ledger}), or null: checked in FINAL each step, the
     * treasury's beside it.
     */
    public @Nullable String economyBroken() {
        return EconomyChecks.broken(this);
    }

    public long tick() {
        return tick;
    }

    public DiplomacyState diplomacy() {
        return matchPlay.diplomacy();
    }

    public FactionPresentation presentation() {
        return matchPlay.presentation();
    }

    /** Single-writer application of a validated journaled control command; bindings and teams never change. */
    public void setControl(PlayerSlot grantor, PlayerSlot recipient, boolean granted) {
        matchPlay.setControl(grantor, recipient, granted);
    }

    /** Single-writer application of a validated SET_RELATION (MATCH-11): one stance, effective at once. */
    public void setStance(int from, int to, int stance) {
        matchPlay.setStance(play(), from, to, stance);
    }

    public MatchConfig config() {
        return config;
    }

    /** A journaled rule change's rules (MATCH-01): the config carries them, and the population takes its maximum. */
    public void setRules(MatchRules rules) {
        config = config.withRules(rules);
        economy.population().setMax(rules.economy().populationMax());
    }

    /** What each faction has researched (TECH-01). */
    public MatchStats matchStats() {
        return matchPlay.matchStats();
    }

    public Progress progress() {
        return matchPlay.progress();
    }

    /** The factions the computer plays (AI-01). */
    public AiSlots aiSlots() {
        return matchPlay.aiSlots();
    }

    /** Who has lost and whether the match is over (MATCH-01). */
    public Outcome outcome() {
        return matchPlay.outcome();
    }

    public TemplateSet templates() {
        return templates;
    }

    /**
     * Whether unit {@code i} may gather {@code resource}'s {@code subtype}: it can (a rate and a capacity) and its
     * faction's civilisation uses the resource (CIV-05). The one test every gather order, rally and AI choice makes.
     */
    public boolean canGather(int i, int resource, int subtype) {
        return MatchStateIo.canGather(this, i, resource, subtype);
    }

    /** The rule variants this match's civilisations may select; the same through restore and replay (CIV-05). */
    public RuleCatalogue catalogue() {
        return catalogue;
    }

    /** Each faction's civilisation bound to the set (CIV-01). */
    public FactionCivs civs() {
        return civs;
    }

    public EntityStore entities() {
        return entities;
    }

    public IdentityStore identity() {
        return units.identity();
    }

    public MotionStore motion() {
        return units.motion();
    }

    public OrderQueues orders() {
        return units.orders();
    }

    public AiStateStore ai() {
        return units.ai();
    }

    /** Units travelling across pages the core holds only as summaries (CORE-09). */
    public AbstractTravel abstractTravel() {
        return units.abstractTravel();
    }

    public PathStore paths() {
        return units.paths();
    }

    /** Where units and static entities are, for range queries (CORE-08). */
    public SpatialQueries spatial() {
        return spatial;
    }

    /** Every faction's resources and their counters (ECO-01). */
    public Treasury treasury() {
        return economy.treasury();
    }

    /** What templates cost each faction (ECO-01). */
    public Costs costs() {
        return economy.costs();
    }

    /** The fog-of-war vision, or null for a state no kernel runs (FOW-01). */
    public @Nullable VisionSystem visionSystem() {
        return visionSystem;
    }

    void setVisionSystem(VisionSystem vision) {
        this.visionSystem = vision;
    }

    /** The map's start slots for the AI (AI-18), the config's; empty for a match on no map. */
    public List<StartSlot> startPositions() {
        return config.starts();
    }

    /** Every unit's numbers, through the modifier pipeline (ADR-0013). */
    public StatService stats() {
        return stats;
    }

    public ScenarioRuntime scenario() {
        return scenario;
    }

    public void endScenario(int winnerFaction) {
        outcome().hold(winnerFaction);
        outcome().clearDefeat(winnerFaction);
        VictoryResolution.end(this, List.of(winnerFaction));
    }

    public MatchBus bus() {
        return bus;
    }

    /** Commands waiting to apply, FIFO; part of the snapshot. */
    public ArrayDeque<CommandEnvelope> pendingCommands() {
        return pendingCommands;
    }

    /** This tick's output events, cleared when a tick starts. */
    public List<OutputEvent> outputs() {
        return outputs;
    }

    /** This tick's body poses. */
    public BodyFrame.Builder frame() {
        return frame;
    }

    /** A new group id for the orders of one command to several units (ORD-02); ids are never reused. */
    public int newGroup() {
        return nextGroup++;
    }

    /** The id the next group gets. */
    public int nextGroup() {
        return nextGroup;
    }

    void setNextGroup(int next) {
        this.nextGroup = next;
    }

    /** Takes the set a swap was approved for; {@link TemplateSwap} does the rest. */
    MobilityCache mobilityCache() {
        return mobilityCache;
    }

    void setTemplates(TemplateSet set) {
        templates = set;
        civs = FactionCivs.bind(
                config, set, catalogue); // TemplateSwap checked that the set has every civilisation in use
    }

    /** One guard for both the server reload and INGEST, before any template-dependent state changes. */
    public @Nullable String templateSwapProblem(TemplateSet next) {
        return TemplateSwap.problem(this, next);
    }

    /** This tick's inputs, which INGEST reads. */
    public TickInputs input() {
        return input;
    }

    public MatchLog log() {
        return log;
    }
}
