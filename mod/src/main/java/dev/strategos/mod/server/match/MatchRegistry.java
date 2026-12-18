package dev.strategos.mod.server.match;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.port.JobExecutor;
import dev.strategos.core.port.MetricsSink;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.PlayerAuthority;
import dev.strategos.core.protocol.SetRelation;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.ObserverScope;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.FullSetupPlan;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.map.MapGenerationRequest;
import dev.strategos.core.sim.territory.TerritoryRules;
import dev.strategos.core.sim.victory.VictoryRules;
import dev.strategos.mod.StrategosSettings;
import dev.strategos.mod.server.area.AreaRecord;
import dev.strategos.mod.server.area.AreaRegistry;
import dev.strategos.mod.server.area.AreaState;
import dev.strategos.mod.server.body.SpawnBudget;
import dev.strategos.mod.server.content.MapPackage;
import dev.strategos.mod.server.persist.AreaTerrainStore;
import dev.strategos.mod.server.persist.MatchData;
import dev.strategos.mod.server.persist.RegistryData;
import dev.strategos.mod.server.persist.ReplayFiles;
import dev.strategos.mod.server.world.ArenaPolicy;
import dev.strategos.mod.server.world.BlockClassTable;
import dev.strategos.mod.server.world.BlockWriter;
import dev.strategos.mod.server.world.MaterialTable;
import dev.strategos.mod.server.world.RegionPolicy;
import dev.strategos.mod.server.world.SpacePolicy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/**
 * The server's matches, in id order: the only way to make, find, pause, drop, unload or restore one. A saved
 * (persistent) match has a record in the registry blob and a blob of its own; both load on server start and save at
 * autosave and on stop. In an arena world a player's match takes the next slot and holds chunk tickets over its space
 * until it is disposed ({@link ArenaPolicy}). Server thread only.
 */
public final class MatchRegistry {
    public static final int MIN_SIZE = 8;
    public static final int MAX_SIZE = 512;
    public static final int MAX_HEIGHT = 128;

    /** Two matches must keep this many blocks apart. */
    public static final int MARGIN = 2;

    private final MinecraftServer server;
    private final StrategosSettings settings;
    private final SpawnBudget spawnBudget;
    private final BlockWriter writer;
    private final Supplier<BlockClassTable> blockClasses;
    private final Supplier<MaterialTable> materials;
    private final JobExecutor jobs;
    private final Supplier<TemplateSet> templates; // the server's current set, for new and restored matches
    private final Supplier<EconomyRules> economy; // the data packs' resources, for new matches (ECO-01)
    private final Supplier<VictoryRules> victoryRules; // the data packs' victory rules, for new matches (MATCH-10)

    private final Supplier<TerritoryRules> territoryRules; // the data packs' decay rates, for new matches (TERR-04)
    private final MatchPersistence persistence;
    private final TreeMap<Integer, MatchRuntime> matches = new TreeMap<>();
    private final Map<UUID, MatchId> seated = new HashMap<>(); // who sits where, across the matches' rosters
    private final Map<ResourceKey<Level>, MatchRegionIndex> regions = new HashMap<>();
    private final Map<Integer, AreaTerrainStore> terrainStores = new HashMap<>();
    private @Nullable AreaRegistry areas;

    private Runnable fogStateChanged = () -> {};
    private BiConsumer<UUID, MatchRuntime> seatingRevocation = (player, target) -> {};
    private Consumer<UUID> unseated = player -> {};

    /** Wires the server's area registry so area matches update and restore {@link AreaState}. */
    public void areas(AreaRegistry areas) {
        this.areas = areas;
    }

    /** Runs before a seat changes: tightens the fog filter so no off-thread send sees the old exemption. */
    public void onSeatingRevocation(BiConsumer<UUID, MatchRuntime> hook) {
        seatingRevocation = hook;
    }

    public void onFogStateChanged(Runnable hook) {
        fogStateChanged = hook;
        fogStateChanged.run();
    }

