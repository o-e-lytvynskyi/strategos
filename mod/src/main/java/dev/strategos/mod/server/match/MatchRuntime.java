package dev.strategos.mod.server.match;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.MapObject;
import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.diag.MatchLog;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Resign;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SetAi;
import dev.strategos.core.protocol.SpawnDeposit;
import dev.strategos.core.protocol.SpawnRelics;
import dev.strategos.core.protocol.SpawnTreasure;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.AgentUpdate;
import dev.strategos.core.sim.BuildingDestroyed;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.ComputerStyle;
import dev.strategos.core.sim.ContentSwap;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.ExternalDamage;
import dev.strategos.core.sim.FactionExpiry;
import dev.strategos.core.sim.InputEvent;
import dev.strategos.core.sim.JobDelivery;
import dev.strategos.core.sim.LeaderUpdate;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.OutputEvent;
import dev.strategos.core.sim.PresentationSetup;
import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.TickInputs;
import dev.strategos.core.sim.TickOutputs;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.DeliveryMode;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.body.AgentTracker;
import dev.strategos.mod.server.body.BodyRegistry;
import dev.strategos.mod.server.body.SpawnBudget;
import dev.strategos.mod.server.content.Scenarios;
import dev.strategos.mod.server.persist.MatchData;
import dev.strategos.mod.server.tick.InputCollector;
import dev.strategos.mod.server.tick.OutputAppliers;
import dev.strategos.mod.server.world.BlockClassTable;
import dev.strategos.mod.server.world.FollowTickets;
import dev.strategos.mod.server.world.GateDoorBlocks;
import dev.strategos.mod.server.world.MaterialTable;
import dev.strategos.mod.server.world.PageJobs;
import dev.strategos.mod.server.world.WorldReconciler;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;

/**
 * One match in the world: its core, its bodies, its lifecycle and the commands waiting for the next step. Only the
 * server thread touches it; only the match registry makes one.
 */
public final class MatchRuntime {
    /** Each paused input queue leaves ample headroom for the journal's per-tick event limit. */
    public static final int PAUSED_INPUT_LIMIT = 4_096;

    private dev.strategos.mod.server.world.WorldReconciler.@org.jspecify.annotations.Nullable Result reconciled;
    private @Nullable DiplomacySetup diplomacySetup;
    private @Nullable PresentationSetup presentationSetup;
    private @Nullable ContentSwap swap; // a reload's set, for the next step
    private final MatchId id;
    private final MatchSpace space;
    private final MatchSource source;
    private final FaultPolicy faultPolicy;
    private final boolean persistent;
    private final @Nullable MatchCore core;
    private final @Nullable MatchData data;
    private final BodyRegistry bodies;
    private final GateDoorBlocks doors = new GateDoorBlocks();
    private final SpawnBudget spawnBudget;
    private final MatchLog log;
    /** The tick from which the match's computer seats are named in the log (AI-14). */
    private static final long STYLE_LOGGED_AT = 200;

    private boolean styleLogged;
    private final @Nullable ResourceLocation map;
    private final @Nullable Integer areaId;
    private final PageJobs pages;
    private @Nullable FollowTickets follow;
    private final MatchRoster roster;
    private final AgentTracker agents;
    private final WorldReconciler.ClaimIndex claimIndex = new WorldReconciler.ClaimIndex();
    private final List<CommandEnvelope> inbox = new ArrayList<>();
    private final Set<FactionSlot> expiryIssued = new HashSet<>();
    private final List<FactionExpiry> expiryInputs = new ArrayList<>();
    private final List<ExternalDamage> damage = new ArrayList<>();
    private final CommandReplies replies = new CommandReplies();
    private final List<Consumer<TickOutputs>> listeners = new ArrayList<>();
    private MatchLifecycle lifecycle = MatchLifecycle.CREATED;
    private @Nullable String faultMessage;
    private int nextClientSeq = 1;
    private Runnable onLifecycleChange = () -> {};

    record InitialTerrain(BlockClassTable classes, MaterialTable materials) {}

    private @Nullable MapImporter importer;
    private @Nullable InitialTerrain initialTerrain;
    private final Set<CommandEnvelope> pendingStartup = Collections.newSetFromMap(new IdentityHashMap<>());
    private @Nullable String importedHash;
    private long importMillis = -1;
    private long fxNanos;

