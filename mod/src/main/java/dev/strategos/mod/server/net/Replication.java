package dev.strategos.mod.server.net;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.protocol.BuildingMemoryState;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.DepositState;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.protocol.MatchPresentation;
import dev.strategos.core.protocol.PlayerAuthority;
import dev.strategos.core.protocol.RelicState;
import dev.strategos.core.protocol.ScenarioObjectivesView;
import dev.strategos.core.protocol.UiQuery;
import dev.strategos.core.protocol.UnitDetail;
import dev.strategos.core.protocol.UnitHud;
import dev.strategos.core.protocol.VisionDelta;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.TerritoryGrid;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.diplomacy.DiplomacyView;
import dev.strategos.core.sim.replicate.HudMemory;
import dev.strategos.core.sim.replicate.ReplicationService;
import dev.strategos.core.sim.replicate.Visibility;
import dev.strategos.core.sim.vision.SharedSight;
import dev.strategos.core.sim.vision.VisionDeltaTracker;
import dev.strategos.core.sim.vision.VisionGrid;
import dev.strategos.core.sim.vision.VisionSystem;
import dev.strategos.mod.server.match.MatchRegistry;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.net.payload.BuildingMemoryStatePayload;
import dev.strategos.mod.server.net.payload.BuildingStatePayload;
import dev.strategos.mod.server.net.payload.DepositStatePayload;
import dev.strategos.mod.server.net.payload.FactionStatePayload;
import dev.strategos.mod.server.net.payload.MatchPresentationPayload;
import dev.strategos.mod.server.net.payload.PlayerAuthorityPayload;
import dev.strategos.mod.server.net.payload.RelicStatePayload;
import dev.strategos.mod.server.net.payload.ScenarioObjectivesPayload;
import dev.strategos.mod.server.net.payload.TerritoryPayload;
import dev.strategos.mod.server.net.payload.UnitDetailPayload;
import dev.strategos.mod.server.net.payload.UnitHudPayload;
import dev.strategos.mod.server.net.payload.UnitSummaryPayload;
import dev.strategos.mod.server.net.payload.VisionDeltaPayload;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

/**
 * Replication's sender (NET-08, 04 §12.4), after the matches stepped and before the gateway's flush. Tier 2: every
 * {@value #SUMMARY_EVERY} server ticks each running match's factions that have seated players get their summary frame,
 * own units and the enemies {@link #visibility} lets them see. Tier 3: every {@value #HUD_EVERY} ticks each seated
 * player gets the hit points that changed of the units it sees, and every {@value #DETAIL_EVERY} the details of its
 * {@code ui_query} when they changed, own units only; a query comes at most {@value #QUERIES_PER_SECOND} a second.
 * Server thread only.
 */
public final class Replication {
    /** Ticks between two summary frames: 2 Hz. */
    public static final int SUMMARY_EVERY = 10;
    /** 5 Hz. */
    public static final int HUD_EVERY = 4;
    /** 10 Hz. */
    public static final int DETAIL_EVERY = 2;
    /** {@code faction_state} is looked at every 5 ticks and sent to a player when it changed: four a second at most. */
    public static final int FACTION_EVERY = 5;

    public static final int QUERIES_PER_SECOND = 4;

    /** A player's detail subscription: the handles it asked for, what it was last sent, and its recent queries. */
    private static final class Subscription {
        List<Integer> handles = List.of();

        @Nullable UnitDetail sent;

        final ArrayDeque<Long> recent = new ArrayDeque<>();
    }

    private final Map<UUID, RecipientContext> contexts = new HashMap<>();
    private final Map<UUID, HudMemory> huds = new HashMap<>();
    private final Map<UUID, Subscription> subscriptions = new HashMap<>();
    private long queriesRefused;
    private long replicationTick;
    private final Map<UUID, ScenarioObjectivesView> objectives = new HashMap<>();

    private final MinecraftServer server;
    private final Supplier<MatchRegistry> matches;
    private final NetGateway net;
    private final PlayerNameTeams nameTeams;
    private final Map<UUID, MatchPresentation> presentations = new HashMap<>();
    private final Map<MatchId, Visibility> visibility = new HashMap<>();
    private final Map<Long, VisionDeltaTracker> visionTrackers = new HashMap<>();
    private final TerritoryFeed territoryFeed = new TerritoryFeed();