    public MatchRegistry(
            MinecraftServer server,
            StrategosSettings settings,
            SpawnBudget spawnBudget,
            BlockWriter writer,
            Supplier<BlockClassTable> blockClasses,
            Supplier<MaterialTable> materials,
            JobExecutor jobs,
            ReplayFiles replayFiles,
            Supplier<TemplateSet> templates,
            Supplier<EconomyRules> economy,
            Supplier<VictoryRules> victoryRules,
            Supplier<TerritoryRules> territoryRules) {
        this.server = server;
        this.settings = settings;
        this.spawnBudget = spawnBudget;
        this.writer = writer;
        this.blockClasses = blockClasses;
        this.materials = materials;
        this.jobs = jobs;
        this.templates = templates;
        this.economy = economy;
        this.victoryRules = victoryRules;
        this.territoryRules = territoryRules;
        this.persistence = new MatchPersistence(server, settings, writer, templates, replayFiles);
    }

    /**
     * A RUNNING match in {@code space}, with the next id; with a map, a PREPARING one that starts once the map is
     * imported and its terrain hash checked ({@link #stepPreparing}). Throws {@link MatchRefusedException} for a size
     * outside 8..512, a Y band taller than 128 or outside the level's build height, a floor outside the band, another
     * match within 2 blocks, a map that is missing or does not fit the space, a civilisation the template set lacks
     * (the id allocated for it is spent: ids are a sequence, so a gap is harmless), or a saved match while the registry
     * blob is not usable.
     */
    public MatchRuntime create(ServerLevel level, MatchSpace space, MatchOptions options) {
        return MatchCreation.create(this, level, space, options);
    }

    /**
     * As {@link #create(ServerLevel, MatchSpace, MatchOptions)}, with {@code economy} in place of the data packs'
     * resources.
     */
    public MatchRuntime create(ServerLevel level, MatchSpace space, MatchOptions options, EconomyRules economy) {
        return MatchCreation.create(this, level, space, options, economy);
    }

    /**
     * A PREPARING match on the in-memory {@code map} package in {@code space}, checking the space dimensions and any
     * population templates against the server's pinned templates before allocating match state.
     */
    public MatchRuntime create(ServerLevel level, MatchSpace space, MatchOptions options, MapPackage map) {
        return MatchCreation.create(this, level, space, options, map);
    }

    /**
     * Generates a validated seeded arena package against the server's pinned templates, block classes, materials and
     * economy, verifies {@code space} matches the manifest, and launches a PREPARING match via the budgeted
     * {@link MapImporter}.
     */
    public MatchRuntime createGenerated(
            ServerLevel level, MatchSpace space, MapGenerationRequest request, MatchOptions options) {
        return MatchCreation.createGenerated(this, level, space, request, options);
    }

    /**
     * Generates a validated seeded arena package against the server's pinned content and launches it in the arena's
     * next slot, validating population templates before allocating the slot or match state.
     */
    public MatchRuntime createGeneratedInArena(MapGenerationRequest request, MatchOptions options) {
        return MatchCreation.createGeneratedInArena(this, request, options);
    }

    /** Launches an already prepared map with the validated configuration for the arena's next slot. */
    public MatchRuntime createConfiguredInArena(
            MapPackage map,
            FullSetupPlan plan,
            List<Command> commands,
            BlockClassTable pinnedClasses,
            MaterialTable pinnedMaterials) {
        return MatchCreation.createConfiguredInArena(this, map, plan, commands, pinnedClasses, pinnedMaterials);
    }

    /** The same configured launch in an explicit space. */
    public MatchRuntime createConfigured(
            ServerLevel level,
            MatchSpace space,
            MapPackage map,
            FullSetupPlan plan,
            List<Command> commands,
            BlockClassTable pinnedClasses,
            MaterialTable pinnedMaterials) {
        return MatchCreation.createConfigured(this, level, space, map, plan, commands, pinnedClasses, pinnedMaterials);
    }

    /**
     * Creates a RUNNING open-world match on a {@link AreaState#READY} area: uses {@code OpenWorldPolicy}, takes its
     * initial terrain pages from the area's {@link AreaTerrainStore} without importing map tiles, and transitions the
     * area record to {@link AreaState#IN_MATCH}. If {@code options.map()} is set, only its manifest's rules/starts are
     * consulted.
     */
    public MatchRuntime create(ServerLevel level, AreaRecord area, MatchOptions options) {
        return MatchCreation.create(this, level, area, options);
    }

    /** {@code /strategos nav rebuild}: every page captured again now and published on the match's next tick. */
    public void rebuildPages(MatchRuntime rt) {
        MatchLifecycleOps.rebuildPages(this, rt);
    }

    /** The matches still importing their map or processing launch inputs. */
    public List<MatchRuntime> preparing() {
        return MatchLifecycleOps.preparing(this);
    }