    MatchRuntime(
            MatchId id,
            MatchSpace space,
            MatchSource source,
            FaultPolicy faultPolicy,
            boolean persistent,
            @Nullable MatchCore core,
            @Nullable MatchData data,
            SpawnBudget spawnBudget,
            @Nullable ResourceLocation map,
            long reclaimNanos) {
        this(id, space, source, faultPolicy, persistent, core, data, spawnBudget, map, null, reclaimNanos);
    }

    MatchRuntime(
            MatchId id,
            MatchSpace space,
            MatchSource source,
            FaultPolicy faultPolicy,
            boolean persistent,
            @Nullable MatchCore core,
            @Nullable MatchData data,
            SpawnBudget spawnBudget,
            @Nullable ResourceLocation map,
            @Nullable Integer areaId,
            long reclaimNanos) {
        this.map = map;
        this.areaId = areaId;
        this.pages = new PageJobs(
                space, core != null ? core.queries().config().rules().pageK() : MatchRules.DEFAULTS.pageK());
        this.id = id;
        this.space = space;
        this.source = source;
        this.faultPolicy = faultPolicy;
        this.persistent = persistent;
        this.core = core;
        this.data = data;
        this.spawnBudget = spawnBudget;
        this.bodies = new BodyRegistry(id, space);
        this.log = new MatchLog(LoggerFactory.getLogger(MatchRuntime.class), id);
        this.roster = data != null ? data.roster() : new MatchRoster(System::nanoTime, reclaimNanos);
        this.agents = new AgentTracker(space);
    }

    /** Who sits in the match; a saved match's is its blob's. */
    public MatchRoster roster() {
        return roster;
    }

    /** The match's terrain pages: dirtied by block changes, captured, built and delivered as inputs. */
    public PageJobs pages() {
        return pages;
    }

    /** The match's follow tickets (CORE-09), made when it first wants a page; open-world matches only. */
    public FollowTickets followTickets(ServerLevel level) {
        FollowTickets tickets = follow;
        if (tickets == null) {
            tickets = new FollowTickets(level, space, pages);
            follow = tickets;
        }
        return tickets;
    }

    /** The match's follow tickets, or null while it has made none. */
    public @Nullable FollowTickets existingFollowTickets() {
        return follow;
    }

    /** Releases the match's follow tickets (it paused, ended or was disposed). */
    public void releaseFollowTickets() {
        FollowTickets tickets = follow;
        if (tickets != null) {
            tickets.release();
        }
    }

    /** The open-world area id this match runs on, or null for arena/region matches. */
    public @Nullable Integer areaId() {
        return areaId;
    }

    /** Per-chunk world-claims index used by {@link WorldReconciler#reconcileChunk}. */
    public WorldReconciler.ClaimIndex claimIndex() {
        return claimIndex;
    }

    /** The map package the match was made on, or null. */
    public @Nullable ResourceLocation map() {
        return map;
    }

    /** The import that prepares the match, until it is done; null for a match without a map or once it is RUNNING. */
    public @Nullable MapImporter importer() {
        return importer;
    }

    void importWith(MapImporter importer, InitialTerrain terrain) {
        this.importer = importer;
        this.initialTerrain = terrain;
    }

    InitialTerrain finishImport() {
        InitialTerrain terrain = Objects.requireNonNull(initialTerrain);
        clearImport();
        return terrain;
    }

    void clearImport() {
        importer = null;
        initialTerrain = null;
    }

    /** The terrain hash the finished import read back, or null before (or without a map). */
    public @Nullable String importedHash() {
        return importedHash;
    }

    /** The time sending this match's world and unit fx has taken since it was made (PERF-06.4). */
    public long fxNanos() {
        return fxNanos;
    }

    public void fxTook(long nanos) {
        fxNanos += nanos;
    }

    /** How long the import took, or -1. */
    public long importMillis() {
        return importMillis;
    }

    void imported(@Nullable String hash, long millis) {
        this.importedHash = hash;
        this.importMillis = millis;
    }

    public MatchId id() {
        return id;
    }

    public MatchSpace space() {
        return space;
    }