    private final Map<UUID, Map<Integer, FactionState>> factions = new HashMap<>();
    private final Map<UUID, BuildingState> buildings = new HashMap<>();
    private final Map<UUID, BuildingMemoryState> buildingMemories = new HashMap<>();
    private final Map<UUID, DepositState> deposits = new HashMap<>();
    private final Map<UUID, RelicState> relics = new HashMap<>();

    private record AuthorityMemory(DiplomacyView source, PlayerAuthority frame) {}

    private final Map<UUID, AuthorityMemory> authorities = new HashMap<>();

    public Replication(MinecraftServer server, Supplier<MatchRegistry> matches, NetGateway net) {
        this.server = server;
        this.matches = matches;
        this.net = net;
        this.nameTeams = new PlayerNameTeams(server, net);
    }

    /** A test's own rule for match {@code match}; without one, the faction's {@code VisibilityIndex}. */
    public void visibility(MatchId match, Visibility rule) {
        visibility.put(match, rule);
    }

    /**
     * Default: each faction's {@code VisibilityIndex} (FOW-07 / UI-16). A test override wins. MATCH-07's revealed map
     * returns {@link Visibility#ALL} for every participant.
     */
    private Visibility visibility(MatchRuntime rt) {
        Visibility override = visibility.get(rt.id());
        if (override != null) {
            return override;
        }
        MatchCore core = rt.core();
        if (core != null && core.queries().config().rules().play().revealMap()) {
            return Visibility.ALL;
        }
        VisionSystem vision = core == null ? null : core.vision();
        if (vision == null) {
            return (viewer, unit) -> false;
        }
        return (viewer, unit) -> vision.visibility(viewer.value()).isVisible(unit.handle());
    }

    /** A seated player's {@code ui_query}: it replaces the last; one past the rate is refused. */
    public void query(ServerPlayer player, MatchRegistry.Seat seat, UiQuery query, long tick) {
        MatchRegistry registry = matches.get();
        MatchRegistry.Seat current = registry.seatOf(player.getUUID());
        ServerPlayer online = server.getPlayerList().getPlayer(player.getUUID());
        RecipientContext origin = RecipientContext.capture(player, registry);
        if (!seat.hasPerspective()
                || current == null
                || current.match() != seat.match()
                || !current.slot().equals(seat.slot())
                || !current.observerScope().equals(seat.observerScope())
                || online == null
                || !origin.current(online, registry)) {
            net.rejected(player, IngressReason.UI_QUERY_UNAVAILABLE);
            return;
        }
        refreshRecipient(player, registry);
        Subscription sub = subscriptions.computeIfAbsent(player.getUUID(), k -> new Subscription());
        while (!sub.recent.isEmpty() && tick - sub.recent.peekFirst() >= 20) {
            sub.recent.removeFirst();
        }
        if (sub.recent.size() >= QUERIES_PER_SECOND) {
            queriesRefused++;
            net.rejected(player, IngressReason.UI_QUERY_RATE);
            return;
        }
        sub.recent.addLast(tick);
        sub.handles = query.handles();
        sub.sent = null; // the next detail goes out whatever it holds
    }

    /** Queries refused for their rate, for tests. */
    public long queriesRefused() {
        return queriesRefused;
    }

    /** Forgets a player that left: its hud memory and subscription. */
    public void forget(UUID player) {
        contexts.remove(player);
        huds.remove(player);
        authorities.remove(player);
        objectives.remove(player);
        presentations.remove(player);
        nameTeams.forget(player);
        subscriptions.remove(player);
        factions.remove(player);
        buildings.remove(player);
        buildingMemories.remove(player);
        deposits.remove(player);
        relics.remove(player);
        territoryFeed.forget(player);
    }

    /** Reset every recipient-specific memory before producing from a new connection, seat or full view. */
    private void refreshRecipients() {
        MatchRegistry registry = matches.get();
        var live = new HashSet<UUID>();
        for (MatchRuntime rt : registry.all()) {
            for (UUID member : rt.roster().members()) {
                ServerPlayer player = server.getPlayerList().getPlayer(member);
                MatchRegistry.Seat seat = registry.seatOf(member);
                if (player == null
                        || seat == null
                        || seat.match() != rt
                        || rt.roster().generationOf(member) == 0) continue;
                live.add(member);
                refreshRecipient(player, registry);
            }
        }
        for (UUID member : List.copyOf(contexts.keySet())) {
            if (!live.contains(member)) forget(member);
        }
    }