    /** Advance the import or process one budgeted startup step, then release the completed match. */
    public void stepPreparing(MatchRuntime rt) {
        MatchLifecycleOps.stepPreparing(this, rt);
    }

    /**
     * A RUNNING match of {@code sizeX} x {@code sizeZ} in the arena's next slot, saved with the world. Throws {@link
     * MatchRefusedException} outside an arena world and when the registry blob cannot count the slot.
     */
    public MatchRuntime createInArena(int sizeX, int sizeZ, MatchOptions options) {
        return ArenaMatches.create(this, server, sizeX, sizeZ, options);
    }

    /** A match on map package {@code map} in the arena's next slot ({@link ArenaMatches#create}). */
    public MatchRuntime createInArena(ResourceLocation map, MatchOptions options) {
        return MatchCreation.createInArena(this, map, options);
    }

    /** The next arena slot, counted in the registry blob. */
    int allocateArenaSlot() {
        return persistence.usableRegistry().allocateArenaSlot();
    }

    /** The registry blob as loaded on server start, quarantined or not; null before. */
    public @Nullable RegistryData persisted() {
        return persistence.persisted();
    }

    public @Nullable MatchRuntime get(MatchId id) {
        return matches.get(id.value());
    }

    /** A saved match's record, or null. */
    public @Nullable MatchRecord record(MatchId id) {
        RegistryData saved = persistence.persisted();
        return saved == null ? null : saved.record(id);
    }

    /** Every match, in id order. */
    public List<MatchRuntime> all() {
        return new ArrayList<>(matches.values());
    }

    /** The RUNNING and PAUSED matches of {@code level}, in id order: what the tick driver steps. */
    public List<MatchRuntime> activeIn(ServerLevel level) {
        List<MatchRuntime> active = new ArrayList<>();
        for (MatchRuntime rt : matches.values()) {
            MatchLifecycle lifecycle = rt.lifecycle();
            if ((lifecycle == MatchLifecycle.RUNNING || lifecycle == MatchLifecycle.PAUSED)
                    && rt.space().level().equals(level.dimension())) {
                active.add(rt);
            }
        }
        return active;
    }

    public @Nullable MatchRuntime at(ServerLevel level, BlockPos pos) {
        MatchRegionIndex index = regions.get(level.dimension());
        MatchId id = index == null ? null : index.at(pos);
        return id == null ? null : matches.get(id.value());
    }

    /**
     * Chunk {@code (chunkX, chunkZ)} loaded in {@code level}: ticketless matches covering it reconcile their claims in
     * that chunk and mark its overlapping pages for re-capture under the existing budget (M13 §2.5, PATH-13). Arena
     * matches hold tickets and never unload, so they are skipped.
     */
    public void onChunkLoad(ServerLevel level, int chunkX, int chunkZ) {
        MatchLifecycleOps.onChunkLoad(this, level, chunkX, chunkZ);
    }

    public void pause(MatchId id) {
        MatchLifecycleOps.pause(this, id);
    }

    public void resume(MatchId id) {
        MatchLifecycleOps.resume(this, id);
    }

    /** The match is over (MATCH-01): it steps no more and takes no commands; its world stays until it is disposed. */
    public void end(MatchId id) {
        MatchLifecycleOps.end(this, id);
    }

    /**
     * Ends the match for good: its bodies are discarded, its region freed, its waiting block writes dropped and its
     * blocks unprotected, its chunk tickets released, its record and blob file removed.
     */
    public void dispose(MatchId id) {
        MatchLifecycleOps.dispose(this, id);
    }

    /** The areas of the open-world matches that are loaded; with {@code savedOnly}, only those saved with the world. */
    public Set<Integer> areaIds(boolean savedOnly) {
        Set<Integer> ids = new HashSet<>();
        for (MatchRuntime rt : matches.values()) {
            if (rt.areaId() != null && (!savedOnly || rt.persistent())) {
                ids.add(rt.areaId());
            }
        }
        return ids;
    }

    /** Disposes the match currently running on {@code areaId}, if any; used by {@code AreaRegistry#release}. */
    public void disposeAreaMatch(int areaId) {
        MatchLifecycleOps.disposeAreaMatch(this, areaId);
    }

    /** Disposes every match of {@code level} made by {@code source}: a GameTest batch's cleanup. */
    public void disposeAll(ServerLevel level, MatchSource source) {
        MatchLifecycleOps.disposeAll(this, level, source);
    }