    public MatchLifecycle lifecycle() {
        return lifecycle;
    }

    public MatchSource source() {
        return source;
    }

    /** Null only for a FAULTED match that never restored. */
    public @Nullable MatchCore core() {
        return core;
    }

    public BodyRegistry bodies() {
        return bodies;
    }

    public FaultPolicy faultPolicy() {
        return faultPolicy;
    }

    public boolean persistent() {
        return persistent;
    }

    /** A saved match's blob; null for a match that is never saved. */
    public @Nullable MatchData data() {
        return data;
    }

    public @Nullable String faultMessage() {
        return faultMessage;
    }

    /** The adapter's log for this match: every line starts with {@code [m<id> t<tick>]}. */
    public MatchLog log() {
        return log;
    }

    /** The core's last completed tick, or -1 without a core. */
    public long tick() {
        return core == null ? -1 : core.queries().tick();
    }

    /**
     * Trusted lobby setup for a fresh, unseated runtime. The tick driver journals and installs it before the first
     * tick's commands; no connection may be admitted while it is queued. Production preparation brackets setup and
     * admission in a durable launch transaction; an interrupted saved launch fails closed. This transient queue
     * itself is not a restorable lobby.
     */
    public void initializeDiplomacy(DiplomacySetup setup) {
        MatchCore c = requireCore();
        if ((lifecycle != MatchLifecycle.RUNNING && lifecycle != MatchLifecycle.PREPARING)
                || c.queries().tick() != 0
                || diplomacySetup != null
                || c.queries().diplomacy().teamsLocked()
                || !roster.isEmpty()
                || !inbox.isEmpty()) {
            throw new IllegalStateException("authority can only initialize a fresh, unseated runtime once");
        }
        if (setup.snapshot().teams().size() != c.queries().config().factions()) {
            throw new IllegalArgumentException("authority faction count differs from match config");
        }
        diplomacySetup = setup;
    }

    /** Atomically queue validated public appearance with the existing fresh-runtime authority transaction. */
    public void initializeDiplomacy(DiplomacySetup setup, PresentationSetup presentation) {
        if (presentation.presentation().styles().size()
                != requireCore().queries().config().factions())
            throw new IllegalArgumentException("presentation faction count differs from match config");
        initializeDiplomacy(setup);
        presentationSetup = presentation;
    }

    boolean initializingDiplomacy() {
        return diplomacySetup != null;
    }

    /**
     * Queues a command for the next step, received this tick with this match's next sequence number; returns that
     * number. RUNNING/PAUSED matches take commands; a fresh importing lobby also takes trusted admin initialization.
     */
    public int submit(PlayerSlot issuer, Command command) {
        boolean initializing = lifecycle == MatchLifecycle.PREPARING && issuer.isAdmin() && diplomacySetup != null;
        if (lifecycle != MatchLifecycle.RUNNING && lifecycle != MatchLifecycle.PAUSED && !initializing) {
            throw new MatchRefusedException("match " + id + " is " + lifecycle + " and takes no commands");
        }
        requireCommandCapacity();
        int seq = nextClientSeq++;
        inbox.add(new CommandEnvelope(issuer, seq, requireCore().queries().tick(), command));
        return seq;
    }

    /** What the reconciler did when this match was restored (MATCH-04); none for a match made fresh. */
    public dev.strategos.mod.server.world.WorldReconciler.@org.jspecify.annotations.Nullable Result reconciled() {
        return reconciled;
    }

    public void reconciled(dev.strategos.mod.server.world.WorldReconciler.Result result) {
        this.reconciled = result;
    }

    /** Queue damage for the next step, or refuse it if a paused match has no capacity or a match has finished. */
    public boolean damage(ExternalDamage hit) {
        if (lifecycle == MatchLifecycle.ENDED
                || lifecycle == MatchLifecycle.FAULTED
                || lifecycle == MatchLifecycle.DISPOSED
                || (lifecycle == MatchLifecycle.PAUSED && damage.size() >= PAUSED_INPUT_LIMIT)) return false;
        return damage.add(hit);
    }

    /** Whether a complete batch fits alongside already admitted commands. */
    public boolean canQueueCommands(int count) {
        return lifecycle != MatchLifecycle.PAUSED || count <= PAUSED_INPUT_LIMIT - inbox.size();
    }