    private void refreshRecipient(ServerPlayer player, MatchRegistry registry) {
        UUID member = player.getUUID();
        RecipientContext before = contexts.get(member);
        if (before != null && before.current(player, registry)) return;
        replaceRecipient(member, RecipientContext.capture(player, registry));
    }

    void replaceRecipient(UUID member, RecipientContext fresh) {
        forget(member);
        contexts.put(member, fresh);
        MatchRegistry.Seat seat = fresh.seat();
        if (seat != null && fresh.generation() != 0 && seat.hasPerspective()) {
            // A new recipient needs a full bitmap, including when sharing a perspective with an existing
            // viewer.
            visionTrackers.remove(visionKey(seat.match().id(), perspective(seat)));
        }
    }

    /** A pause freezes simulation, not a member's initial/recipient snapshot delivery. */
    private static boolean publishesSnapshots(MatchRuntime rt) {
        MatchLifecycle lifecycle = rt.lifecycle();
        return lifecycle == MatchLifecycle.RUNNING || lifecycle == MatchLifecycle.PAUSED;
    }

    public void tick() {
        refreshRecipients();
        sendAuthorities();
        sendPresentations();
        replicationTick++;
        sendObjectives();
        int now = server.getTickCount();
        sendTerritory();
        if (now % HUD_EVERY == 0) {
            sendHuds();
        }
        if (now % DETAIL_EVERY == 0) {
            sendDetails();
        }
        if (now % FACTION_EVERY == 0) {
            sendFactions();
        }
        if (now % SUMMARY_EVERY == 0) {
            sendBuildings();
            sendDeposits();
            sendRelics();
        }
        if (now % SUMMARY_EVERY != 0) {
            return;
        }
        territoryFeed.retain(this::inRunningMatch);
        visibility.keySet().removeIf(id -> matches.get().get(id) == null);
        visionTrackers.keySet().removeIf(key -> matches.get().get(new MatchId((int) (key >> 8))) == null);
        for (MatchRuntime rt : matches.get().all()) {
            MatchCore core = rt.core();
            if (core == null || !publishesSnapshots(rt)) {
                continue;
            }
            Map<Integer, List<ServerPlayer>> viewers = new HashMap<>();
            for (UUID member : rt.roster().members()) {
                RecipientContext context = contexts.get(member);
                MatchRegistry.Seat seat = context == null ? null : context.seat();
                if (context == null || seat == null || seat.match() != rt || !seat.hasPerspective()) continue;
                viewers.computeIfAbsent(perspective(seat), key -> new ArrayList<>())
                        .add(context.player());
            }
            for (var group : viewers.entrySet()) {
                int f = group.getKey();
                FactionSlot faction = f < 0 ? null : new FactionSlot(f);
                net.offerSummary(
                        rt,
                        faction,
                        () -> new UnitSummaryPayload(ReplicationService.summary(
                                core.queries(), rt.id().value(), faction, visibility(rt))));
                VisionDelta delta = visionDelta(rt, core, f);
                if (delta != null) {
                    var frame = new VisionDeltaPayload(delta);
                    for (ServerPlayer player : group.getValue()) net.send(new Audience.Player(player), frame);
                }
            }
        }
    }

    private static int perspective(MatchRegistry.Seat seat) {
        return seat.viewingFaction().map(FactionSlot::value).orElse(-1);
    }

    private static long visionKey(MatchId match, int perspective) {
        return ((long) match.value() << 8) | (perspective & 0xff);
    }

    private @Nullable VisionDelta visionDelta(MatchRuntime match, MatchCore core, int perspective) {
        VisionSystem vision = core.vision();
        if (vision == null) return null;
        int matchId = match.id().value();
        long tick = core.queries().tick();
        long key = visionKey(match.id(), perspective);
        VisionGrid grid = vision.grid(Math.max(0, perspective));
        if (perspective < 0 && visionTrackers.containsKey(key)) return null;
        VisionDeltaTracker tracker =
                visionTrackers.computeIfAbsent(key, ignored -> new VisionDeltaTracker(grid.cellsX(), grid.cellsZ()));
        if (perspective >= 0) return tracker.delta(matchId, tick, grid);

        int[] cells = IntStream.range(0, grid.cellsX() * grid.cellsZ()).toArray();
        return new VisionDelta(matchId, tick, grid.cellsX(), grid.cellsZ(), true, cells, cells);
    }

