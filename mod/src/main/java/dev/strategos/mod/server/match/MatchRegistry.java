package dev.strategos.mod.server.match;

import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.MapObject;
import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.content.ValuePath;
import dev.strategos.core.diag.MatchLog;
import dev.strategos.core.port.JobExecutor;
import dev.strategos.core.port.JournalSink;
import dev.strategos.core.port.MetricsSink;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.PlayerAuthority;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.ObserverScope;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.FullSetupPlan;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.civ.CivBindException;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.econ.TreasureTemplate;
import dev.strategos.core.sim.map.GeneratedMap;
import dev.strategos.core.sim.map.MapGenerationRequest;
import dev.strategos.mod.StrategosSettings;
import dev.strategos.mod.server.area.AreaRecord;
import dev.strategos.mod.server.area.AreaRegistry;
import dev.strategos.mod.server.area.AreaState;
import dev.strategos.mod.server.body.BodyInvariant;
import dev.strategos.mod.server.body.SpawnBudget;
import dev.strategos.mod.server.content.GeneratedMapPackage;
import dev.strategos.mod.server.content.MapPackage;
import dev.strategos.mod.server.content.MapPackageLoader;
import dev.strategos.mod.server.match.MatchRuntime.InitialTerrain;
import dev.strategos.mod.server.persist.AreaTerrainStore;
import dev.strategos.mod.server.persist.DiskJournal;
import dev.strategos.mod.server.persist.MatchData;
import dev.strategos.mod.server.persist.Quarantine;
import dev.strategos.mod.server.persist.RegistryData;
import dev.strategos.mod.server.persist.ReplayFiles;
import dev.strategos.mod.server.world.ArenaPolicy;
import dev.strategos.mod.server.world.ArenaWorld;
import dev.strategos.mod.server.world.BlockClassTable;
import dev.strategos.mod.server.world.BlockWriter;
import dev.strategos.mod.server.world.MaterialTable;
import dev.strategos.mod.server.world.RegionPolicy;
import dev.strategos.mod.server.world.SpacePolicy;
import dev.strategos.mod.server.world.WorldReconciler;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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

    private static final Logger LOG = LoggerFactory.getLogger(MatchRegistry.class);

    private final MinecraftServer server;
    private final StrategosSettings settings;
    private final SpawnBudget spawnBudget;
    private final BlockWriter writer;
    private final Supplier<BlockClassTable> blockClasses;
    private final Supplier<MaterialTable> materials;
    private final JobExecutor jobs;
    private final ReplayFiles replayFiles;
    private final Supplier<TemplateSet> templates; // the server's current set, for new and restored matches
    private final Supplier<EconomyRules> economy; // the data packs' resources, for new matches (ECO-01)
    private final TreeMap<Integer, MatchRuntime> matches = new TreeMap<>();
    private final Map<UUID, MatchId> seated = new HashMap<>(); // who sits where, across the matches' rosters
    private final Map<ResourceKey<Level>, MatchRegionIndex> regions = new HashMap<>();
    private final Map<Integer, AreaTerrainStore> terrainStores = new HashMap<>();
    private final Map<Integer, DiskJournal> journals = new HashMap<>();
    private final Map<Integer, CompletableFuture<Void>> closingJournals = new HashMap<>();
    private @Nullable AreaRegistry areas;
    private @Nullable RegistryData persisted;
    private int nextId = 1; // ids while no registry blob is usable; such matches are never saved

    private Consumer<UUID> unseated = player -> {};

    /** Wires the server's area registry so area matches update and restore {@link AreaState}. */
    public void areas(AreaRegistry areas) {
        this.areas = areas;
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
            Supplier<EconomyRules> economy) {
        this.server = server;
        this.settings = settings;
        this.spawnBudget = spawnBudget;
        this.writer = writer;
        this.blockClasses = blockClasses;
        this.materials = materials;
        this.jobs = jobs;
        this.replayFiles = replayFiles;
        this.templates = templates;
        this.economy = economy;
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
        return create(level, space, options, economy.get());
    }

    /** Creates a match with an explicit, match-local resource catalogue. */
    public MatchRuntime create(ServerLevel level, MatchSpace space, MatchOptions options, EconomyRules economyRules) {
        if (!space.level().equals(level.dimension())) {
            throw new IllegalArgumentException("space in " + space.level().location() + ", level "
                    + level.dimension().location());
        }
        check(level, space, -1);
        ResourceLocation mapId = options.map();
        MapPackage map = mapId == null ? null : loadMap(mapId, space);
        return createWithPackage(
                level, space, options, map, mapId, templates.get(), economyRules, captureInitialTerrain(), null);
    }

    /**
     * A PREPARING match on the in-memory {@code map} package in {@code space}, checking the space dimensions and any
     * population templates against the server's pinned templates before allocating match state.
     */
    public MatchRuntime create(ServerLevel level, MatchSpace space, MatchOptions options, MapPackage map) {
        Objects.requireNonNull(map, "map");
        if (!space.level().equals(level.dimension())) {
            throw new IllegalArgumentException("space in " + space.level().location() + ", level "
                    + level.dimension().location());
        }
        check(level, space, -1);
        ResourceLocation mapId = resolveMapId(options, map.manifest());
        checkMapFits(mapId, map.manifest(), space);
        return createWithPackage(
                level, space, options, map, mapId, templates.get(), economy.get(), captureInitialTerrain(), null);
    }

    /**
     * Generates a validated seeded arena package against the server's pinned templates, block classes, materials and
     * economy, verifies {@code space} matches the manifest, and launches a PREPARING match via the budgeted
     * {@link MapImporter}.
     */
    public MatchRuntime createGenerated(
            ServerLevel level, MatchSpace space, MapGenerationRequest request, MatchOptions options) {
        checkGeneratedFactions(request, options);
        if (!space.level().equals(level.dimension())) {
            throw new IllegalArgumentException("space in " + space.level().location() + ", level "
                    + level.dimension().location());
        }
        check(level, space, -1);
        if (request.size() != space.sizeX() || request.size() != space.sizeZ()) {
            throw new MatchRefusedException("generated map " + request.script().id() + " is " + request.size() + " x "
                    + request.size() + ", the space " + space.sizeX() + " x " + space.sizeZ());
        }
        TemplateSet templateSet = templates.get();
        EconomyRules economyRules = economy.get();
        InitialTerrain terrain = captureInitialTerrain();
        MapPackage map = generateMap(request, templateSet, economyRules, terrain);
        MapManifest m = map.manifest();
        ResourceLocation mapId = resolveMapId(options, m);
        checkMapFits(mapId, m, space);
        double floor = space.minY()
                + (m.startSlots().isEmpty() ? 0 : m.startSlots().get(0).y());
        return createWithPackage(
                level, space, options.withMap(mapId, floor), map, mapId, templateSet, economyRules, terrain, null);
    }

    /**
     * Generates a validated seeded arena package against the server's pinned content and launches it in the arena's
     * next slot, validating population templates before allocating the slot or match state.
     */
    public MatchRuntime createGeneratedInArena(MapGenerationRequest request, MatchOptions options) {
        checkGeneratedFactions(request, options);
        if (!ArenaWorld.isArena(server)) {
            throw new MatchRefusedException("this world is not a Strategos arena");
        }
        TemplateSet templateSet = templates.get();
        EconomyRules economyRules = economy.get();
        InitialTerrain terrain = captureInitialTerrain();
        MapPackage map = generateMap(request, templateSet, economyRules, terrain);
        MapManifest m = map.manifest();
        validatePopulation(m.population(), templateSet, economyRules);
        ResourceLocation mapId = resolveMapId(options, m);
        RegistryData saved = usableRegistry();
        MatchSpace space =
                ArenaPolicy.slotSpace(saved.nextArenaSlot(), m.sizeX(), m.sizeZ(), m.minY(), m.minY() + m.height() - 1);
        check(server.overworld(), space, -1);
        checkMapFits(mapId, m, space);
        double floor =
                m.minY() + (m.startSlots().isEmpty() ? 0 : m.startSlots().get(0).y());
        space.toBounds(floor);
        MatchRuntime rt = createWithPackage(
                server.overworld(),
                space,
                options.withMap(mapId, floor),
                map,
                mapId,
                templateSet,
                economyRules,
                terrain,
                null);
        saved.allocateArenaSlot();
        return rt;
    }

    /** Launches an already prepared map with the validated configuration for the arena's next slot. */
    public MatchRuntime createConfiguredInArena(
            MapPackage map,
            FullSetupPlan plan,
            List<Command> commands,
            BlockClassTable pinnedClasses,
            MaterialTable pinnedMaterials) {
        if (!ArenaWorld.isArena(server)) {
            throw new MatchRefusedException("this world is not a Strategos arena");
        }
        RegistryData saved = usableRegistry();
        MapManifest manifest = map.manifest();
        MatchSpace space = ArenaPolicy.slotSpace(
                saved.nextArenaSlot(),
                manifest.sizeX(),
                manifest.sizeZ(),
                manifest.minY(),
                manifest.minY() + manifest.height() - 1);
        return createConfigured(
                server.overworld(),
                space,
                map,
                plan,
                commands,
                new InitialTerrain(pinnedClasses, pinnedMaterials),
                saved::allocateArenaSlot);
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
        return createConfigured(
                level, space, map, plan, commands, new InitialTerrain(pinnedClasses, pinnedMaterials), () -> {});
    }

    private MatchRuntime createConfigured(
            ServerLevel level,
            MatchSpace space,
            MapPackage map,
            FullSetupPlan plan,
            List<Command> commands,
            InitialTerrain terrain,
            Runnable allocateSlot) {
        if (!space.level().equals(level.dimension())) {
            throw new IllegalArgumentException("space in " + space.level().location() + ", level "
                    + level.dimension().location());
        }
        check(level, space, -1);
        MapManifest manifest = map.manifest();
        TemplateSet templateSet = templates.get();
        if (!templateSet.version().equals(plan.templateSetHash())) {
            throw new MatchRefusedException("template version changed after full setup validation");
        }
        if (manifest.startSlots().isEmpty()) {
            throw new MatchRefusedException("map has no starting slots: " + manifest.id());
        }
        double floor = space.minY() + manifest.startSlots().getFirst().y();
        MatchConfig checked;
        try {
            // Validate the plan and actual bounds before consuming either the slot or the match id.
            checked = plan.config(new MatchId(1), space.toBounds(floor), manifest);
        } catch (IllegalArgumentException failure) {
            throw new MatchRefusedException(String.valueOf(failure.getMessage()));
        }
        MatchOptions options = new MatchOptions(
                checked.seed(),
                checked.factions(),
                true,
                MatchSource.GENERATED,
                null,
                MetricsSink.none(),
                floor,
                null,
                checked.rules().play(),
                checked.civs());
        ResourceLocation mapId = resolveMapId(options, manifest);
        validatePopulation(manifest.population(), templateSet, checked.rules().economy());
        List<Command> acceptedCommands = List.copyOf(commands);
        MatchRuntime rt = createWithPackage(
                level, space, options, map, mapId, templateSet, checked.rules().economy(), terrain, checked);
        try {
            rt.initializeDiplomacy(plan.authority());
            for (Command command : acceptedCommands) {
                rt.submit(PlayerSlot.ADMIN, command);
            }
            allocateSlot.run();
            return rt;
        } catch (RuntimeException failure) {
            try {
                dispose(rt.id());
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private MatchRuntime createWithPackage(
            ServerLevel level,
            MatchSpace space,
            MatchOptions options,
            @Nullable MapPackage map,
            @Nullable ResourceLocation mapId,
            TemplateSet templateSet,
            EconomyRules economyRules,
            InitialTerrain terrain,
            @Nullable MatchConfig configured) {
        if (map != null) {
            validatePopulation(map.manifest().population(), templateSet, economyRules);
        }
        MatchBounds bounds;
        try {
            bounds = space.toBounds(options.flatFloorY());
        } catch (IllegalArgumentException e) {
            throw new MatchRefusedException(String.valueOf(e.getMessage()));
        }
        RegistryData saved = options.persistent() ? usableRegistry() : null;
        MatchId id = allocateId();
        Long seed = options.seed();
        MatchConfig config = configured == null
                ? new MatchConfig(
                        id,
                        seed != null ? seed : level.getRandom().nextLong(),
                        bounds,
                        options.factions(),
                        MatchRules.DEFAULTS.withEconomy(economyRules).withPlay(options.play()),
                        map == null ? List.of() : map.manifest().startSlots(), // AI-18: the computer knows the starts
                        options.civs())
                : new MatchConfig(
                        id,
                        configured.seed(),
                        configured.bounds(),
                        configured.factions(),
                        configured.rules(),
                        configured.starts(),
                        configured.civs());
        MatchCore core;
        try {
            core = MatchCore.create(config, templateSet, ports(options.metrics(), id, saved != null, false));
        } catch (CivBindException e) { // the template set lacks a civilisation the config names (CIV-01)
            closeJournal(id);
            throw new MatchRefusedException(String.valueOf(e.getMessage()));
        }
        FaultPolicy policy = options.faultPolicy();
        if (policy == null) {
            policy = defaultPolicy();
        }
        MatchData data = null;
        if (saved != null) {
            data = MatchData.live(
                    id,
                    snapshotSupplier(core, null),
                    saved::epoch,
                    settings.reconnect().timeoutNanos());
            level.getDataStorage().set(MatchData.name(id), data);
            data.setDirty();
            saved.put(new MatchRecord(
                    id,
                    space,
                    config.seed(),
                    MatchLifecycle.CREATED,
                    options.source(),
                    saved.epoch(),
                    Optional.empty(),
                    Optional.ofNullable(mapId).map(ResourceLocation::toString)));
        }
        SpacePolicy policyForSpace = SpacePolicy.of(server, space, options.source(), mapId != null);
        MatchRuntime rt = new MatchRuntime(
                id,
                space,
                options.source(),
                policy,
                saved != null,
                core,
                data,
                spawnBudget,
                mapId,
                null,
                masksTerrain(policyForSpace, options.source()),
                settings.reconnect().timeoutNanos());
        rt.onLifecycleChange(() -> recordChanged(rt));
        rt.transition(MatchLifecycle.PREPARING);
        policyForSpace.prepare(level, id, space);
        register(rt);
        if (map != null) {
            rt.importWith(new MapImporter(level, map, space.origin(), id.value(), writer), terrain);
            return rt;
        }
        rt.captureFogTerrain(level);
        prewarm(level, rt, terrain);
        rt.transition(MatchLifecycle.READY);
        rt.transition(MatchLifecycle.RUNNING);
        return rt;
    }

    /**
     * Creates a RUNNING open-world match on a {@link AreaState#READY} area: uses {@code OpenWorldPolicy}, takes its
     * initial terrain pages from the area's {@link AreaTerrainStore} without importing map tiles, and transitions the
     * area record to {@link AreaState#IN_MATCH}. If {@code options.map()} is set, only its manifest's rules/starts are
     * consulted.
     */
    public MatchRuntime create(ServerLevel level, AreaRecord area, MatchOptions options) {
        if (area.state() != AreaState.READY) {
            throw new MatchRefusedException("area '" + area.name() + "' is " + area.state() + ", not READY");
        }
        if (!area.level().equals(level.dimension())) {
            throw new IllegalArgumentException("area '" + area.name() + "' in "
                    + area.level().location() + ", level " + level.dimension().location());
        }
        for (MatchRuntime existing : matches.values()) {
            if (Integer.valueOf(area.id()).equals(existing.areaId())) {
                throw new MatchRefusedException("area '" + area.name() + "' already has match " + existing.id());
            }
        }
        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight() - 1;
        MatchSpace space = area.shape().toMatchSpace(level.dimension(), minY, maxY);
        check(level, space, area.id());
        ResourceLocation mapId = options.map();
        MapManifest manifest = mapId == null ? null : loadManifest(mapId);
        double floorY = Math.max(minY, Math.min(maxY, options.flatFloorY()));
        MatchBounds bounds;
        try {
            bounds = space.toBounds(floorY);
        } catch (IllegalArgumentException e) {
            throw new MatchRefusedException(String.valueOf(e.getMessage()));
        }
        RegistryData saved = options.persistent() ? usableRegistry() : null;
        if (areas != null) {
            areas.markInMatch(area.id()); // can refuse: before anything is placed or registered
        }
        MatchId id = allocateId();
        try {
            return createOnArea(level, area, options, space, mapId, manifest, bounds, saved, id);
        } catch (RuntimeException e) {
            rollbackAreaMatch(id, area, e);
            throw e;
        }
    }

    private MatchRuntime createOnArea(
            ServerLevel level,
            AreaRecord area,
            MatchOptions options,
            MatchSpace space,
            @Nullable ResourceLocation mapId,
            @Nullable MapManifest manifest,
            MatchBounds bounds,
            @Nullable RegistryData saved,
            MatchId id) {
        Long seed = options.seed();
        MatchConfig config = new MatchConfig(
                id,
                seed != null ? seed : level.getRandom().nextLong(),
                bounds,
                options.factions(),
                MatchRules.DEFAULTS.withEconomy(economy.get()).withPlay(options.play()),
                manifest == null ? List.of() : manifest.startSlots(),
                options.civs());
        MatchCore core;
        try {
            core = MatchCore.create(config, templates.get(), ports(options.metrics(), id, saved != null, false));
        } catch (CivBindException e) {
            closeJournal(id);
            throw new MatchRefusedException(String.valueOf(e.getMessage()));
        }
        FaultPolicy policy = options.faultPolicy();
        if (policy == null) {
            policy = defaultPolicy();
        }
        AreaTerrainStore store = AreaTerrainStore.open(server, area.id(), bounds, new MatchLog(LOG, id));
        MatchData data = null;
        if (saved != null) {
            terrainStores.put(id.value(), store);
            data = MatchData.live(
                    id,
                    snapshotSupplier(core, store),
                    saved::epoch,
                    settings.reconnect().timeoutNanos());
            level.getDataStorage().set(MatchData.name(id), data);
            data.setDirty();
            saved.put(new MatchRecord(
                    id,
                    space,
                    config.seed(),
                    MatchLifecycle.CREATED,
                    options.source(),
                    saved.epoch(),
                    Optional.empty(),
                    Optional.ofNullable(mapId).map(ResourceLocation::toString),
                    Optional.of(area.id())));
        }
        MatchRuntime rt = new MatchRuntime(
                id,
                space,
                options.source(),
                policy,
                saved != null,
                core,
                data,
                spawnBudget,
                mapId,
                area.id(),
                false,
                settings.reconnect().timeoutNanos());
        rt.onLifecycleChange(() -> recordChanged(rt));
        register(rt);
        rt.transition(MatchLifecycle.PREPARING);
        spacePolicy(rt).prepare(level, id, space);
        rt.pages().prewarmFromStore(store, rt.tick() + 1, jobs);
        store.releaseRestoreCache();
        rt.transition(MatchLifecycle.READY);
        rt.transition(MatchLifecycle.RUNNING);
        return rt;
    }

    /** A failed area match leaves nothing behind: disposed when registered, else its store and record dropped. */
    private void rollbackAreaMatch(MatchId id, AreaRecord area, RuntimeException cause) {
        try {
            if (matches.containsKey(id.value())) {
                dispose(id);
                return;
            }
            AreaTerrainStore store = terrainStores.remove(id.value());
            if (store != null) {
                store.awaitPendingWrites();
            }
            RegistryData saved = persisted;
            if (saved != null && saved.record(id) != null) {
                saved.remove(id);
            }
            if (areas != null) {
                areas.markReadyAfterMatch(area.id());
            }
        } catch (RuntimeException rollbackFailure) {
            cause.addSuppressed(rollbackFailure);
        }
    }

    private MapManifest loadManifest(ResourceLocation mapId) {
        try {
            return MapPackageLoader.manifest(server, mapId);
        } catch (IllegalArgumentException e) {
            throw new MatchRefusedException(String.valueOf(e.getMessage()));
        }
    }

    /** Every page of the match captured now, built and published on its next tick (PATH-15: prewarm at prepare). */
    private InitialTerrain captureInitialTerrain() {
        return new InitialTerrain(blockClasses.get(), materials.get());
    }

    private void prewarm(ServerLevel level, MatchRuntime rt, InitialTerrain terrain) {
        rt.pages().prewarm(level, rt.tick() + 1, terrain.classes(), terrain.materials(), jobs);
    }

    /** {@code /strategos nav rebuild}: every page captured again now and published on the match's next tick. */
    public void rebuildPages(MatchRuntime rt) {
        ServerLevel level = server.getLevel(rt.space().level());
        if (level == null) {
            throw new MatchRefusedException(rt.id() + "'s level is not loaded");
        }
        if (rt.lifecycle() == MatchLifecycle.PREPARING) {
            throw new MatchRefusedException(rt.id() + " is still preparing its terrain");
        }
        prewarm(level, rt, captureInitialTerrain());
    }

    /** The matches still importing their map or processing launch inputs. */
    public List<MatchRuntime> preparing() {
        List<MatchRuntime> list = new ArrayList<>();
        for (MatchRuntime rt : matches.values()) {
            if (rt.lifecycle() == MatchLifecycle.PREPARING) {
                list.add(rt);
            }
        }
        return list;
    }

    /** Advance the import or process one budgeted startup step, then release the completed match. */
    public void stepPreparing(MatchRuntime rt) {
        if (rt.lifecycle() != MatchLifecycle.PREPARING) {
            return;
        }
        ServerLevel level = server.getLevel(rt.space().level());
        if (level == null) {
            throw new IllegalStateException(rt.id() + "'s level is not loaded for startup");
        }
        MapImporter importer = rt.importer();
        if (importer != null) {
            if (!importer.step()) {
                return;
            }
            InitialTerrain terrain = rt.finishImport();
            rt.imported(importer.hash(), importer.millis());
            String expected = importer.map().manifest().terrainHash();
            if (!expected.equals(importer.hash())) {
                rt.fault(
                        new IllegalStateException("the imported terrain hashes to " + importer.hash()
                                + ", the manifest of " + rt.map() + " says " + expected),
                        "import");
                return;
            }
            rt.log().info(rt.tick(), "map {} imported in {} ms", String.valueOf(rt.map()), importer.millis());
            rt.captureFogTerrain(level);
            prewarm(level, rt, terrain);
            MapPopulation population = importer.map().manifest().population();
            if (rt.needsStartupStep(population)) {
                try {
                    rt.beginStartup(level, population);
                } catch (RuntimeException failure) {
                    faultStartup(rt, failure);
                }
                return;
            }
        } else if (rt.hasPendingStartup()) {
            try {
                rt.continueStartup(level);
            } catch (RuntimeException failure) {
                faultStartup(rt, failure);
            }
            return;
        }

        // Only release on a server tick that has not already stepped the core in PREPARING.
        RegistryData saved = persisted;
        if (rt.persistent() && saved != null) {
            MatchRecord record = Objects.requireNonNull(saved.record(rt.id()));
            saved.put(record.withMinimumSnapshotTick(rt.tick()));
        }
        rt.transition(MatchLifecycle.READY);
        rt.transition(MatchLifecycle.RUNNING);
    }

    /** The match's space policy: an arena match, or one on a map, holds tickets over its whole space (M13 T3). */
    private static boolean masksTerrain(SpacePolicy policy, MatchSource source) {
        // GameTests use bounded fixture spaces in place of an arena.
        return policy instanceof ArenaPolicy || (policy instanceof RegionPolicy && source == MatchSource.GAMETEST);
    }

    private SpacePolicy spacePolicy(MatchRuntime rt) {
        return SpacePolicy.of(server, rt.space(), rt.source(), rt.map() != null);
    }

    private static void faultStartup(MatchRuntime rt, RuntimeException failure) {
        rt.log().error(rt.tick(), "map " + rt.map() + " startup failed", failure);
        rt.fault(failure, "startup");
    }

    /** The package, checked against the space: the same size, and a band as high as the map. */
    private MapPackage loadMap(ResourceLocation id, MatchSpace space) {
        MapPackage map;
        try {
            map = MapPackageLoader.load(server, id);
        } catch (IllegalArgumentException e) {
            throw new MatchRefusedException(String.valueOf(e.getMessage()));
        }
        checkMapFits(id, map.manifest(), space);
        return map;
    }

    private static void checkGeneratedFactions(MapGenerationRequest request, MatchOptions options) {
        Objects.requireNonNull(request, "request");
        if (request.players() != options.factions()) {
            throw new MatchRefusedException(
                    "generated map players " + request.players() + " differ from match factions " + options.factions());
        }
    }

    private MapPackage generateMap(
            MapGenerationRequest request, TemplateSet templateSet, EconomyRules economyRules, InitialTerrain terrain) {
        try {
            GeneratedMap generated = GeneratedMapPackage.generate(
                    request, templateSet, terrain.classes(), terrain.materials(), economyRules);
            return GeneratedMapPackage.create(generated);
        } catch (IllegalArgumentException e) {
            throw new MatchRefusedException(String.valueOf(e.getMessage()));
        }
    }

    private static ResourceLocation resolveMapId(MatchOptions options, MapManifest manifest) {
        ResourceLocation mapId = options.map();
        if (mapId != null) {
            return mapId;
        }
        ResourceLocation parsed = ResourceLocation.tryParse(manifest.id());
        if (parsed == null) {
            throw new MatchRefusedException("invalid map id: " + manifest.id());
        }
        return parsed;
    }

    private static void checkMapFits(ResourceLocation id, MapManifest m, MatchSpace space) {
        int height = space.maxY() - space.minY() + 1;
        if (m.sizeX() != space.sizeX() || m.sizeZ() != space.sizeZ() || m.height() != height) {
            throw new MatchRefusedException("map " + id + " is " + m.sizeX() + " x " + m.sizeZ() + " x " + m.height()
                    + ", the space " + space.sizeX() + " x " + space.sizeZ() + " x " + height);
        }
    }

    private static void validatePopulation(
            MapPopulation population, TemplateSet templateSet, EconomyRules economyRules) {
        if (population.nodes().isEmpty() && population.treasures().isEmpty()) {
            return;
        }
        ValuePath depositAmount = templateSet.valuePaths().byPath("Deposit/amount");
        for (MapObject node : population.nodes()) {
            UnitTemplate template = templateSet.byId(node.template());
            if (template == null) {
                throw new MatchRefusedException(
                        "unknown deposit template " + node.template().value());
            }
            if (templateSet.blueprint(template.netIndex()) == null
                    || depositAmount == null
                    || !(templateSet.value(template.netIndex(), depositAmount.id()) > 0)) {
                throw new MatchRefusedException(
                        "unsupported deposit template " + node.template().value());
            }
        }
        for (MapObject treasure : population.treasures()) {
            if (templateSet.byId(treasure.template()) == null) {
                throw new MatchRefusedException(
                        "unknown treasure template " + treasure.template().value());
            }
            if (TreasureTemplate.resolve(templateSet, economyRules, treasure.template()) == null) {
                throw new MatchRefusedException(
                        "unsupported treasure template " + treasure.template().value());
            }
        }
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
        if (!ArenaWorld.isArena(server)) {
            throw new MatchRefusedException("this world is not a Strategos arena");
        }
        MapManifest m;
        try {
            m = MapPackageLoader.manifest(server, map);
        } catch (IllegalArgumentException e) {
            throw new MatchRefusedException(String.valueOf(e.getMessage()));
        }
        if (!m.population().nodes().isEmpty() || !m.population().treasures().isEmpty()) {
            validatePopulation(m.population(), templates.get(), economy.get());
        }
        int slot = usableRegistry().allocateArenaSlot();
        MatchSpace space = ArenaPolicy.slotSpace(slot, m.sizeX(), m.sizeZ(), m.minY(), m.minY() + m.height() - 1);
        double floor =
                m.minY() + (m.startSlots().isEmpty() ? 0 : m.startSlots().get(0).y());
        return create(server.overworld(), space, options.withMap(map, floor));
    }

    /** The next arena slot, counted in the registry blob. */
    int allocateArenaSlot() {
        return usableRegistry().allocateArenaSlot();
    }

    /** The registry blob as loaded on server start, quarantined or not; null before. */
    public @Nullable RegistryData persisted() {
        return persisted;
    }

    private void check(ServerLevel level, MatchSpace space, int ignoreAreaId) {
        int maxSide = space.mask() != null ? MatchBounds.MAX_SIZE : MAX_SIZE;
        int maxBand = space.mask() != null ? MatchBounds.MAX_HEIGHT : MAX_HEIGHT;
        if (space.sizeX() < MIN_SIZE
                || space.sizeX() > maxSide
                || space.sizeZ() < MIN_SIZE
                || space.sizeZ() > maxSide) {
            throw new MatchRefusedException(
                    "match size " + space.sizeX() + " x " + space.sizeZ() + " outside " + MIN_SIZE + ".." + maxSide);
        }
        int height = space.maxY() - space.minY() + 1;
        if (height > maxBand) {
            throw new MatchRefusedException("match Y band " + space.minY() + ".." + space.maxY() + " is " + height
                    + " blocks, more than " + maxBand);
        }
        if (space.minY() < level.getMinBuildHeight() || space.maxY() >= level.getMaxBuildHeight()) {
            throw new MatchRefusedException(
                    "match Y band " + space.minY() + ".." + space.maxY() + " outside the build height "
                            + level.getMinBuildHeight() + ".." + (level.getMaxBuildHeight() - 1));
        }
        MatchId other = regionsOf(space.level()).overlapping(space, MARGIN);
        if (other != null) {
            throw new MatchRefusedException("match space overlaps match " + other + " within " + MARGIN + " blocks");
        }
        Integer area = regionsOf(space.level()).overlappingArea(space, MARGIN, ignoreAreaId);
        if (area != null) {
            throw new MatchRefusedException("match space overlaps area #" + area + " within " + MARGIN + " blocks");
        }
    }

    public @Nullable MatchRuntime get(MatchId id) {
        return matches.get(id.value());
    }

    /** A saved match's record, or null. */
    public @Nullable MatchRecord record(MatchId id) {
        RegistryData saved = persisted;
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
        MatchRegionIndex index = regions.get(level.dimension());
        if (index == null) {
            return;
        }
        int[] ids = index.inChunk(chunkX, chunkZ);
        if (ids == null) {
            return;
        }
        for (int id : ids) {
            MatchRuntime rt = matches.get(id);
            if (rt == null || spacePolicy(rt).holdsTickets()) {
                continue;
            }
            MatchLifecycle lifecycle = rt.lifecycle();
            if (lifecycle != MatchLifecycle.RUNNING && lifecycle != MatchLifecycle.PAUSED) {
                continue;
            }
            MatchCore core = rt.core();
            if (core != null) {
                WorldReconciler.reconcileChunk(writer, level, rt, core, chunkX, chunkZ);
            }
            rt.pages().chunkLoaded(chunkX, chunkZ, rt.tick());
        }
    }

    public void pause(MatchId id) {
        MatchRuntime rt = require(id);
        rt.transition(MatchLifecycle.PAUSED);
        rt.releaseFollowTickets(); // a paused match wants no page
        ServerLevel level = server.getLevel(rt.space().level());
        if (level != null && !settings.leakTickets()) {
            spacePolicy(rt).onPause(level, id, rt.space());
        }
    }

    public void resume(MatchId id) {
        MatchRuntime rt = require(id);
        rt.transition(MatchLifecycle.RUNNING);
        ServerLevel level = server.getLevel(rt.space().level());
        if (level != null) {
            spacePolicy(rt).onResume(level, id, rt.space());
        }
    }

    /** The match is over (MATCH-01): it steps no more and takes no commands; its world stays until it is disposed. */
    public void end(MatchId id) {
        MatchRuntime rt = require(id);
        if (rt.lifecycle().canTransitionTo(MatchLifecycle.ENDED)) {
            rt.transition(MatchLifecycle.ENDED);
        }
        rt.releaseFollowTickets(); // an ended match steps no more
        ServerLevel level = server.getLevel(rt.space().level());
        if (level != null && !settings.leakTickets()) {
            spacePolicy(rt).onPause(level, id, rt.space());
        }
        normalPace();
    }

    /** In singleplayer, a match's game speed (MATCH-05) is the server's tick rate: once it is over, back to 20. */
    private void normalPace() {
        if (server.isSingleplayer() && server.tickRateManager().tickrate() != 20) {
            server.tickRateManager().setTickRate(20);
        }
    }

    /**
     * Ends the match for good: its bodies are discarded, its region freed, its waiting block writes dropped and its
     * blocks unprotected, its chunk tickets released, its record and blob file removed.
     */
    public void dispose(MatchId id) {
        MatchRuntime rt = require(id);
        writeJournal(rt);
        if (rt.lifecycle().canTransitionTo(MatchLifecycle.ENDED)) {
            rt.transition(MatchLifecycle.ENDED);
        } else if (rt.lifecycle() == MatchLifecycle.PREPARING || rt.lifecycle() == MatchLifecycle.READY) {
            rt.fault(new IllegalStateException("disposed before it started"), "dispose"); // no direct way to DISPOSED
        }
        rt.clearImport();
        rt.transition(MatchLifecycle.DISPOSED);
        rt.releaseFollowTickets();
        normalPace();
        drop(rt);
        if (rt.persistent()) {
            forget(rt);
        }
        ServerLevel level = server.getLevel(rt.space().level());
        if (level != null) {
            writer.forget(level, id.value());
            if (!settings.leakTickets()) {
                spacePolicy(rt).release(level, id, rt.space());
            }
        }
        Integer areaId = rt.areaId();
        if (areaId != null && areas != null) {
            areas.markReadyAfterMatch(areaId);
        }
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
        for (MatchRuntime rt : all()) {
            if (Integer.valueOf(areaId).equals(rt.areaId())) {
                dispose(rt.id());
            }
        }
    }

    /** Disposes every match of {@code level} made by {@code source}: a GameTest batch's cleanup. */
    public void disposeAll(ServerLevel level, MatchSource source) {
        for (MatchRuntime rt : all()) {
            if (rt.source() == source && rt.space().level().equals(level.dimension())) {
                dispose(rt.id());
            }
        }
    }

    /** A test hook: drops the runtime and its bodies as a server stop does, keeping its record and blob. */
    public void unload(MatchId id) {
        MatchRuntime rt = require(id);
        writeJournal(rt);
        drop(rt);
    }

    /**
     * A saved match back from its record and blob: ENDED when its record or outcome is terminal, otherwise PAUSED
     * with every live unit wanted for a body, its journal starting
     * at the restored snapshot; FAULTED with the reason when the blob is quarantined, the record says FAULTED or the
     * snapshot does not restore. A blob whose epoch differs from the record's still loads (the blob wins).
     */
    public MatchRuntime restore(ServerLevel level, MatchRecord record, MatchData data) {
        if (matches.containsKey(record.id().value())) {
            throw new MatchRefusedException(record.id() + " is already loaded");
        }
        level.getDataStorage().set(MatchData.name(record.id()), data);
        MatchLog log = new MatchLog(LOG, record.id());
        MatchCore core = null;
        String reason = null;
        MatchSnapshot snapshot = data.loadedSnapshot();
        if (data.state() == MatchData.State.QUARANTINED) {
            reason = "its saved blob is quarantined: " + data.quarantineReason();
        } else if (record.lifecycle() == MatchLifecycle.FAULTED) {
            reason = record.faultMessage().orElse("it had faulted before the save");
        } else if (record.lifecycle() == MatchLifecycle.PREPARING) {
            reason = "the server stopped while it was preparing its match";
        } else if (data.state() != MatchData.State.LOADED || snapshot == null) {
            reason = "its blob is " + data.state();
        } else if (snapshot.tick() < record.minimumSnapshotTick()) {
            reason = "its snapshot tick " + snapshot.tick() + " predates completed startup at tick "
                    + record.minimumSnapshotTick();
        } else if (!rosterAvailable(record.id(), data.roster())) {
            reason = "its roster conflicts with a member of another match";
        } else {
            if (data.loadedEpoch() != record.lastEpoch()) {
                log.warn(
                        snapshot.tick(),
                        "blob epoch {}, record epoch {}: the blob wins",
                        data.loadedEpoch(),
                        record.lastEpoch());
            }
            AreaTerrainStore loadedStore = null;
            try {
                if (snapshot.config().bounds().mask() != null) {
                    if (record.areaId().isEmpty()) {
                        throw new IllegalStateException("open-world match record has no areaId");
                    }
                    loadedStore = AreaTerrainStore.open(
                            server, record.areaId().get(), snapshot.config().bounds(), log);
                    core = MatchCore.restore(
                            snapshot,
                            templates.get(),
                            ports(MetricsSink.none(), record.id(), true, true),
                            loadedStore.sliceSource(),
                            loadedStore.summarySource());
                    loadedStore.releaseRestoreCache();
                    terrainStores.put(record.id().value(), loadedStore);
                } else {
                    core = MatchCore.restore(
                            snapshot, templates.get(), ports(MetricsSink.none(), record.id(), true, true));
                }
            } catch (RuntimeException e) {
                closeJournal(record.id());
                if (loadedStore != null) {
                    loadedStore.releaseRestoreCache();
                }
                reason = "its snapshot does not restore: " + e.getMessage();
            }
        }
        MatchRuntime rt = new MatchRuntime(
                record.id(),
                record.space(),
                record.source(),
                defaultPolicy(),
                true,
                core,
                data,
                spawnBudget,
                record.map().map(ResourceLocation::parse).orElse(null),
                record.areaId().orElse(null),
                masksTerrain(
                        SpacePolicy.of(
                                server,
                                record.space(),
                                record.source(),
                                record.map().isPresent()),
                        record.source()),
                settings.reconnect().timeoutNanos());
        rt.onLifecycleChange(() -> recordChanged(rt));
        if (core == null) {
            rt.restoredFaulted(String.valueOf(reason));
            recordChanged(rt);
            releaseLevelAlive(level, rt);
            log.error(-1, "restored FAULTED: " + reason, new IllegalStateException(reason));
        } else {
            rt.transition(MatchLifecycle.PREPARING);
            WorldReconciler.Result reconciled =
                    WorldReconciler.reconcile(writer, level, rt, core); // before the capture
            if (reconciled.rewritten() > 0) {
                log.warn(
                        core.queries().tick(),
                        "{} of its blocks differed from the core's and were put back; {} protected",
                        reconciled.rewritten(),
                        reconciled.protectedBlocks());
            }
            rt.reconciled(reconciled);
            prewarm(level, rt, captureInitialTerrain());
            rt.transition(MatchLifecycle.READY);
            rt.transition(MatchLifecycle.RUNNING);
            rt.transition(
                    record.lifecycle() == MatchLifecycle.ENDED
                                    || (snapshot != null && snapshot.play().ended())
                            ? MatchLifecycle.ENDED
                            : MatchLifecycle.PAUSED);
            if (!settings.leakTickets()) {
                spacePolicy(rt).onPause(level, record.id(), record.space());
            }
            for (int handle : core.queries().unitHandles()) {
                rt.bodies().want(handle);
            }
            BodyInvariant.onePerHandle(rt.id(), rt.bodies(), level); // always: a restore is rare
            RegistryData saved = persisted;
            long lastEpoch = record.lastEpoch();
            AreaTerrainStore store = terrainStores.get(record.id().value());
            data.attach(snapshotSupplier(core, store), saved != null ? saved::epoch : () -> lastEpoch);
        }
        register(rt);
        return rt;
    }

    /** On server start: the registry blob, then every saved match from its own blob, or FAULTED with the reason. */
    public void loadPersisted() {
        RegistryData saved = Quarantine.loadRegistry(server.overworld(), System.currentTimeMillis());
        persisted = saved;
        if (saved.quarantineReason() != null) {
            LOG.error("The match registry is quarantined, so no saved match loads: {}", saved.quarantineReason());
            return;
        }
        for (MatchRecord record : saved.records()) {
            loadSaved(record, saved.epoch());
        }
    }

    /**
     * One saved match from its record and its blob file: restored, or FAULTED with the reason when its level is gone,
     * its file is missing or unreadable (copied to {@code <name>.dat.corrupt-<epoch>}), or its blob is quarantined.
     */
    public MatchRuntime loadSaved(MatchRecord record, long epoch) {
        ServerLevel level = server.getLevel(record.space().level());
        if (level == null) {
            return registerFaulted(record, "its level " + record.space().level().location() + " is gone");
        }
        return switch (Quarantine.loadMatch(
                level, record.id(), epoch, settings.reconnect().timeoutNanos())) {
            case Quarantine.Missing missing ->
                registerFaulted(record, "its blob " + MatchData.name(record.id()) + " is missing");
            case Quarantine.CorruptFile corrupt ->
                registerFaulted(
                        record, corrupt.reason() + "; kept as " + corrupt.copy().getFileName());
            case Quarantine.Loaded loaded -> restore(level, record, loaded.data());
        };
    }

    /** On server stop, before the levels save: a new save epoch, and every live blob and the registry dirty. */
    public void prepareSave() {
        for (MatchRuntime rt : matches.values()) {
            writeJournal(rt);
        }
        RegistryData saved = persisted;
        if (saved == null || saved.quarantineReason() != null) {
            return;
        }
        long epoch = saved.nextEpoch();
        for (MatchRuntime rt : matches.values()) {
            MatchRecord record = saved.record(rt.id());
            MatchData data = rt.data();
            if (!rt.persistent() || record == null) {
                continue;
            }
            boolean live = data != null && data.state() == MatchData.State.LIVE;
            saved.put((live ? record.withLastEpoch(epoch) : record)
                    .withLifecycle(rt.lifecycle(), Optional.ofNullable(rt.faultMessage())));
            if (data != null && live) {
                data.setDirty();
            }
        }
    }

    /** At server stop, after the levels unloaded every body: forgets every match without touching the world. */
    public void shutdown() {
        for (AreaTerrainStore store : terrainStores.values()) {
            store.awaitPendingWrites();
        }
        terrainStores.clear();
        for (DiskJournal journal : journals.values()) {
            journal.close();
        }
        journals.clear();
        closingJournals.values().forEach(CompletableFuture::join);
        closingJournals.clear();
        matches.clear();
        regions.clear();
        persisted = null;
    }

    private MatchRuntime registerFaulted(MatchRecord record, String reason) {
        MatchRuntime rt = new MatchRuntime(
                record.id(),
                record.space(),
                record.source(),
                defaultPolicy(),
                true,
                null,
                null,
                spawnBudget,
                record.map().map(ResourceLocation::parse).orElse(null),
                record.areaId().orElse(null),
                false,
                settings.reconnect().timeoutNanos());
        rt.restoredFaulted(reason);
        rt.onLifecycleChange(() -> recordChanged(rt));
        recordChanged(rt);
        releaseLevelAlive(server.getLevel(record.space().level()), rt);
        new MatchLog(LOG, record.id()).error(-1, "restored FAULTED: " + reason, new IllegalStateException(reason));
        register(rt);
        return rt;
    }

    /**
     * A match that restored FAULTED never runs, so the level-alive forced chunk an open-world match left in the saved
     * level goes (the chunk is a forced one, which the level persists across a restart).
     */
    private void releaseLevelAlive(@Nullable ServerLevel level, MatchRuntime rt) {
        if (level != null && rt.areaId() != null && !settings.leakTickets()) {
            spacePolicy(rt).release(level, rt.id(), rt.space());
        }
    }

    /** A saved match's record follows its lifecycle; dispose removes the record itself. */
    private void recordChanged(MatchRuntime rt) {
        if (rt.lifecycle() == MatchLifecycle.ENDED
                && journals.containsKey(rt.id().value())) {
            writeJournal(rt);
            closeJournal(rt.id());
        }
        RegistryData saved = persisted;
        if (!rt.persistent()
                || saved == null
                || saved.quarantineReason() != null
                || rt.lifecycle() == MatchLifecycle.DISPOSED) {
            return;
        }
        MatchRecord record = saved.record(rt.id());
        if (record != null) {
            saved.put(record.withLifecycle(rt.lifecycle(), Optional.ofNullable(rt.faultMessage())));
        }
    }

    /** A disposed saved match: its blob never saves again, its file goes, its record goes. */
    private void forget(MatchRuntime rt) {
        MatchData data = rt.data();
        if (data != null) {
            data.dispose();
        }
        ServerLevel level = server.getLevel(rt.space().level());
        if (level != null) {
            try {
                Files.deleteIfExists(Quarantine.dataFile(level, MatchData.name(rt.id())));
            } catch (IOException e) {
                new MatchLog(LOG, rt.id()).error(rt.tick(), "cannot delete the blob of the disposed match", e);
            }
        }
        RegistryData saved = persisted;
        if (saved != null && saved.quarantineReason() == null) {
            saved.remove(rt.id());
        }
    }

    /** The core's ports: the server's clock and path jobs, and the journal setting's sink. */
    private CorePorts ports(MetricsSink metrics, MatchId id, boolean persistent, boolean restoring) {
        JournalSink sink = DiskJournal.sink(
                settings.journal(),
                server,
                replayFiles,
                id,
                settings.journalRingMinutes(),
                settings.recordFullReplays(),
                persistent,
                restoring,
                closingJournals.getOrDefault(id.value(), CompletableFuture.completedFuture(null)));
        if (sink instanceof DiskJournal journal) {
            journals.put(id.value(), journal);
        }
        return new CorePorts(metrics, System::nanoTime, jobs, sink);
    }

    private void closeJournal(MatchId id) {
        DiskJournal journal = journals.remove(id.value());
        if (journal != null) {
            closingJournals.values().removeIf(CompletableFuture::isDone);
            closingJournals.put(id.value(), journal.closeAsync());
        }
    }

    /** Publishes the match journal once more at disposal or save. */
    private void writeJournal(MatchRuntime rt) {
        MatchCore core = rt.core();
        if (core != null) {
            core.flushJournal();
        }
    }

    private RegistryData usableRegistry() {
        RegistryData saved = persisted;
        if (saved == null) {
            throw new MatchRefusedException("saved matches are not loaded yet");
        }
        if (saved.quarantineReason() != null) {
            throw new MatchRefusedException("saved matches are off: " + saved.quarantineReason());
        }
        return saved;
    }

    private MatchId allocateId() {
        RegistryData saved = persisted;
        if (saved != null && saved.quarantineReason() == null) {
            return saved.allocateId();
        }
        return new MatchId(nextId++);
    }

    private FaultPolicy defaultPolicy() {
        return settings.faultsRethrow() ? FaultPolicy.RETHROW : FaultPolicy.CONTAIN;
    }

    private boolean rosterAvailable(MatchId id, MatchRoster roster) {
        for (UUID player : roster.members()) {
            MatchId occupied = seated.get(player);
            if (occupied != null && !occupied.equals(id)) return false;
        }
        return true;
    }

    private void register(MatchRuntime rt) {
        matches.put(rt.id().value(), rt);
        regionsOf(rt.space().level()).add(rt.id(), rt.space());
        // A refused restore retains its diagnostic runtime, never publishes its untrusted membership.
        if (rt.core() == null || rt.lifecycle() == MatchLifecycle.FAULTED) return;
        for (UUID player : rt.roster().members()) {
            seated.put(player, rt.id());
        }
    }

    private void drop(MatchRuntime rt) {
        closeJournal(rt.id());
        AreaTerrainStore store = terrainStores.remove(rt.id().value());
        if (store != null) {
            store.awaitPendingWrites();
        }
        rt.bodies().discardAll();
        matches.remove(rt.id().value());
        regionsOf(rt.space().level()).remove(rt.id());
        for (UUID player : rt.roster().members()) {
            if (seated.remove(player, rt.id())) {
                unseated.accept(player);
            }
        }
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
            int controls = 0, allies = 0;
            for (int f = 0; f < diplomacy.factions(); f++) {
                FactionSlot faction = new FactionSlot(f);
                if (diplomacy.controls(slot, faction)) controls |= 1 << f;
                if (diplomacy.allied(own, faction)) allies |= 1 << f;
            }
            return Optional.of(new PlayerAuthority(match.id().value(), slot, tick, own.value(), controls, allies));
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
        rt.roster().seat(player, slot, scope); // refused before anything changes if the slot is taken
        MatchId before = seated.put(player, rt.id());
        if (before != null && !before.equals(rt.id())) {
            MatchRuntime old = matches.get(before.value());
            if (old != null) {
                old.roster().unseat(player);
                markRoster(old);
            }
        }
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
        if (seat == null) return false;
        if (connected && !seat.match().roster().connect(player)) return false;
        if (!connected) seat.match().roster().disconnect(player);
        markRoster(seat.match()); // also while the simulation is paused
        return true;
    }

    /** The id of the match {@code player} sits in, or 0: what the fog gate asks for every pairing. */
    public int matchOf(UUID player) {
        MatchId id = seated.get(player);
        return id == null ? 0 : id.value();
    }

    private static void markRoster(MatchRuntime rt) {
        MatchData data = rt.data();
        if (data != null && data.state() == MatchData.State.LIVE) {
            data.setDirty();
        }
    }

    private MatchRuntime require(MatchId id) {
        MatchRuntime rt = matches.get(id.value());
        if (rt == null) {
            throw new MatchRefusedException("no match " + id);
        }
        return rt;
    }

    private static Supplier<MatchSnapshot> snapshotSupplier(MatchCore core, @Nullable AreaTerrainStore store) {
        return store == null
                ? core::snapshot
                : () -> {
                    store.saveDirty(core.queries());
                    return core.snapshot();
                };
    }

    public MatchRegionIndex regionsOf(ResourceKey<Level> level) {
        return regions.computeIfAbsent(level, k -> new MatchRegionIndex());
    }
}