    private void requireCommandCapacity() {
        if (!canQueueCommands(1)) throw new MatchRefusedException("the paused command queue is full");
    }

    /**
     * A player's command, numbered {@code clientSeq} by its client, for the next step; {@code reply} gets its result.
     * Only a RUNNING or PAUSED match takes commands.
     */
    public void submit(PlayerSlot issuer, Command command, int clientSeq, Consumer<CommandResult> reply) {
        if (lifecycle != MatchLifecycle.RUNNING && lifecycle != MatchLifecycle.PAUSED) {
            throw new MatchRefusedException("match " + id + " is " + lifecycle + " and takes no commands");
        }
        requireCommandCapacity();
        CommandEnvelope submission =
                new CommandEnvelope(issuer, clientSeq, requireCore().queries().tick(), command);
        inbox.add(submission);
        replies.register(submission, reply);
    }

    /** As {@link #submit(PlayerSlot, Command)}, and {@code reply} gets the command's result after its step. */
    public int submit(PlayerSlot issuer, Command command, Consumer<CommandResult> reply) {
        int seq = submit(issuer, command);
        replies.register(inbox.getLast(), reply);
        return seq;
    }

    /** The reply registered for a result, removed; null when the command had none. */
    public @Nullable Consumer<CommandResult> takeReply(CommandResult result) {
        return replies.take(result);
    }

    /** Tests and debug tools: every step's outputs, after they were applied. */
    public void addListener(Consumer<TickOutputs> listener) {
        listeners.add(listener);
    }

    /** A reload's new template set, which the next step swaps in (DATA-03); a later one replaces it. */
    public void queueSwap(ContentSwap swap) {
        this.swap = swap;
    }

    boolean needsStartupStep(MapPopulation population) {
        return initializingDiplomacy()
                || !inbox.isEmpty()
                || !population.nodes().isEmpty()
                || !population.treasures().isEmpty()
                || !population.relics().isEmpty()
                || relicsWanted();
    }

    /**
     * Whether the match's victory rules, or the startup victory change a scenario queued, include relics, which its
     * start places (MATCH-10).
     */
    private boolean relicsWanted() {
        MatchCore c = core;
        if (c == null) {
            return false;
        }
        if (c.queries().config().rules().play().victory().hasRelics()) {
            return true;
        }
        for (CommandEnvelope e : inbox) {
            if (e.command() instanceof RuleChange change && change.key().equals("victory") && wantsRelics(change)) {
                return true;
            }
        }
        return false;
    }

    private static boolean wantsRelics(RuleChange change) {
        try {
            return Victory.of(change.value()).hasRelics();
        } catch (IllegalArgumentException e) {
            return false; // refused by the rule itself
        }
    }

    boolean hasPendingStartup() {
        return !pendingStartup.isEmpty();
    }

