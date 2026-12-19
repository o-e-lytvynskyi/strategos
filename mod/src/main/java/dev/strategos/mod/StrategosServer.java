package dev.strategos.mod;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.RawCiv;
import dev.strategos.core.content.RawTech;
import dev.strategos.core.content.RawTemplate;
import dev.strategos.core.content.TemplateProblem;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.port.JobExecutor;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.territory.TerritoryRules;
import dev.strategos.core.sim.victory.VictoryRules;
import dev.strategos.mod.registry.ModDataMaps;
import dev.strategos.mod.server.area.AreaRegistry;
import dev.strategos.mod.server.area.Pregeneration;
import dev.strategos.mod.server.body.BodyEvents;
import dev.strategos.mod.server.body.SpawnBudget;
import dev.strategos.mod.server.commander.CommanderGuard;
import dev.strategos.mod.server.commander.CommanderService;
import dev.strategos.mod.server.content.Campaigns;
import dev.strategos.mod.server.content.ResourceFiles;
import dev.strategos.mod.server.content.ServerTemplates;
import dev.strategos.mod.server.content.TemplateFiles;
import dev.strategos.mod.server.content.TemplateReloadListener;
import dev.strategos.mod.server.content.TemplateSync;
import dev.strategos.mod.server.content.TerritoryRuleFiles;
import dev.strategos.mod.server.content.VictoryRuleFiles;
import dev.strategos.mod.server.debug.DebugFeed;
import dev.strategos.mod.server.debug.PerfDump;
import dev.strategos.mod.server.fog.FogTerrainService;
import dev.strategos.mod.server.fog.InterestSets;
import dev.strategos.mod.server.fog.TrackerRefresher;
import dev.strategos.mod.server.jobs.PathThreads;
import dev.strategos.mod.server.match.FullSkirmishes;
import dev.strategos.mod.server.match.MapDrafts;
import dev.strategos.mod.server.match.MapImports;
import dev.strategos.mod.server.match.MatchRegistry;
import dev.strategos.mod.server.match.ReconnectService;
import dev.strategos.mod.server.match.ServerLobby;
import dev.strategos.mod.server.match.Skirmishes;
import dev.strategos.mod.server.match.Tutorials;
import dev.strategos.mod.server.net.NetGateway;
import dev.strategos.mod.server.net.Replication;
import dev.strategos.mod.server.persist.ReplayFiles;
import dev.strategos.mod.server.tick.BetweenTicks;
import dev.strategos.mod.server.tick.FaultBarrier;
import dev.strategos.mod.server.world.ArenaWorld;
import dev.strategos.mod.server.world.BlockClassTable;
import dev.strategos.mod.server.world.BlockWriter;
import dev.strategos.mod.server.world.MatchSky;
import dev.strategos.mod.server.world.MaterialTable;
import dev.strategos.mod.server.world.Protection;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.common.conditions.ConditionalOps;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.datamaps.DataMapsUpdatedEvent;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Everything Strategos keeps for one running server, from {@code ServerAboutToStartEvent} (before the levels exist)
 * to {@code ServerStoppedEvent}: an integrated server gets a fresh one per world. The one static holder (rule B8's
 * first exception); everything else hangs off it.
 */
public final class StrategosServer {
    private static final Logger LOG = LoggerFactory.getLogger(StrategosServer.class);
    private static volatile @Nullable StrategosServer current;