    private boolean inRunningMatch(UUID player) {
        MatchRegistry.Seat seat = matches.get().seatOf(player);
        return seat != null
                && seat.match().lifecycle() == MatchLifecycle.RUNNING
                && server.getPlayerList().getPlayer(player) != null;
    }

    /**
     * The territory (TERR-01, FOW-05): each online member of a running match gets the next part of its fog-scoped
     * territory grid, one a tick. Unexplored enemy tiles are masked to neutral under fog so unscouted bases do not
     * leak through the territory channel.
     */
    private void sendTerritory() {
        boolean recheck = server.getTickCount() % SUMMARY_EVERY == 0;
        for (MatchRuntime rt : matches.get().all()) {
            MatchCore core = rt.core();
            if (core == null || rt.lifecycle() != MatchLifecycle.RUNNING) {
                continue;
            }
            TerritoryGrid grid = core.territory();
            if (grid == null) {
                continue;
            }
            long version = core.territoryVersion();
            long tick = core.queries().tick();
            for (UUID player : rt.roster().members()) {
                MatchRegistry.Seat seat = matches.get().seatOf(player);
                ServerPlayer online = server.getPlayerList().getPlayer(player);
                if (seat == null || seat.match() != rt || !seat.hasPerspective() || online == null) {
                    continue;
                }
                territoryFeed.offer(
                        player, rt.id().value(), tick, version, () -> fogTerritory(core, viewer(seat), grid), recheck);
                var part = territoryFeed.poll(player);
                if (part != null) {
                    net.send(new Audience.Player(online), new TerritoryPayload(part));
                }
            }
        }
    }

    /** Masks unexplored enemy territory tiles to neutral under fog; observers, own/allied and explored tiles pass. */
    static TerritoryGrid fogTerritory(MatchCore core, @Nullable FactionSlot viewer, TerritoryGrid raw) {
        var queries = core.queries();
        if (viewer == null || queries.config().rules().play().revealMap()) return raw;
        if (queries.config().rules().play().explored()) return raw;
        VisionSystem vision = core.vision();
        if (vision == null) return raw;
        VisionGrid grid = vision.grid(viewer.value());
        var diplomacy = queries.diplomacy();
        int alliedMask = 1 << viewer.value();
        if (diplomacy.teamPlay()) {
            for (int f = 0; f < diplomacy.factions(); f++) {
                if (diplomacy.allied(viewer, new FactionSlot(f)) && SharedSight.shares(queries, viewer.value(), f)) {
                    alliedMask |= 1 << f;
                }
            }
        }
        int tilesX = raw.tilesX();
        int tilesZ = raw.tilesZ();
        TerritoryGrid out = new TerritoryGrid(tilesX, tilesZ);
        for (int tz = 0; tz < tilesZ; tz++) {
            for (int tx = 0; tx < tilesX; tx++) {
                int idx = tz * tilesX + tx;
                int owner = raw.owner(tx, tz);
                if (owner < 0) {
                    out.set(idx, TerritoryGrid.NEUTRAL);
                } else if ((owner <= FactionSlot.MAX && (alliedMask & (1 << owner)) != 0)
                        || tileExplored(grid, tx, tz)) {
                    out.set(idx, raw.value(idx));
                } else {
                    out.set(idx, TerritoryGrid.NEUTRAL);
                }
            }
        }
        return out;
    }

    private static boolean tileExplored(VisionGrid grid, int tx, int tz) {
        int baseX = tx * 2;
        int baseZ = tz * 2;
        for (int dz = 0; dz < 2; dz++) {
            for (int dx = 0; dx < 2; dx++) {
                if (grid.isExplored(baseX + dx, baseZ + dz)) return true;
            }
        }
        return false;
    }