    /** Validate all deposits against the captured terrain before queuing any startup command. */
    void beginStartup(ServerLevel level, MapPopulation population) {
        MatchCore c = requireCore();
        if (c.queries().tick() != 0 || hasPendingStartup()) {
            throw new IllegalStateException("match " + id + " already started");
        }
        List<TerrainPage> terrain = pages.due(1);
        var bounds = c.queries().config().bounds();
        TemplateSet templates = c.queries().templates();
        Map<PageCoord, TerrainPage> captured = new HashMap<>();
        Map<PageCoord, VoxelSlice> slices = new HashMap<>();
        if (!population.nodes().isEmpty()) {
            for (TerrainPage page : terrain) {
                captured.put(page.coord(), page);
            }
        }
        List<CommandEnvelope> populationCommands = new ArrayList<>(
                population.nodes().size() + population.treasures().size());
        for (MapObject node : population.nodes()) {
            UnitTemplate template = Objects.requireNonNull(templates.byId(node.template()));
            Blueprint blueprint = Objects.requireNonNull(templates.blueprint(template.netIndex()));
            Footprint probe = Footprint.of(blueprint, 0, 0, 0);
            int x = node.x() - probe.spanX() / 2;
            int z = node.z() - probe.spanZ() / 2;
            Footprint at = Footprint.of(blueprint, x, z, 0);
            if (x < 0 || z < 0 || x + at.spanX() > bounds.sizeX() || z + at.spanZ() > bounds.sizeZ()) {
                throw new IllegalStateException("map deposit footprint is outside the match: " + node);
            }
            for (int cell : at.columns(blueprint)) {
                int xx = cell >>> 16;
                int zz = cell & 0xFFFF;
                PageCoord page = PageCoord.of(xx, zz);
                VoxelSlice slice = slices.computeIfAbsent(
                        page,
                        key -> VoxelSlice.decode(
                                Objects.requireNonNull(captured.get(key)).slice()));
                if (!supportsDeposit(slice, xx & 15, node.y(), zz & 15, blueprint.sizeY())) {
                    throw new IllegalStateException("map deposit has no exact support at declared height: " + node);
                }
            }
            populationCommands.add(
                    new CommandEnvelope(PlayerSlot.ADMIN, nextClientSeq++, 0, new SpawnDeposit(node.template(), x, z)));
        }
        for (MapObject treasure : population.treasures()) {
            populationCommands.add(new CommandEnvelope(
                    PlayerSlot.ADMIN,
                    nextClientSeq++,
                    0,
                    new SpawnTreasure(treasure.template(), treasure.x(), bounds.minY() + treasure.y(), treasure.z())));
        }
        if (relicsWanted()) { // the map's own relics, else as many as the rules say, where the seed puts them
            List<SpawnRelics.Cell> cells = new ArrayList<>();
            for (MapObject relic : population.relics()) {
                cells.add(new SpawnRelics.Cell(relic.x(), relic.z()));
            }
            int seeded = cells.isEmpty()
                    ? c.queries().config().rules().play().victoryRules().relicCount()
                    : 0;
            populationCommands.add(
                    new CommandEnvelope(PlayerSlot.ADMIN, nextClientSeq++, 0, new SpawnRelics(cells, seeded)));
        }
        List<CommandEnvelope> setupCommands = List.copyOf(inbox);
        inbox.clear();
        inbox.addAll(populationCommands);
        inbox.addAll(setupCommands);
        pendingStartup.addAll(inbox);
        List<InputEvent> events = new ArrayList<>(terrain.size() + inbox.size() + 2);
        DiplomacySetup setup = diplomacySetup;
        if (setup != null) {
            events.add(setup);
            PresentationSetup presentation = presentationSetup;
            if (presentation != null) {
                events.add(presentation);
            }
            diplomacySetup = null;
            presentationSetup = null;
        }
        events.addAll(terrain);
        events.addAll(inbox);
        inbox.clear();
        stepStartup(level, new TickInputs(1, events));
    }

    private static boolean supportsDeposit(VoxelSlice slice, int x, int y, int z, int height) {
        if (y <= 0 || y + height > slice.height()) {
            return false;
        }
        short floor = slice.get(x, y - 1, z);
        if (BlockClass.top(floor) != 16
                || !BlockClass.is(floor, BlockClass.STANDABLE)
                || BlockClass.is(floor, BlockClass.HAZARD | BlockClass.WATER | BlockClass.LAVA)) {
            return false;
        }
        for (int above = y; above < slice.height(); above++) {
            if (slice.get(x, above, z) != BlockClass.AIR) {
                return false;
            }
        }
        return true;
    }

    /** Only the core's FIFO drains, at its normal per-tick command budget. */
    void continueStartup(ServerLevel level) {
        MatchCore c = requireCore();
        long next = c.queries().tick() + 1;
        JobDelivery delivery = delivery(c, next);
        List<InputEvent> events = delivery == null ? List.of() : List.of(delivery);
        stepStartup(level, new TickInputs(next, events));
    }

    private void stepStartup(ServerLevel level, TickInputs inputs) {
        MatchCore c = requireCore();
        TickOutputs out = c.step(inputs);
        for (OutputEvent event : out.events()) {
            if (event instanceof CommandResult result) {
                CommandEnvelope source = result.source();
                if (source != null && pendingStartup.remove(source) && result.outcome() != CommandOutcome.ACCEPTED) {
                    throw new IllegalStateException("match startup command " + result.kind() + " refused: "
                            + result.outcome() + " (" + result.firstReason() + ")");
                }
            }
        }
        long start = System.nanoTime();
        OutputAppliers.apply(this, level, out);
        bodies.materialise(level, c.queries(), spawnBudget);
        if (data != null) {
            data.setDirty();
        }
        c.timers().recordAdapter(System.nanoTime() - start);
        for (Consumer<TickOutputs> listener : listeners) {
            listener.accept(out);
        }
    }