    private final MinecraftServer server;
    private final StrategosSettings settings;
    private final SpawnBudget spawnBudget = new SpawnBudget();
    private final BetweenTicks betweenTicks = new BetweenTicks();
    private final FaultBarrier faults;
    private final Protection protection = new Protection();
    private final MatchRegistry matches;
    private final AreaRegistry areas;
    private final Pregeneration pregeneration = new Pregeneration();
    private final BlockWriter writer;
    private final MapImports mapImports = new MapImports();
    private final MapDrafts mapDrafts = new MapDrafts();
    private final JobExecutor jobs;
    private final ServerTemplates templates = new ServerTemplates();
    private final TemplateSync templateSync = new TemplateSync();
    private final CommanderService commanders = new CommanderService();
    private final Skirmishes skirmishes = new Skirmishes();
    private final FullSkirmishes fullSkirmishes = new FullSkirmishes();
    private final Tutorials tutorials = new Tutorials();
    private final MatchSky sky = new MatchSky();
    private final ServerLobby lobby;
    private final FogTerrainService.PacketFilter fogPacketFilter = new FogTerrainService.PacketFilter();
    private final ReplayFiles replayFiles = new ReplayFiles();
    private final NetGateway net;
    private final ReconnectService reconnects;
    private final InterestSets interest = new InterestSets();
    private final BodyEvents.FogFailures fogFailures = new BodyEvents.FogFailures();
    private final DebugFeed debug;
    private final Replication replication;
    private final TrackerRefresher trackerRefresher;
    private final PerfDump perf;
    private volatile BlockClassTable blockClasses;
    private volatile MaterialTable materials;
    private ArenaWorld.Outcome arena = ArenaWorld.Outcome.NOT_AN_ARENA;

    private StrategosServer(MinecraftServer server, StrategosSettings settings) {
        this.server = server;
        this.settings = settings;
        this.jobs = PathThreads.executor(PathThreads.count(
                settings.pathThreads(), Runtime.getRuntime().availableProcessors(), server.isDedicatedServer()));
        this.faults = new FaultBarrier(server);
        this.writer = new BlockWriter(settings.writerBudget(), settings.importBudget());
        loadTemplatesAtStart();
        this.matches = new MatchRegistry(
                server,
                settings,
                spawnBudget,
                writer,
                this::blockClasses,
                this::materials,
                jobs,
                replayFiles,
                () -> templates.set(),
                this::economy,
                this::victoryRules,
                this::territoryRules);
        this.matches.onSeatingRevocation(fogPacketFilter::revokeBeforeSeating);
        this.matches.onFogStateChanged(() -> fogPacketFilter.sync(matches));
        this.areas = AreaRegistry.forServer(server, this.matches::regionsOf);
        this.matches.areas(this.areas);
        this.areas.onReleaseMatch(this.matches::disposeAreaMatch);
        this.matches.onUnseated(uuid -> {
            ServerPlayer player = server.getPlayerList().getPlayer(uuid);
            if (player != null) {
                commanders.leave(server, player);
            }
        });
        this.net = new NetGateway(server, () -> this.matches, faults);
        this.reconnects = new ReconnectService(server, matches, commanders, net);
        this.lobby = new ServerLobby(this);
        this.debug =
                new DebugFeed(server, () -> this.matches, net, StrategosConfig.INSTANCE.debugPermission.getAsInt());
        this.perf = new PerfDump(server, () -> this.matches);
        this.replication = new Replication(server, () -> this.matches, net);
        this.trackerRefresher = new TrackerRefresher(server, () -> this.matches, this.interest);
        this.blockClasses = buildBlockClasses();
        this.materials = buildMaterials();
    }

    /** Every block state's nav class, with the {@code strategos:nav_class} overrides of the loaded data packs. */
    private static BlockClassTable buildBlockClasses() {
        return BlockClassTable.build(block -> block.builtInRegistryHolder().getData(ModDataMaps.NAV_CLASS));
    }

    /** Every block state's material, from the {@code strategos:resource_yield} entries of the loaded data packs. */
    private static MaterialTable buildMaterials() {
        return MaterialTable.build(block -> block.builtInRegistryHolder().getData(ModDataMaps.RESOURCE_YIELD));
    }

    /** The running server's holder; throws when no server runs. */
    public static StrategosServer get() {
        StrategosServer s = current;
        if (s == null) {
            throw new IllegalStateException("no Strategos server");
        }
        return s;
    }

    public static @Nullable StrategosServer getOrNull() {
        return current;
    }

    public FogTerrainService.PacketFilter fogPacketFilter() {
        return fogPacketFilter;
    }

    public ReplayFiles replayFiles() {
        return replayFiles;
    }

    public MinecraftServer server() {
        return server;
    }

    public MatchRegistry matches() {
        return matches;
    }

