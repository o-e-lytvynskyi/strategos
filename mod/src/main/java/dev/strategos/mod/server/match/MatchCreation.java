package dev.strategos.mod.server.match;

import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.MapObject;
import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.content.ValuePath;
import dev.strategos.core.diag.MatchLog;
import dev.strategos.core.port.MetricsSink;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.FullSetupPlan;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.civ.CivBindException;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.econ.TreasureTemplate;
import dev.strategos.core.sim.map.GeneratedMap;
import dev.strategos.core.sim.map.MapGenerationRequest;
import dev.strategos.core.sim.territory.TerritoryRules;
import dev.strategos.core.sim.victory.VictoryRules;
import dev.strategos.mod.server.area.AreaRecord;
import dev.strategos.mod.server.area.AreaRegistry;
import dev.strategos.mod.server.area.AreaState;
import dev.strategos.mod.server.content.GeneratedMapPackage;
import dev.strategos.mod.server.content.MapPackage;
import dev.strategos.mod.server.content.MapPackageLoader;
import dev.strategos.mod.server.match.MatchRuntime.InitialTerrain;
import dev.strategos.mod.server.persist.AreaTerrainStore;
import dev.strategos.mod.server.persist.MatchData;
import dev.strategos.mod.server.persist.Quarantine;
import dev.strategos.mod.server.persist.RegistryData;
import dev.strategos.mod.server.world.ArenaPolicy;
import dev.strategos.mod.server.world.ArenaWorld;
import dev.strategos.mod.server.world.BlockClassTable;
import dev.strategos.mod.server.world.MaterialTable;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.DimensionDataStorage;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Match creation, map loading/generation/validation, space bounds checks, and open-world area match creation for
 * {@link MatchRegistry}.
 */
final class MatchCreation {
    private static final Logger LOG = LoggerFactory.getLogger(MatchRegistry.class);

    private MatchCreation() {}

    static MatchRuntime create(MatchRegistry registry, ServerLevel level, MatchSpace space, MatchOptions options) {
        return create(registry, level, space, options, registry.economy().get());
    }

    static MatchRuntime create(
            MatchRegistry registry,
            ServerLevel level,
            MatchSpace space,
            MatchOptions options,
            EconomyRules economyRules) {
        if (!space.level().equals(level.dimension())) {
            throw new IllegalArgumentException("space in " + space.level().location() + ", level "
                    + level.dimension().location());
        }
        check(registry, level, space, -1);
        ResourceLocation mapId = options.map();
        MapPackage map = mapId == null ? null : loadMap(registry.server(), mapId, space);
        return createWithPackage(
                registry,
                level,
                space,
                options,
                map,
                mapId,
                registry.templates().get(),
                economyRules,
                MatchLifecycleOps.captureInitialTerrain(registry),
                null);
    }

    static MatchRuntime create(
            MatchRegistry registry, ServerLevel level, MatchSpace space, MatchOptions options, MapPackage map) {
        Objects.requireNonNull(map, "map");
        if (!space.level().equals(level.dimension())) {
            throw new IllegalArgumentException("space in " + space.level().location() + ", level "
                    + level.dimension().location());
        }
        check(registry, level, space, -1);
        ResourceLocation mapId = resolveMapId(options, map.manifest());
        checkMapFits(mapId, map.manifest(), space);
        return createWithPackage(
                registry,
                level,
                space,
                options,
                map,
                mapId,
                registry.templates().get(),
                registry.economy().get(),
                MatchLifecycleOps.captureInitialTerrain(registry),
                null);
    }

    static MatchRuntime createGenerated(
            MatchRegistry registry,
            ServerLevel level,
            MatchSpace space,
            MapGenerationRequest request,
            MatchOptions options) {
        checkGeneratedFactions(request, options);
        if (!space.level().equals(level.dimension())) {
            throw new IllegalArgumentException("space in " + space.level().location() + ", level "
                    + level.dimension().location());
        }
        check(registry, level, space, -1);
        if (request.size() != space.sizeX() || request.size() != space.sizeZ()) {
            throw new MatchRefusedException("generated map " + request.script().id() + " is " + request.size() + " x "
                    + request.size() + ", the space " + space.sizeX() + " x " + space.sizeZ());
        }
        TemplateSet templateSet = registry.templates().get();
        EconomyRules economyRules = registry.economy().get();
        InitialTerrain terrain = MatchLifecycleOps.captureInitialTerrain(registry);
        MapPackage map = generateMap(request, templateSet, economyRules, terrain);
        MapManifest m = map.manifest();
        ResourceLocation mapId = resolveMapId(options, m);
        checkMapFits(mapId, m, space);
        double floor = space.minY()
                + (m.startSlots().isEmpty() ? 0 : m.startSlots().get(0).y());
        return createWithPackage(
                registry,
                level,
                space,
                options.withMap(mapId, floor),
                map,
                mapId,
                templateSet,
                economyRules,
                terrain,
                null);
    }