    /** The tick driver's step: the inbox becomes the next tick's inputs; outputs and bodies are applied after it. */
    public void tick(ServerLevel level) {
        MatchCore c = requireCore();
        if (swap != null) {
            String problem = c.queries().templateSwapProblem(swap.set());
            if (problem != null) {
                // Publication and INGEST are separate boundaries. The fault barrier must stop this
                // match if a newly introduced reference invalidated the server's earlier check.
                throw new IllegalStateException("published template swap cannot be applied: " + problem);
            }
        }
        expireDisconnected(StrategosServer.get().settings().reconnect());
        long next = c.queries().tick() + 1;
        AgentUpdate agents = this.agents.track(level, roster.members());
        ContentSwap swap = this.swap;
        this.swap = null;
        TickInputs inputs = InputCollector.collect(
                next, inbox, pages.due(next), agents, leaders(level), damage, delivery(c, next), swap);
        if (!expiryInputs.isEmpty()) {
            var events = new ArrayList<InputEvent>(inputs.events());
            events.addAll(expiryInputs);
            expiryInputs.clear();
            inputs = new TickInputs(next, events);
        }
        DiplomacySetup setup = diplomacySetup;
        if (setup != null) {
            List<InputEvent> events = new ArrayList<>(inputs.events().size() + 2);
            events.add(setup);
            if (presentationSetup != null) events.add(presentationSetup);
            events.addAll(inputs.events());
            inputs = new TickInputs(next, events);
            diplomacySetup = null;
            presentationSetup = null;
        }
        TickOutputs out = c.step(inputs);
        for (OutputEvent event : out.events()) {
            if ((event instanceof WorldEffect w && !w.propertiesOnly()) || event instanceof BuildingDestroyed) {
                claimIndex.invalidate();
                break;
            }
        }
        MatchData blob = data;
        if (blob != null) {
            for (FactionSlot faction : expiryIssued)
                if (!blob.expiryResolved(faction)
                        && (c.queries().factionDefeated(faction) || c.queries().computerControlled(faction)))
                    blob.recordExpiry(faction);
        }
        long start = System.nanoTime();
        OutputAppliers.apply(this, level, out);
        if (next % GateDoorBlocks.EVERY == 0) {
            doors.apply(
                    level,
                    space,
                    id,
                    c.queries().gateDoors(),
                    StrategosServer.get().writer()); // BLD-13
        }
        bodies.materialise(level, c.queries(), spawnBudget);
        if (data != null) {
            data.setDirty(); // a flag only: autosave and the stop encode the snapshot at a tick boundary
        }
        c.timers().recordAdapter(System.nanoTime() - start);
        if (!styleLogged && next >= STYLE_LOGGED_AT) {
            styleLogged = true; // every computer has thought by now, so each has drawn its personality and opening
            for (int faction = 0; faction < c.queries().factionLooks().size(); faction++) {
                FactionSlot slot = new FactionSlot(faction);
                if (c.queries().computerControlled(slot)) {
                    ComputerStyle style = c.queries().computerStyle(slot);
                    log.info(
                            next,
                            "computer seat {} plays personality '{}' with opening '{}'",
                            faction,
                            style.personality(),
                            style.opening());
                }
            }
        }
        for (Consumer<TickOutputs> listener : listeners) {
            listener.accept(out);
        }
    }