    /** A test hook: drops the runtime and its bodies as a server stop does, keeping its record and blob. */
    public void unload(MatchId id) {
        MatchLifecycleOps.unload(this, id);
    }

    /**
     * A saved match back from its record and blob: ENDED when its record or outcome is terminal, otherwise PAUSED
     * with every live unit wanted for a body, its journal starting
     * at the restored snapshot; FAULTED with the reason when the blob is quarantined, the record says FAULTED or the
     * snapshot does not restore. A blob whose epoch differs from the record's still loads (the blob wins).
     */
    public MatchRuntime restore(ServerLevel level, MatchRecord record, MatchData data) {
        return persistence.restore(this, level, record, data);
    }

    /** On server start: the registry blob, then every saved match from its own blob, or FAULTED with the reason. */
    public void loadPersisted() {
        persistence.loadPersisted(this);
    }

    /**
     * One saved match from its record and its blob file: restored, or FAULTED with the reason when its level is gone,
     * its file is missing or unreadable (copied to {@code <name>.dat.corrupt-<epoch>}), or its blob is quarantined.
     */
    public MatchRuntime loadSaved(MatchRecord record, long epoch) {
        return persistence.loadSaved(this, record, epoch);
    }

    /** On server stop, before the levels save: a new save epoch, and every live blob and the registry dirty. */
    public void prepareSave() {
        persistence.prepareSave(this);
    }

    /** At server stop, after the levels unloaded every body: forgets every match without touching the world. */
    public void shutdown() {
        persistence.shutdown(this);
    }

    /** Whether this match's automatic disk journal lost continuity. */
    public boolean isJournalIncomplete(MatchId id) {
        return persistence.isJournalIncomplete(id);
    }

    /** Called with each player a match's end unseats, for its commander's state to come back (CAM-03). */
    public void onUnseated(Consumer<UUID> hook) {
        this.unseated = hook;
    }

    /** Where a player sits: its match and slot. */
    public record Seat(MatchRuntime match, PlayerSlot slot, ObserverScope observerScope) {
        public Seat(MatchRuntime match, PlayerSlot slot) {
            this(match, slot, ObserverScope.ALL);
        }

        public boolean omniscient() {
            return slot.isAdmin() && observerScope.isAll();
        }

        /** A fog perspective grants sight only. Invalid saved scopes fail closed. */
        public Optional<FactionSlot> viewingFaction() {
            if (!slot.isAdmin()) return primaryFaction();
            MatchCore core = match.core();
            if (core == null
                    || observerScope.faction() >= core.queries().config().factions()) {
                return Optional.empty();
            }
            return observerScope.viewingFaction();
        }

        /** Current primary identity; an observer or an absent binding has none. */
        public Optional<FactionSlot> primaryFaction() {
            MatchCore core = match.core();
            return core == null ? Optional.empty() : core.queries().diplomacy().factionOf(slot);
        }

        /** A bounded recipient view, derived after authoritative commands; no received grant changes private identity. */
        public Optional<PlayerAuthority> authority() {
            MatchCore core = match.core();
            if (core == null) return Optional.empty();
            long tick = core.queries().tick();
            if (slot.isAdmin()) {
                return hasPerspective()
                        ? Optional.of(new PlayerAuthority(match.id().value(), slot, tick, -1, 0, 0))
                        : Optional.empty();
            }
            var diplomacy = core.queries().diplomacy();
            var primary = diplomacy.factionOf(slot);
            if (primary.isEmpty()) return Optional.empty();
            FactionSlot own = primary.orElseThrow();
            int controls = 0, allies = 0, neutrals = 0, saysAlly = 0, saysEnemy = 0;
            boolean open = diplomacy.hasRelations();
            for (int f = 0; f < diplomacy.factions(); f++) {
                FactionSlot faction = new FactionSlot(f);
                if (diplomacy.controls(slot, faction)) controls |= 1 << f;
                if (diplomacy.allied(own, faction)) allies |= 1 << f;
                if (diplomacy.neutral(own.value(), f)) neutrals |= 1 << f;
                if (open && f != own.value()) {
                    int stance = diplomacy.stance(own.value(), f);
                    if (stance == SetRelation.ALLY) saysAlly |= 1 << f;
                    else if (stance == SetRelation.ENEMY) saysEnemy |= 1 << f;
                }
            }
            return Optional.of(new PlayerAuthority(
                    match.id().value(),
                    slot,
                    tick,
                    own.value(),
                    controls,
                    allies,
                    neutrals,
                    open,
                    saysAlly,
                    saysEnemy));
        }