    private void sendObjectives() {
        MatchRegistry registry = matches.get();
        for (MatchRuntime rt : registry.all()) {
            MatchCore core = rt.core();
            if (core == null) continue;
            for (UUID player : rt.roster().members()) {
                MatchRegistry.Seat seat = registry.seatOf(player);
                ServerPlayer online = server.getPlayerList().getPlayer(player);
                if (seat == null
                        || seat.match() != rt
                        || !seat.hasPerspective()
                        || online == null
                        || online.hasDisconnected()) continue;
                var visible = core.queries().scenarioObjectives(perspective(seat), seat.omniscient());
                ScenarioObjectivesView last = objectives.get(player);
                if (last == null ? visible.isEmpty() : last.objectives().equals(visible)) continue;
                ScenarioObjectivesView frame =
                        new ScenarioObjectivesView(rt.id().value(), replicationTick, visible);
                net.send(new Audience.Player(online), new ScenarioObjectivesPayload(frame));
                objectives.put(player, frame);
            }
        }
    }

    private void sendPresentations() {
        var recipients = new java.util.HashSet<UUID>();
        for (MatchRuntime match : matches.get().all()) {
            if (match.core() == null) continue;
            MatchPresentation frame = net.presentation(match);
            for (UUID member : match.roster().members()) {
                var seat = matches.get().seatOf(member);
                ServerPlayer online = server.getPlayerList().getPlayer(member);
                if (seat == null
                        || !seat.match().equals(match)
                        || !seat.hasPerspective()
                        || online == null
                        || online.hasDisconnected()) continue;
                recipients.add(member);
                MatchPresentation last = presentations.get(member);
                if (last == null || !last.sameView(frame)) {
                    net.send(new Audience.Player(online), new MatchPresentationPayload(frame));
                    presentations.put(member, frame);
                }
                nameTeams.update(online, frame);
            }
        }
        nameTeams.retain(recipients);
        presentations.keySet().retainAll(recipients);
    }

    /** Unchanged diplomacy avoids rebuilding permission masks every tick. */
    private void sendAuthorities() {
        for (MatchRuntime rt : matches.get().all()) {
            MatchCore core = rt.core();
            if (core == null) continue;
            DiplomacyView source = core.queries().diplomacy();
            for (UUID player : rt.roster().members()) {
                var seat = matches.get().seatOf(player);
                ServerPlayer online = server.getPlayerList().getPlayer(player);
                if (seat == null || seat.match() != rt || online == null || !seat.hasPerspective()) continue;
                AuthorityMemory last = authorities.get(player);
                if (last != null
                        && last.source().equals(source)
                        && last.frame().matchId() == rt.id().value()
                        && last.frame().player().equals(seat.slot())) continue;
                var next = seat.authority();
                if (next.isEmpty()) continue;
                PlayerAuthority frame = next.orElseThrow();
                if (rememberAuthority(player, source, frame, () -> net.restoreGroups(online, seat, visibility(rt)))) {
                    net.send(new Audience.Player(online), new PlayerAuthorityPayload(frame));
                }
            }
        }
    }

    /** Restore groups only on the first authority of a recipient view, even when its validation frame is dropped. */
    boolean rememberAuthority(UUID player, DiplomacyView source, PlayerAuthority frame, Runnable restoreGroups) {
        AuthorityMemory previous = authorities.put(player, new AuthorityMemory(source, frame));
        if (previous == null) restoreGroups.run();
        return previous == null || !previous.frame().sameAuthority(frame);
    }

    /**
     * Each seated player's faction state, when it differs from the last one that player got, so a player who just
     * joined gets it at the next look; to that player only, so a faction's state never reaches another (ECO-01.3).
     */
    private void sendFactions() {
        for (MatchRuntime rt : matches.get().all()) {
            MatchCore core = rt.core();
            if (core == null || !publishesSnapshots(rt)) {
                continue;
            }
            for (UUID player : rt.roster().members()) {
                MatchRegistry.Seat seat = matches.get().seatOf(player);
                ServerPlayer online = server.getPlayerList().getPlayer(player);
                if (seat == null || seat.match() != rt || !seat.hasPerspective() || online == null) continue;
                int perspective = perspective(seat);
                int first = Math.max(0, perspective);
                int limit = perspective < 0 ? core.queries().config().factions() : perspective + 1;
                var previous = factions.computeIfAbsent(player, ignored -> new HashMap<>());
                for (int faction = first; faction < limit; faction++) {
                    FactionState now = ReplicationService.factionState(
                            core.queries(), rt.id().value(), new FactionSlot(faction));
                    FactionState last = previous.get(faction);
                    if (last == null || !last.sameAs(now)) {
                        previous.put(faction, now);
                        net.send(new Audience.Player(online), new FactionStatePayload(now));
                    }
                }
            }
        }
    }