    /** Resolve elapsed primary reservations only at a real simulation boundary, never while paused. */
    public void expireDisconnected(ReconnectSettings settings) {
        if (lifecycle != MatchLifecycle.RUNNING) return;
        MatchCore c = requireCore();
        var members = new ArrayList<FactionExpiryPlan.Member>();
        for (UUID player : roster.members()) {
            PlayerSlot slot = roster.slotOf(player);
            if (slot == null) continue;
            members.add(new FactionExpiryPlan.Member(
                    c.queries().diplomacy().factionOf(slot).orElse(null),
                    roster.isConnected(player),
                    roster.remainingNanos(player)));
        }
        for (FactionSlot faction : FactionExpiryPlan.due(members)) {
            if (data != null && data.expiryResolved(faction)) continue;
            if (c.queries().factionDefeated(faction) || c.queries().computerControlled(faction)) {
                if (data != null) data.recordExpiry(faction);
                continue;
            }
            if (!expiryIssued.add(faction)) continue;
            if (settings.policy() == ReconnectSettings.Policy.AI_TAKEOVER) {
                String script = Objects.requireNonNull(
                        Scenarios.script(StrategosServer.get().server(), "battle"),
                        "reconnect takeover requires the shipped battle strategy");
                submit(PlayerSlot.ADMIN, new SetAi(faction, "battle", script), result -> {
                    if (result.outcome() != CommandOutcome.ACCEPTED)
                        throw new IllegalStateException("reconnect takeover refused for faction " + faction.value());
                });
            } else if (c.queries().config().rules().play().victory().equals(Victory.NONE)) {
                expiryInputs.add(new FactionExpiry(faction));
            } else {
                submit(PlayerSlot.ADMIN, new Resign(faction));
            }
        }
    }

    /**
     * Where the match's seated players stand who stepped down into first person (CAM-07): their followers keep places
     * behind them. A commander in the RTS view, or away, leads no one this tick.
     */
    private List<LeaderUpdate> leaders(ServerLevel level) {
        List<LeaderUpdate> leaders = new ArrayList<>(0);
        for (UUID member : roster.members()) {
            PlayerSlot slot = roster.slotOf(member);
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(member);
            if (slot == null
                    || slot.isAdmin()
                    || slot.value() >= LeaderUpdate.SLOTS
                    || player == null
                    || !player.level().dimension().equals(level.dimension())
                    || !StrategosServer.get().commanders().observes(player)) {
                continue;
            }
            leaders.add(new LeaderUpdate(
                    slot.value(),
                    (float) space.localX(player.getX()),
                    (float) space.localZ(player.getZ()),
                    player.getYRot()));
        }
        return leaders;
    }

    /**
     * In {@code ADAPTIVE}, the path jobs finished now and due by tick {@code next}, which that tick applies: the timing
     * is decided here, once, and journaled (PATH-16); null in {@code STRICT} or when none has finished.
     */
    private static @Nullable JobDelivery delivery(MatchCore c, long next) {
        if (c.queries().config().rules().delivery() != DeliveryMode.ADAPTIVE) {
            return null;
        }
        int[] finished = c.queries().finishedPathJobs(next);
        return finished.length == 0 ? null : new JobDelivery(finished);
    }

    /** The tick driver's work for a PAUSED match: its units get their bodies, nothing moves. */
    public void materialiseOnly(ServerLevel level) {
        bodies.materialise(level, requireCore().queries(), spawnBudget);
    }

    /** The match registry's lifecycle step. */
    void transition(MatchLifecycle next) {
        lifecycle = lifecycle.transition(next);
        onLifecycleChange.run();
    }

    /** The registry's hook: a saved match's record follows its lifecycle. */
    void onLifecycleChange(Runnable hook) {
        this.onLifecycleChange = hook;
    }

    /** The fault barrier's record of the first fault: where and what, and the match is FAULTED where it can be. */
    public void fault(Throwable t, String where) {
        if (faultMessage != null) {
            return;
        }
        faultMessage = where + ": " + t;
        if (lifecycle.canTransitionTo(MatchLifecycle.FAULTED)) {
            lifecycle = MatchLifecycle.FAULTED;
        }
        releaseFollowTickets(); // a faulted match steps no more
        onLifecycleChange.run();
    }

    /** A match restored FAULTED: why, as the record or the quarantine says. */
    void restoredFaulted(String reason) {
        faultMessage = reason;
        lifecycle = lifecycle.transition(MatchLifecycle.FAULTED);
    }

    private MatchCore requireCore() {
        MatchCore c = core;
        if (c == null) {
            throw new IllegalStateException("match " + id + " has no core");
        }
        return c;
    }
}