        /** Only an explicit ADMIN seat is an observer; an unbound player is never promoted to one. */
        public boolean hasPerspective() {
            return match.core() != null && (omniscient() || viewingFaction().isPresent());
        }
    }

    /**
     * Seats {@code player} in {@code rt} at {@code slot}, out of any match it sat in; a saved match's blob is marked to
     * save it. Refused while authority initializes, for an unbound player slot, or one someone else holds.
     */
    public void join(MatchRuntime rt, UUID player, PlayerSlot slot) {
        join(rt, player, slot, ObserverScope.ALL);
    }

    public void join(MatchRuntime rt, UUID player, PlayerSlot slot, ObserverScope scope) {
        MatchCore core = rt.core();
        if (core == null) {
            throw new MatchRefusedException("match " + rt.id() + " is " + rt.lifecycle() + " and seats no one");
        }
        if (rt.initializingDiplomacy()) {
            throw new MatchRefusedException("match " + rt.id() + " is initializing its authority");
        }
        if (!slot.isAdmin() && core.queries().diplomacy().factionOf(slot).isEmpty()) {
            throw new MatchRefusedException("match " + rt.id() + " has no bound player slot " + slot.value());
        }
        if (scope.faction() >= core.queries().config().factions()) {
            throw new MatchRefusedException("observer faction is outside this match");
        }
        if (!slot.isAdmin()) {
            if (!scope.isAll()) throw new IllegalArgumentException("only an observer can have an observer scope");
            for (UUID member : rt.roster().members()) {
                if (!member.equals(player) && slot.equals(rt.roster().slotOf(member))) {
                    throw new MatchRefusedException("slot " + slot.value() + " is taken");
                }
            }
        }
        // every refusal is decided above: a rejected join never strips a viewer's exemption
        seatingRevocation.accept(player, rt); // publish the tighter fog snapshot BEFORE the seat is mutated
        try {
            rt.roster().seat(player, slot, scope); // refused before anything changes if the slot is taken
        } catch (RuntimeException refused) {
            fogStateChanged.run(); // restore the exact snapshot after the conservative revocation
            throw refused;
        }
        MatchId before = seated.put(player, rt.id());
        if (before != null && !before.equals(rt.id())) {
            MatchRuntime old = matches.get(before.value());
            if (old != null) {
                old.roster().unseat(player);
                markRoster(old);
            }
        }
        fogStateChanged.run();
        markRoster(rt);
    }

    public @Nullable Seat seatOf(UUID player) {
        MatchId id = seated.get(player);
        MatchRuntime rt = id == null ? null : matches.get(id.value());
        PlayerSlot slot = rt == null ? null : rt.roster().slotOf(player);
        return rt == null || slot == null
                ? null
                : new Seat(rt, slot, rt.roster().observerScopeOf(player));
    }

    /** Terminal results retain a view until transfer, but an ended seat no longer reserves the player. */
    public boolean occupiesMatchStart(UUID player) {
        Seat seat = seatOf(player);
        return seat != null && seat.match().lifecycle() != MatchLifecycle.ENDED;
    }

    /** Invalidates the previous private view without changing a live member's seat or persisted reservation. */
    public void renewRecipient(UUID player) {
        Seat seat = seatOf(player);
        if (seat != null) seat.match().roster().renew(player);
    }

    /** Authenticated lifecycle metadata; expired reservations cannot reconnect or renew their saved duration. */
    public boolean connection(UUID player, boolean connected) {
        Seat seat = seatOf(player);
        boolean admitted = seat != null && (!connected || seat.match().roster().connect(player));
        if (seat != null && admitted) {
            if (!connected) seat.match().roster().disconnect(player);
            markRoster(seat.match()); // also while the simulation is paused
        }
        fogStateChanged.run();
        return admitted;
    }

    /** The id of the match {@code player} sits in, or 0: what the fog gate asks for every pairing. */
    public int matchOf(UUID player) {
        MatchId id = seated.get(player);
        return id == null ? 0 : id.value();
    }

    public MatchRegionIndex regionsOf(ResourceKey<Level> level) {
        return regions.computeIfAbsent(level, k -> new MatchRegionIndex());
    }