    /**
     * Each seated player's buildings (BLD-01), when they differ from the last the player got, at the summaries' pace:
     * its own faction's with the owner's fields, the others' without them. Under fog, unexplored enemy buildings are
     * hidden (MATCH-07); remembered buildings use a separate immutable channel. The first frame includes empty tables.
     */
    private void sendBuildings() {
        for (MatchRuntime rt : matches.get().all()) {
            MatchCore core = rt.core();
            if (core == null || !publishesSnapshots(rt)) {
                continue;
            }
            for (UUID player : rt.roster().members()) {
                MatchRegistry.Seat seat = matches.get().seatOf(player);
                ServerPlayer online = server.getPlayerList().getPlayer(player);
                if (seat == null || seat.match() != rt || !seat.hasPerspective() || online == null) {
                    continue;
                }
                FactionSlot view = viewer(seat);
                BuildingState now = fogBuildings(core, rt.id().value(), view);
                BuildingMemoryState memory = fogMemory(core, rt.id().value(), view);
                BuildingMemoryState previousMemory = buildingMemories.get(player);
                if (previousMemory == null || !previousMemory.entries().equals(memory.entries())) {
                    buildingMemories.put(player, memory);
                    net.send(new Audience.Player(online), new BuildingMemoryStatePayload(memory));
                }
                BuildingState last = buildings.get(player);
                if (last == null || !last.sameAs(now)) {
                    buildings.put(player, now);
                    net.send(new Audience.Player(online), new BuildingStatePayload(now));
                }
            }
        }
    }

    /** Live fields require current sight; filtered before the 512-entry frame cap. */
    static BuildingState fogBuildings(MatchCore core, int matchId, @Nullable FactionSlot viewer) {
        var queries = core.queries();
        return ReplicationService.buildingState(
                queries,
                matchId,
                viewer,
                building -> viewer == null
                        || building.faction() == viewer.value()
                        || queries.visibleBuilding(viewer.value(), building));
    }

    /** Ghosts are observed values only and exclude every currently visible live identity, even past the live frame cap. */
    static BuildingMemoryState fogMemory(MatchCore core, int matchId, @Nullable FactionSlot viewer) {
        var queries = core.queries();
        List<BuildingMemoryState.Entry> out = new ArrayList<>();
        if (viewer != null) {
            var visibleLive = new HashSet<Integer>();
            for (var building : queries.buildings()) {
                if (building.faction() == viewer.value() || queries.visibleBuilding(viewer.value(), building)) {
                    visibleLive.add(building.handle());
                }
            }
            for (var seen : core.buildingMemory(viewer).buildings()) {
                if (!visibleLive.contains(seen.handle())) {
                    out.add(new BuildingMemoryState.Entry(
                            seen.handle(),
                            seen.template(),
                            seen.owner(),
                            seen.x(),
                            seen.y(),
                            seen.z(),
                            seen.rotation(),
                            seen.spanX(),
                            seen.spanZ(),
                            seen.health(),
                            seen.tick()));
                }
            }
        }
        return new BuildingMemoryState(matchId, queries.tick(), out);
    }

    /** Current deposit amounts and locations are exposed only on positively visible cells, filtered before the 64-entry cap. */
    static DepositState fogDeposits(MatchCore core, int matchId, @Nullable FactionSlot viewer) {
        var queries = core.queries();
        if (viewer == null || queries.config().rules().play().revealMap()) {
            return ReplicationService.depositState(queries, matchId);
        }
        VisionSystem vision = core.vision();
        if (vision == null) return new DepositState(matchId, queries.tick(), List.of());
        VisionGrid grid = vision.grid(viewer.value());
        return ReplicationService.depositState(queries, matchId, at -> depositVisible(grid, at));
    }