    static MatchRuntime createGeneratedInArena(
            MatchRegistry registry, MapGenerationRequest request, MatchOptions options) {
        checkGeneratedFactions(request, options);
        MinecraftServer server = registry.server();
        if (!ArenaWorld.isArena(server)) {
            throw new MatchRefusedException("this world is not a Strategos arena");
        }
        TemplateSet templateSet = registry.templates().get();
        EconomyRules economyRules = registry.economy().get();
        InitialTerrain terrain = MatchLifecycleOps.captureInitialTerrain(registry);
        MapPackage map = generateMap(request, templateSet, economyRules, terrain);
        MapManifest m = map.manifest();
        validatePopulation(m.population(), templateSet, economyRules);
        ResourceLocation mapId = resolveMapId(options, m);
        RegistryData saved = registry.persistence().usableRegistry();
        MatchSpace space =
                ArenaPolicy.slotSpace(saved.nextArenaSlot(), m.sizeX(), m.sizeZ(), m.minY(), m.minY() + m.height() - 1);
        check(registry, server.overworld(), space, -1);
        checkMapFits(mapId, m, space);
        double floor =
                m.minY() + (m.startSlots().isEmpty() ? 0 : m.startSlots().get(0).y());
        space.toBounds(floor);
        MatchRuntime rt = createWithPackage(
                registry,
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

    static MatchRuntime createConfiguredInArena(
            MatchRegistry registry,
            MapPackage map,
            FullSetupPlan plan,
            List<Command> commands,
            BlockClassTable pinnedClasses,
            MaterialTable pinnedMaterials) {
        MinecraftServer server = registry.server();
        if (!ArenaWorld.isArena(server)) {
            throw new MatchRefusedException("this world is not a Strategos arena");
        }
        RegistryData saved = registry.persistence().usableRegistry();
        MapManifest manifest = map.manifest();
        MatchSpace space = ArenaPolicy.slotSpace(
                saved.nextArenaSlot(),
                manifest.sizeX(),
                manifest.sizeZ(),
                manifest.minY(),
                manifest.minY() + manifest.height() - 1);
        return createConfigured(
                registry,
                server.overworld(),
                space,
                map,
                plan,
                commands,
                new InitialTerrain(pinnedClasses, pinnedMaterials),
                saved::allocateArenaSlot);
    }

    static MatchRuntime createConfigured(
            MatchRegistry registry,
            ServerLevel level,
            MatchSpace space,
            MapPackage map,
            FullSetupPlan plan,
            List<Command> commands,
            BlockClassTable pinnedClasses,
            MaterialTable pinnedMaterials) {
        return createConfigured(
                registry,
                level,
                space,
                map,
                plan,
                commands,
                new InitialTerrain(pinnedClasses, pinnedMaterials),
                () -> {});
    }

    private static MatchRuntime createConfigured(
            MatchRegistry registry,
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
        check(registry, level, space, -1);
        MapManifest manifest = map.manifest();
        TemplateSet templateSet = registry.templates().get();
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
                registry,
                level,
                space,
                options,
                map,
                mapId,
                templateSet,
                checked.rules().economy(),
                terrain,
                checked);
        try {
            rt.initializeDiplomacy(plan.authority());
            for (Command command : acceptedCommands) {
                rt.submit(PlayerSlot.ADMIN, command);
            }
            allocateSlot.run();
            return rt;
        } catch (RuntimeException failure) {
            try {
                MatchLifecycleOps.dispose(registry, rt.id());
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private static MatchRuntime createWithPackage(
            MatchRegistry registry,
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
        MatchPersistence persistence = registry.persistence();
        RegistryData saved = options.persistent() ? persistence.usableRegistry() : null;
        MatchId id = persistence.allocateId();
        Long seed = options.seed();
        MatchConfig config = configured == null
                ? new MatchConfig(
                        id,
                        seed != null ? seed : level.getRandom().nextLong(),
                        bounds,
                        options.factions(),
                        MatchRules.DEFAULTS.withEconomy(economyRules).withPlay(serverRules(registry, options.play())),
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
        try {
            MatchCore core =
                    MatchCore.create(config, templateSet, registry.ports(options.metrics(), id, saved != null, false));
            FaultPolicy policy = options.faultPolicy();
            if (policy == null) {
                policy = registry.defaultPolicy();
            }
            MatchData data = saved == null
                    ? null
                    : MatchData.live(
                            id,
                            MatchPersistence.snapshotSupplier(core, null),
                            saved::epoch,
                            registry.settings().reconnect().timeoutNanos());
            MatchRuntime rt = new MatchRuntime(
                    id,
                    space,
                    options.source(),
                    policy,
                    saved != null,
                    core,
                    data,
                    registry.spawnBudget(),
                    mapId,
                    null,
                    true,
                    registry.settings().reconnect().timeoutNanos());
            SaveTarget save = saved == null
                    ? null
                    : new SaveTarget(
                            saved,
                            level.getDataStorage(),
                            Quarantine.dataFile(level, MatchData.name(id)),
                            new MatchRecord(
                                    id,
                                    space,
                                    config.seed(),
                                    MatchLifecycle.CREATED,
                                    options.source(),
                                    saved.epoch(),
                                    Optional.empty(),
                                    Optional.ofNullable(mapId).map(ResourceLocation::toString)));
            var spacePolicy = MatchLifecycleOps.spacePolicy(registry.server(), rt);
            return install(
                    registry,
                    rt,
                    save,
                    () -> spacePolicy.prepare(level, id, space),
                    () -> spacePolicy.release(level, id, space),
                    () -> {
                        if (map != null) {
                            rt.importWith(
                                    new MapImporter(level, map, space.origin(), id.value(), registry.writer()),
                                    terrain);
                        } else {
                            rt.captureFogTerrain(level);
                            MatchLifecycleOps.prewarm(registry, level, rt, terrain);
                            rt.transition(MatchLifecycle.READY);
                            rt.transition(MatchLifecycle.RUNNING);
                        }
                    });
        } catch (RuntimeException | Error failure) {
            // The core may have opened its sink before a runtime or its save target could be constructed.
            rollback(failure, () -> persistence.closeJournal(id));
            if (failure instanceof CivBindException) {
                throw new MatchRefusedException(String.valueOf(failure.getMessage()));
            }
            throw failure;
        }
    }

    record SaveTarget(RegistryData registry, DimensionDataStorage storage, Path file, MatchRecord record) {}

    /** Register before touching the world, and undo all acquired state if any part of startup fails. */
    static MatchRuntime install(
            MatchRegistry registry,
            MatchRuntime rt,
            @Nullable SaveTarget save,
            Runnable prepare,
            Runnable release,
            Runnable finish) {
        MatchId id = rt.id();
        boolean prepareEntered = false;
        try {
            if (save != null) {
                MatchData data = Objects.requireNonNull(rt.data());
                save.storage().set(MatchData.name(id), data);
                data.setDirty();
                save.registry().put(save.record());
            }
            rt.onLifecycleChange(() -> registry.lifecycleChanged(rt));
            rt.transition(MatchLifecycle.PREPARING);
            registry.register(rt);
            prepareEntered = true;
            prepare.run();
            finish.run();
            return rt;
        } catch (Throwable failure) {
            if (prepareEntered) rollback(failure, release);
            rollback(failure, rt::releaseFollowTickets);
            rollback(failure, rt::clearImport);
            if (registry.get(id) != null) rollback(failure, () -> registry.drop(rt));
            if (save != null) {
                rollback(failure, () -> registry.persistence().forget(rt, save.registry(), save.file()));
                // DimensionDataStorage represents a missing cache entry with null.
                rollback(failure, () -> save.storage().set(MatchData.name(id), null));
            }
            rollback(failure, () -> registry.persistence().closeJournal(id));
            throw failure;
        }
    }

    private static void rollback(Throwable failure, Runnable undo) {
        try {
            undo.run();
        } catch (Throwable cleanup) {
            if (!Objects.equals(cleanup, failure)) failure.addSuppressed(cleanup);
        }
    }

    static MatchRuntime create(MatchRegistry registry, ServerLevel level, AreaRecord area, MatchOptions options) {
        if (area.state() != AreaState.READY) {
            throw new MatchRefusedException("area '" + area.name() + "' is " + area.state() + ", not READY");
        }
        if (!area.level().equals(level.dimension())) {
            throw new IllegalArgumentException("area '" + area.name() + "' in "
                    + area.level().location() + ", level " + level.dimension().location());
        }
        for (MatchRuntime existing : registry.matchesMap().values()) {
            if (Integer.valueOf(area.id()).equals(existing.areaId())) {
                throw new MatchRefusedException("area '" + area.name() + "' already has match " + existing.id());
            }
        }
        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight() - 1;
        MatchSpace space = area.shape().toMatchSpace(level.dimension(), minY, maxY);
        check(registry, level, space, area.id());
        ResourceLocation mapId = options.map();
        MapManifest manifest = mapId == null ? null : loadManifest(registry.server(), mapId);
        double floorY = Math.max(minY, Math.min(maxY, options.flatFloorY()));
        MatchBounds bounds;
        try {
            bounds = space.toBounds(floorY);
        } catch (IllegalArgumentException e) {
            throw new MatchRefusedException(String.valueOf(e.getMessage()));
        }
        MatchPersistence persistence = registry.persistence();
        RegistryData saved = options.persistent() ? persistence.usableRegistry() : null;
        MatchId id = persistence.allocateId(); // before the area changes state: nothing to undo if it fails
        return guardedAreaCreate(
                registry,
                id,
                area.id(),
                () -> createOnArea(registry, level, area, options, space, mapId, manifest, bounds, saved, id));
    }

    /** Runs an area match's creation; any failure, an {@link Error} included, undoes it all and is rethrown as is. */
    static MatchRuntime guardedAreaCreate(
            MatchRegistry registry, MatchId id, int areaId, Supplier<MatchRuntime> creation) {
        AreaRegistry areas = registry.areas();
        boolean claimed = false;
        try {
            if (areas != null) {
                areas.markInMatch(areaId); // can refuse: before anything is placed or registered
                claimed = true;
            }
            return creation.get();
        } catch (Throwable failure) {
            rollbackAreaMatch(registry, id, areaId, claimed, failure);
            throw failure;
        }
    }

    private static MatchRuntime createOnArea(
            MatchRegistry registry,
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
                MatchRules.DEFAULTS.withEconomy(registry.economy().get()).withPlay(options.play()),
                manifest == null ? List.of() : manifest.startSlots(),
                options.civs());
        MatchCore core;
        try {
            core = MatchCore.create(
                    config, registry.templates().get(), registry.ports(options.metrics(), id, saved != null, false));
        } catch (CivBindException e) {
            throw new MatchRefusedException(String.valueOf(e.getMessage()));
        }
        FaultPolicy policy = options.faultPolicy();
        if (policy == null) {
            policy = registry.defaultPolicy();
        }
        AreaTerrainStore store = AreaTerrainStore.open(registry.server(), area.id(), bounds, new MatchLog(LOG, id));
        MatchData data = null;
        if (saved != null) {
            registry.terrainStores().put(id.value(), store); // undone by guardedAreaCreate on any failure
            data = MatchData.live(
                    id,
                    MatchPersistence.snapshotSupplier(core, store),
                    saved::epoch,
                    registry.settings().reconnect().timeoutNanos());
        }
        MatchRuntime rt = new MatchRuntime(
                id,
                space,
                options.source(),
                policy,
                saved != null,
                core,
                data,
                registry.spawnBudget(),
                mapId,
                area.id(),
                false,
                registry.settings().reconnect().timeoutNanos());
        SaveTarget save = saved == null
                ? null
                : new SaveTarget(
                        saved,
                        level.getDataStorage(),
                        Quarantine.dataFile(level, MatchData.name(id)),
                        new MatchRecord(
                                id,
                                space,
                                config.seed(),
                                MatchLifecycle.CREATED,
                                options.source(),
                                saved.epoch(),
                                Optional.empty(),
                                Optional.ofNullable(mapId).map(ResourceLocation::toString),
                                Optional.of(area.id())));
        var spacePolicy = MatchLifecycleOps.spacePolicy(registry.server(), rt);
        // The same registration and rollback as an arena match: ticket, registry, region, saved data and journal.
        return install(
                registry,
                rt,
                save,
                () -> spacePolicy.prepare(level, id, space),
                () -> spacePolicy.release(level, id, space),
                () -> {
                    rt.pages().prewarmFromStore(store, rt.tick() + 1, registry.jobs());
                    store.releaseRestoreCache();
                    rt.transition(MatchLifecycle.READY);
                    rt.transition(MatchLifecycle.RUNNING);
                });
    }

    /**
     * What a failed area match leaves besides what {@link #install} already undid: its journal, terrain store,
     * record and the area's claim. Each step is independent and idempotent; no failure hides the cause.
     */
    private static void rollbackAreaMatch(
            MatchRegistry registry, MatchId id, int areaId, boolean claimed, Throwable cause) {
        if (registry.matchesMap().containsKey(id.value())) {
            rollback(cause, () -> MatchLifecycleOps.dispose(registry, id));
        }
        rollback(cause, () -> registry.persistence().closeJournal(id));
        rollback(cause, () -> {
            AreaTerrainStore store = registry.terrainStores().remove(id.value());
            if (store != null) store.awaitPendingWrites();
        });
        rollback(cause, () -> {
            RegistryData saved = registry.persistence().persisted();
            if (saved != null && saved.record(id) != null) saved.remove(id);
        });
        if (claimed) {
            rollback(cause, () -> {
                AreaRegistry areas = registry.areas();
                if (areas != null) areas.markReadyAfterMatch(areaId);
            });
        }
    }

    static MatchRuntime createInArena(MatchRegistry registry, ResourceLocation map, MatchOptions options) {
        MinecraftServer server = registry.server();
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
            validatePopulation(
                    m.population(),
                    registry.templates().get(),
                    registry.economy().get());
        }
        int slot = registry.persistence().usableRegistry().allocateArenaSlot();
        MatchSpace space = ArenaPolicy.slotSpace(slot, m.sizeX(), m.sizeZ(), m.minY(), m.minY() + m.height() - 1);
        double floor =
                m.minY() + (m.startSlots().isEmpty() ? 0 : m.startSlots().get(0).y());
        return create(registry, server.overworld(), space, options.withMap(map, floor));
    }

    private static MapManifest loadManifest(MinecraftServer server, ResourceLocation mapId) {
        try {
            return MapPackageLoader.manifest(server, mapId);
        } catch (IllegalArgumentException e) {
            throw new MatchRefusedException(String.valueOf(e.getMessage()));
        }
    }

    /** The package, checked against the space: the same size, and a band as high as the map. */
    private static MapPackage loadMap(MinecraftServer server, ResourceLocation id, MatchSpace space) {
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

    private static MapPackage generateMap(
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

    private static void check(MatchRegistry registry, ServerLevel level, MatchSpace space, int ignoreAreaId) {
        int maxSide = space.mask() != null ? MatchBounds.MAX_SIZE : MatchRegistry.MAX_SIZE;
        int maxBand = space.mask() != null ? MatchBounds.MAX_HEIGHT : MatchRegistry.MAX_HEIGHT;
        if (space.sizeX() < MatchRegistry.MIN_SIZE
                || space.sizeX() > maxSide
                || space.sizeZ() < MatchRegistry.MIN_SIZE
                || space.sizeZ() > maxSide) {
            throw new MatchRefusedException("match size " + space.sizeX() + " x " + space.sizeZ() + " outside "
                    + MatchRegistry.MIN_SIZE + ".." + maxSide);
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
        MatchId other = registry.regionsOf(space.level()).overlapping(space, MatchRegistry.MARGIN);
        if (other != null) {
            throw new MatchRefusedException(
                    "match space overlaps match " + other + " within " + MatchRegistry.MARGIN + " blocks");
        }
        Integer area = registry.regionsOf(space.level()).overlappingArea(space, MatchRegistry.MARGIN, ignoreAreaId);
        if (area != null) {
            throw new MatchRefusedException(
                    "match space overlaps area #" + area + " within " + MatchRegistry.MARGIN + " blocks");
        }
    }

    /**
     * The match's play rules: the server's data rules (victory, territory) where the options leave a set at its
     * defaults, the options' own where they set it (a scenario's or a test's rules win over the data pack's).
     */
    private static PlayRules serverRules(MatchRegistry registry, PlayRules play) {
        PlayRules out = play;
        if (out.victoryRules().equals(VictoryRules.DEFAULTS)) {
            out = out.withVictoryRules(registry.victoryRules().get());
        }
        if (out.territoryRules().equals(TerritoryRules.DEFAULTS)) {
            out = out.withTerritoryRules(registry.territoryRules().get());
        }
        return out;
    }
}