    /** The server's claimed open-world areas (MAP-06). */
    public AreaRegistry areas() {
        return areas;
    }

    /** The per-tick area pregeneration runner (MAP-06). */
    public Pregeneration pregeneration() {
        return pregeneration;
    }

    /** Where page and path jobs run: the {@code strategos-path-N} pool, or inline with {@code pathThreads = 0}. */
    public JobExecutor jobs() {
        return jobs;
    }

    /** The server's template set, its id table and the last load's problems (DATA-03). */
    public ServerTemplates templates() {
        return templates;
    }

    /** The levels whose time a match with day and night drives (MATCH-16). */
    public MatchSky sky() {
        return sky;
    }

    /** The server-owned authenticated multiplayer lobby and transient launch transaction. */
    public ServerLobby lobby() {
        return lobby;
    }

    /** The skirmishes waiting for their import to be set up (QA-11.5). */
    public Skirmishes skirmishes() {
        return skirmishes;
    }

    public Tutorials tutorials() {
        return tutorials;
    }

    public FullSkirmishes fullSkirmishes() {
        return fullSkirmishes;
    }

    /** The seated players' RTS bodies, jumps and re-pairs (CAM-03). */
    public CommanderService commanders() {
        return commanders;
    }

    public TemplateSync templateSync() {
        return templateSync;
    }

    /**
     * A reload's templates, from {@link TemplateReloadListener}: compiled, linted and, when good, swapped into every
     * running match; the outcome is logged, and told to the operators online.
     */
    public ServerTemplates.Outcome loadTemplates(List<RawTemplate> raws, List<TemplateProblem> problems) {
        TemplateFiles.Read read = TemplateFiles.read(server.getResourceManager());
        addNew(problems, read.problems());
        List<RawTech> techs = TemplateFiles.rawTechs(read, conditionalOps(), problems);
        List<RawCiv> civs = TemplateFiles.rawCivs(read, conditionalOps(), problems);
        return loadTemplates(raws, techs, civs, problems, TemplateFiles.blueprints(read, problems));
    }

    /**
     * As {@link #loadTemplates(List, List)}, with the blueprints, technologies and civilisations the reload read
     * (BLD-01, TECH-01, CIV-01).
     */
    public ServerTemplates.Outcome loadTemplates(
            List<RawTemplate> raws,
            List<RawTech> techs,
            List<RawCiv> civs,
            List<TemplateProblem> problems,
            Map<String, Blueprint> blueprints) {
        return loadTemplates(raws, techs, civs, problems, blueprints, server.getResourceManager());
    }

    /** Compiles and lints the candidate against the resources supplied by the reload. */
    public ServerTemplates.Outcome loadTemplates(
            List<RawTemplate> raws,
            List<RawTech> techs,
            List<RawCiv> civs,
            List<TemplateProblem> problems,
            Map<String, Blueprint> blueprints,
            ResourceManager resources) {
        return report(templates.load(
                raws,
                techs,
                civs,
                problems,
                server.registryAccess(),
                matches.all(),
                blueprints,
                set -> lintReloadResources(resources, set)));
    }

    /** Validates scenarios and campaigns against the candidate reload's resource catalogue. */
    public static List<TemplateProblem> lintReloadResources(ResourceManager resources, TemplateSet templates) {
        List<String> economyProblems = new ArrayList<>();
        EconomyRules candidateEconomy = ResourceFiles.read(resources, economyProblems);
        economyProblems.forEach(p -> LOG.error("Resources: {}", p));
        return Campaigns.lint(resources, templates, candidateEconomy);
    }

    /** The blueprints of the loaded data packs, read now on this thread. */
    public Map<String, Blueprint> packBlueprints(List<TemplateProblem> problems) {
        return TemplateFiles.blueprints(TemplateFiles.read(server.getResourceManager()), problems);
    }