    private static boolean depositVisible(VisionGrid grid, Footprint at) {
        int lastX = VisionGrid.cellOf((double) at.anchorX() + at.spanX() - 1);
        int lastZ = VisionGrid.cellOf((double) at.anchorZ() + at.spanZ() - 1);
        for (int cz = VisionGrid.cellOf(at.anchorZ()); cz <= lastZ; cz++) {
            for (int cx = VisionGrid.cellOf(at.anchorX()); cx <= lastX; cx++) {
                if (grid.count(cx, cz) > 0) return true;
            }
        }
        return false;
    }

    /** Each seated player's deposits (ECO-08), when they differ from the last the player got, at the summaries' pace. */
    private void sendDeposits() {
        for (MatchRuntime rt : matches.get().all()) {
            MatchCore core = rt.core();
            if (core == null || !publishesSnapshots(rt)) {
                continue;
            }
            for (UUID player : rt.roster().members()) {
                MatchRegistry.Seat seat = matches.get().seatOf(player);
                ServerPlayer online = server.getPlayerList().getPlayer(player);
                if (seat == null || seat.match() != rt || !seat.hasPerspective() || online == null) {
                    continue;
                }
                DepositState now = fogDeposits(core, rt.id().value(), viewer(seat));
                DepositState last = deposits.get(player);
                if (last == null || !last.sameAs(now)) {
                    deposits.put(player, now);
                    net.send(new Audience.Player(online), new DepositStatePayload(now));
                }
            }
        }
    }

    /**
     * Each seated player's relics (MATCH-10), when they differ from the last the player got, at the summaries' pace.
     * Relics are public (every player gets every relic, whatever the fog); a match without relics sends nothing.
     */
    private void sendRelics() {
        for (MatchRuntime rt : matches.get().all()) {
            MatchCore core = rt.core();
            if (core == null || !publishesSnapshots(rt)) {
                continue;
            }
            RelicState now =
                    ReplicationService.relicState(core.queries(), rt.id().value());
            for (UUID player : rt.roster().members()) {
                MatchRegistry.Seat seat = matches.get().seatOf(player);
                ServerPlayer online = server.getPlayerList().getPlayer(player);
                if (seat == null || seat.match() != rt || !seat.hasPerspective() || online == null) {
                    continue;
                }
                RelicState last = relics.get(player);
                if (last == null ? !now.relics().isEmpty() : !last.sameAs(now)) {
                    relics.put(player, now);
                    net.send(new Audience.Player(online), new RelicStatePayload(now));
                }
            }
        }
    }

    private void sendHuds() {
        for (MatchRuntime rt : matches.get().all()) {
            MatchCore core = rt.core();
            if (core == null || !publishesSnapshots(rt)) {
                continue;
            }
            for (UUID player : rt.roster().members()) {
                MatchRegistry.Seat seat = matches.get().seatOf(player);
                if (seat == null || seat.match() != rt || !seat.hasPerspective()) {
                    continue;
                }
                UnitHud changed = huds.computeIfAbsent(player, k -> new HudMemory())
                        .changes(core.queries(), rt.id().value(), viewer(seat), visibility(rt));
                ServerPlayer online = server.getPlayerList().getPlayer(player);
                if (!changed.units().isEmpty() && online != null) {
                    net.send(new Audience.Player(online), new UnitHudPayload(changed));
                }
            }
        }
    }

    private void sendDetails() {
        for (Map.Entry<UUID, Subscription> e : subscriptions.entrySet()) {
            Subscription sub = e.getValue();
            ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
            MatchRegistry.Seat seat = matches.get().seatOf(e.getKey());
            MatchCore core = seat == null ? null : seat.match().core();
            if (player == null || seat == null || core == null || !seat.hasPerspective() || sub.handles.isEmpty()) {
                continue;
            }
            UnitDetail detail = ReplicationService.detail(
                    core.queries(), seat.match().id().value(), viewer(seat), sub.handles, visibility(seat.match()));
            UnitDetail last = sub.sent;
            if (last == null || !last.units().equals(detail.units())) {
                sub.sent = detail;
                net.send(new Audience.Player(player), new UnitDetailPayload(detail));
            }
        }
    }

    /** The faction whose vision a seat uses, or null for an omniscient observer. */
    private static @Nullable FactionSlot viewer(MatchRegistry.Seat seat) {
        return seat.omniscient() ? null : seat.viewingFaction().orElseThrow();
    }
}