    MinecraftServer server() {
        return server;
    }

    StrategosSettings settings() {
        return settings;
    }

    BlockWriter writer() {
        return writer;
    }

    Supplier<BlockClassTable> blockClasses() {
        return blockClasses;
    }

    Supplier<MaterialTable> materials() {
        return materials;
    }

    JobExecutor jobs() {
        return jobs;
    }

    Supplier<TemplateSet> templates() {
        return templates;
    }

    Supplier<EconomyRules> economy() {
        return economy;
    }

    Supplier<VictoryRules> victoryRules() {
        return victoryRules;
    }

    Supplier<TerritoryRules> territoryRules() {
        return territoryRules;
    }

    MatchPersistence persistence() {
        return persistence;
    }

    Map<Integer, MatchRuntime> matchesMap() {
        return matches;
    }

    Map<ResourceKey<Level>, MatchRegionIndex> regionsMap() {
        return regions;
    }

    Map<Integer, AreaTerrainStore> terrainStores() {
        return terrainStores;
    }

    @Nullable AreaRegistry areas() {
        return areas;
    }

    /** The core's ports: the server's clock and path jobs, and the journal setting's sink. */
    CorePorts ports(MetricsSink metrics, MatchId id, boolean persistent, boolean restoring) {
        return new CorePorts(metrics, System::nanoTime, jobs, persistence.journalSink(id, persistent, restoring));
    }

    static boolean masksTerrain(SpacePolicy policy, MatchSource source) {
        // GameTests use bounded fixture spaces in place of an arena.
        return policy instanceof ArenaPolicy || (policy instanceof RegionPolicy && source == MatchSource.GAMETEST);
    }

    MatchRuntime runtime(
            MatchId id,
            MatchSpace space,
            MatchSource source,
            FaultPolicy policy,
            boolean persistent,
            @Nullable MatchCore core,
            @Nullable MatchData data,
            @Nullable ResourceLocation map,
            @Nullable Integer areaId) {
        return new MatchRuntime(
                id,
                space,
                source,
                policy,
                persistent,
                core,
                data,
                spawnBudget,
                map,
                areaId,
                areaId == null
                        && core != null
                        && masksTerrain(SpacePolicy.of(server, space, source, map != null), source),
                settings.reconnect().timeoutNanos());
    }

    FaultPolicy defaultPolicy() {
        return settings.faultsRethrow() ? FaultPolicy.RETHROW : FaultPolicy.CONTAIN;
    }

    boolean rosterAvailable(MatchId id, MatchRoster roster) {
        for (UUID player : roster.members()) {
            MatchId occupied = seated.get(player);
            if (occupied != null && !occupied.equals(id)) return false;
        }
        return true;
    }

    void register(MatchRuntime rt) {
        rt.onFogRevealChanged(() -> fogStateChanged.run());
        matches.put(rt.id().value(), rt);
        regionsOf(rt.space().level()).add(rt.id(), rt.space());
        // A refused restore retains its diagnostic runtime, never publishes its untrusted membership.
        if (rt.core() != null && rt.lifecycle() != MatchLifecycle.FAULTED) {
            for (UUID player : rt.roster().members()) {
                seated.put(player, rt.id());
            }
        }
        fogStateChanged.run();
    }

    void lifecycleChanged(MatchRuntime rt) {
        if (matches.containsKey(rt.id().value())) fogStateChanged.run();
        persistence.recordChanged(rt);
    }

    void drop(MatchRuntime rt) {
        matches.remove(rt.id().value());
        regionsOf(rt.space().level()).remove(rt.id());
        List<UUID> removed = new ArrayList<>();
        for (UUID player : rt.roster().members()) {
            if (seated.remove(player, rt.id())) removed.add(player);
        }
        fogStateChanged.run();
        persistence.closeJournal(rt.id());
        AreaTerrainStore store = terrainStores.remove(rt.id().value());
        if (store != null) {
            store.awaitPendingWrites();
        }
        rt.bodies().discardAll();
        removed.forEach(unseated);
    }

    MatchRuntime require(MatchId id) {
        MatchRuntime rt = matches.get(id.value());
        if (rt == null) {
            throw new MatchRefusedException("no match " + id);
        }
        return rt;
    }

    private static void markRoster(MatchRuntime rt) {
        MatchData data = rt.data();
        if (data != null && data.state() == MatchData.State.LIVE) {
            data.setDirty();
        }
    }
}