    private ServerTemplates.Outcome report(ServerTemplates.Outcome outcome) {
        if (outcome.accepted()) {
            LOG.info("Templates: {}", outcome.message());
        } else {
            LOG.error("Templates: {}", outcome.message());
            outcome.problems().forEach(p -> LOG.error("  {}", p));
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.hasPermissions(2)) {
                player.sendSystemMessage(Component.literal("[Strategos] templates " + outcome.message()));
            }
        }
        return outcome;
    }

    /**
     * {@code /strategos templates reload}: the loaded data packs' templates read again, without a full {@code /reload};
     * a good set goes to every player too.
     */
    public ServerTemplates.Outcome reloadTemplates() {
        List<TemplateProblem> problems = new ArrayList<>();
        ServerTemplates.Outcome outcome = loadTemplates(packTemplates(problems), problems);
        if (outcome.accepted()) {
            server.getPlayerList().getPlayers().forEach(player -> templateSync.send(this, player));
        }
        return outcome;
    }

    private ConditionalOps<JsonElement> conditionalOps() {
        return new ConditionalOps<>(
                RegistryOps.create(JsonOps.INSTANCE, server.registryAccess()),
                server.getServerResources().managers().getConditionContext());
    }

    /**
     * The resources of the loaded data packs (ECO-01), read when a match is created: a new match copies them into its
     * rules. A bad file is logged and D-10's four are used.
     */
    public EconomyRules economy() {
        List<String> problems = new ArrayList<>();
        EconomyRules rules = ResourceFiles.read(server.getResourceManager(), problems);
        problems.forEach(p -> LOG.error("Resources: {}", p));
        return rules;
    }

    /**
     * Victory durations and counts of the loaded data packs ({@code rules/victory.json}, MATCH-10), read when a match
     * is created. A bad file is logged and {@link VictoryRules#DEFAULTS} is used.
     */
    public VictoryRules victoryRules() {
        List<String> problems = new ArrayList<>();
        VictoryRules rules = VictoryRuleFiles.read(server.getResourceManager(), problems);
        problems.forEach(p -> LOG.error("Victory rules: {}", p));
        return rules;
    }

    /**
     * Territory decay rates of the loaded data packs ({@code rules/territory.json}, TERR-04), read when a match is
     * created. A bad file is logged and {@link TerritoryRules#DEFAULTS} is used.
     */
    public TerritoryRules territoryRules() {
        List<String> problems = new ArrayList<>();
        TerritoryRules rules = TerritoryRuleFiles.read(server.getResourceManager(), problems);
        problems.forEach(p -> LOG.error("Territory rules: {}", p));
        return rules;
    }

    /** The templates of the data packs the server started with, read here: no server was up when they applied. */
    private void loadTemplatesAtStart() {
        List<TemplateProblem> problems = new ArrayList<>();
        TemplateFiles.Read read = TemplateFiles.read(server.getResourceManager());
        problems.addAll(read.problems());
        List<RawTemplate> raws = TemplateFiles.raws(read, conditionalOps(), problems);
        List<RawTech> techs = TemplateFiles.rawTechs(read, conditionalOps(), problems);
        List<RawCiv> civs = TemplateFiles.rawCivs(read, conditionalOps(), problems);
        report(templates.load(
                raws,
                techs,
                civs,
                problems,
                server.registryAccess(),
                List.of(),
                TemplateFiles.blueprints(read, problems),
                set -> Campaigns.lint(server.getResourceManager(), set, economy())));
    }

    /** The technologies of the loaded data packs, read now on this thread; the files' problems go to {@code problems}. */
    public List<RawTech> packTechs(List<TemplateProblem> problems) {
        TemplateFiles.Read read = TemplateFiles.read(server.getResourceManager());
        addNew(problems, read.problems());
        return TemplateFiles.rawTechs(read, conditionalOps(), problems);
    }

    /** {@code more} added to {@code problems} but for those already there: callers read the same files twice. */
    private static void addNew(List<TemplateProblem> problems, List<TemplateProblem> more) {
        for (TemplateProblem p : more) {
            if (!problems.contains(p)) {
                problems.add(p);
            }
        }
    }

    /** The templates of the loaded data packs, read now on this thread; the problems of the files go to {@code problems}. */
    public List<RawTemplate> packTemplates(List<TemplateProblem> problems) {
        TemplateFiles.Read read = TemplateFiles.read(server.getResourceManager());
        problems.addAll(read.problems());
        return TemplateFiles.raws(read, conditionalOps(), problems);
    }

    /** Map imports that belong to no match. */
    public MapImports mapImports() {
        return mapImports;
    }

    public MapDrafts mapDrafts() {
        return mapDrafts;
    }

    /** Every block Strategos writes goes through it (rule B7). */
    public BlockWriter writer() {
        return writer;
    }

    public StrategosSettings settings() {
        return settings;
    }

    /** The only sender (B6). */
    public NetGateway net() {
        return net;
    }

    /** The bodies each player is paired with. */
    public InterestSets interest() {
        return interest;
    }

    /** Replication tier 2's sender (NET-08). */
    public Replication replication() {
        return replication;
    }

    /** The movement overlay's feed to subscribed operators (PATH-10). */
    public DebugFeed debug() {
        return debug;
    }

    /** {@code /strategos perf}'s recordings. */
    public PerfDump perf() {
        return perf;
    }

    /** The guard of match blocks (BLD-07). */
    public Protection protection() {
        return protection;
    }

    public FaultBarrier faults() {
        return faults;
    }

    public BodyEvents.FogFailures fogFailures() {
        return fogFailures;
    }

    /** Makes vanilla's tracking ask the fog gate again; its time is a perf soak's report (PERF-09). */
    public TrackerRefresher trackerRefresher() {
        return trackerRefresher;
    }

    /** Our work outside the server's measured ticks (budget C). */
    public BetweenTicks betweenTicks() {
        return betweenTicks;
    }

    public SpawnBudget spawnBudget() {
        return spawnBudget;
    }

    /** What the arena check did on this start. */
    public ArenaWorld.Outcome arena() {
        return arena;
    }

    /** Immutable: page jobs read it from any thread; a data map reload replaces it. */
    public BlockClassTable blockClasses() {
        return blockClasses;
    }

    /** Every block state's material (ECO-02). */
    public MaterialTable materials() {
        return materials;
    }

    /** Tags reloaded on the server: other mods' doors, fences, leaves and climbables may have changed. */
    public static void onTagsUpdated(TagsUpdatedEvent event) {
        StrategosServer s = current;
        if (s != null && event.getUpdateCause() == TagsUpdatedEvent.UpdateCause.SERVER_DATA_LOAD) {
            s.blockClasses = buildBlockClasses();
            s.materials = buildMaterials();
        }
    }

    /** The block registry's data maps reloaded on the server: the overrides may have changed. */
    public static void onDataMapsUpdated(DataMapsUpdatedEvent event) {
        StrategosServer s = current;
        if (s != null
                && event.getRegistryKey().equals(Registries.BLOCK)
                && event.getCause() == DataMapsUpdatedEvent.UpdateCause.SERVER_RELOAD) {
            s.blockClasses = buildBlockClasses();
            s.materials = buildMaterials();
        }
    }

    /** After every level ticked: the perf rows and the debug feed of this tick, then what the gateway queued goes out. */
    public static void onTickPost(ServerTickEvent.Post event) {
        StrategosServer s = current;
        if (s != null) {
            long start = System.nanoTime();
            CommanderGuard.tick(s); // also covers spectators whose Player.tick/Post was skipped
            s.protection.restoreAll(s); // the backstop: protected blocks changed behind the writer (BLD-07)
            s.perf.tick();
            s.debug.tick();
            s.replication.tick();
            refreshTracking(s.trackerRefresher::tick);
            FogTerrainService.refresh(s);
            s.net.flush();
            s.betweenTicks.tickEnds(System.nanoTime() - start);
        }
    }

    /** A tracker fault must not skip terrain refresh, network flush or tick accounting. */
    static void refreshTracking(Runnable refresh) {
        try {
            refresh.run();
        } catch (RuntimeException failure) {
            LOG.error("Fog tracker refresh failed", failure);
        }
    }

    /** A chunk reached a player: schedule exact vanilla tracker pairs for that chunk. */
    public static void onChunkSent(ChunkWatchEvent.Sent event) {
        StrategosServer s = current;
        if (s != null) {
            s.trackerRefresher.chunkSent(event.getPlayer(), event.getLevel(), event.getPos());
        }
    }

    /** A chunk loaded on a server level: release its deferred writes and refresh ticketless matches (M13 §2.5). */
    public static void onChunkLoad(ChunkEvent.Load event) {
        StrategosServer s = current;
        if (s != null && event.getLevel() instanceof ServerLevel level) {
            ChunkPos pos = event.getChunk().getPos();
            s.writer.onChunkLoad(level, event.getChunk());
            s.matches.onChunkLoad(level, pos.x, pos.z);
        }
    }

    /** A player came in: one that sits in a match hears which, as it did when it joined it ({@code match_join}). */
    public static void onLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        StrategosServer s = current;
        if (s != null && event.getEntity() instanceof ServerPlayer player) {
            if (!s.net.acceptsLogin(player)) return;
            s.reconnects.loggedIn(player);
            s.fogPacketFilter.loggedIn(player);
            s.fogPacketFilter.sync(s.matches);
        }
    }

    /** A player left: its rate limits, queue and debug subscription go; its seat stays, for its return. */
    public static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        StrategosServer s = current;
        if (s != null && event.getEntity() instanceof ServerPlayer player) {
            if (!s.net.acceptsLogout(player)) return;
            s.fogPacketFilter.loggedOut(player);
            s.matches.connection(player.getUUID(), false);
            s.net.forget(player);
            s.commanders.forget(player);
            s.templateSync.forget(player);
            s.interest.forget(player.getUUID());
            s.debug.forget(player);
            s.replication.forget(player.getUUID());
        }
    }

    public static void onAboutToStart(ServerAboutToStartEvent event) {
        MinecraftServer server = event.getServer();
        current = new StrategosServer(server, StrategosSettings.fromSystemProperties(server.getServerDirectory()));
    }

    /** The levels exist now: the saved matches come back, PAUSED, and a new arena world gets its rules. */
    public static void onStarted(ServerStartedEvent event) {
        StrategosServer s = current;
        if (s != null) {
            s.matches.loadPersisted();
            s.areas.loadPersisted(s.server);
            s.areas.readyUnmatched(s.matches.areaIds(false));
            s.arena = ArenaWorld.onStarted(s.server, s.matches.persisted(), s.writer);
        }
    }

    /** After the run loop, before {@code stopServer} saves the levels: the live blobs and the registry are marked dirty. */
    public static void onStopping(ServerStoppingEvent event) {
        StrategosServer s = current;
        if (s != null) {
            prepareStop(
                    () -> {
                        try {
                            s.fullSkirmishes.shutdown(s);
                        } finally {
                            try {
                                s.tutorials.shutdown(s);
                            } finally {
                                s.lobby.shutdown();
                            }
                        }
                    },
                    () -> {
                        s.areas.prepareSave();
                        s.areas.readyUnmatched(s.matches.areaIds(true));
                        s.matches.prepareSave();
                    });
        }
    }

    static void prepareStop(Runnable closeLobby, Runnable saveMatches) {
        Throwable cleanupFailure = null;
        try {
            closeLobby.run();
        } catch (RuntimeException | Error failure) {
            cleanupFailure = failure;
            LOG.error("Lobby cleanup failed during server shutdown", failure);
        }
        try {
            saveMatches.run();
        } catch (RuntimeException | Error saveFailure) {
            if (cleanupFailure != null && !cleanupFailure.equals(saveFailure)) {
                saveFailure.addSuppressed(cleanupFailure);
            }
            throw saveFailure;
        }
    }

    public static void onStopped(ServerStoppedEvent event) {
        StrategosServer s = current;
        if (s != null) {
            s.pregeneration.shutdown();
            s.areas.shutdown();
            s.matches.shutdown();
            if (s.jobs instanceof AutoCloseable pool) {
                try {
                    pool.close(); // the matches are saved and gone: no join waits on a worker now
                } catch (Exception e) {
                    throw new IllegalStateException("the path job pool did not stop", e);
                }
            }
        }
        current = null;
    }
}
