package dev.strategos.mod.server.net;

import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.CanonicalJson;
import dev.strategos.core.protocol.FactionLook;
import dev.strategos.core.protocol.Fx;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.MatchNews;
import dev.strategos.core.protocol.MatchPresentation;
import dev.strategos.core.protocol.MatchStateMsg;
import dev.strategos.core.protocol.PlayerAuthority;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.replicate.Visibility;
import dev.strategos.core.sim.vision.VisionGrid;
import dev.strategos.mod.server.match.MatchRegistry;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.net.payload.FxPayload;
import dev.strategos.mod.server.net.payload.GroupRestorePayload;
import dev.strategos.mod.server.net.payload.MatchEventPayload;
import dev.strategos.mod.server.net.payload.MatchJoinPayload;
import dev.strategos.mod.server.net.payload.MatchPresentationPayload;
import dev.strategos.mod.server.net.payload.MatchStatePayload;
import dev.strategos.mod.server.net.payload.UnitSummaryPayload;
import dev.strategos.mod.server.world.MatchSky;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

/**
 * Authenticated per-player wire views, match presentations, lifecycle/clock state snapshots, summary lanes and
 * visibility-filtered FX projections for {@link NetGateway}.
 */
final class NetViews {
    /** Ticks between two {@code match_state}s of a match whose lifecycle did not change: the clock sync. */
    private static final int STATE_EVERY = 100;

    private static final int SUMMARY_BYTES_PER_TICK = 512;
    private static final int SUMMARY_MAX_AGE = 100;

    record WireView(long epoch, RecipientContext origin, SummaryLane summaries) {}

    private record SummaryOffer(MatchRuntime match, Supplier<UnitSummaryPayload> project, int tick) {}

    private record SummaryFrame(UnitSummaryPayload payload, int bytes) {}

    static final class SummaryLane {
        private final ChannelBudget budget;
        private @Nullable SummaryOffer pending;
        private int retryAt;

        SummaryLane(int tick) {
            budget = new ChannelBudget(SUMMARY_BYTES_PER_TICK, UnitSummaryPayload.SPEC.cap(), tick);
        }

        void clearPending() {
            pending = null;
        }
    }

    private final MinecraftServer server;
    private final Supplier<MatchRegistry> matches;
    private final Map<Integer, MatchPresentation> publicPresentations = new HashMap<>();
    private final Map<UUID, WireView> wireViews = new HashMap<>();
    // A fresh boot namespace prevents an old client's retained epoch from being reused after a server restart.
    // The counter then has at least 2^62 increments of positive headroom; neither value is game state.
    private long nextEpoch = new SecureRandom().nextLong() & 0x3fff_ffff_ffff_ffffL;
    private final Map<Integer, MatchLifecycle> lastState = new HashMap<>();
    private final Map<Integer, List<FactionLook>> lastLooks = new HashMap<>();

    NetViews(MinecraftServer server, Supplier<MatchRegistry> matches) {
        this.server = server;
        this.matches = matches;
    }

    @Nullable WireView wireView(UUID player) {
        return wireViews.get(player);
    }

    void prune(MatchRegistry registry) {
        wireViews.entrySet().removeIf(entry -> {
            ServerPlayer online = server.getPlayerList().getPlayer(entry.getKey());
            return online == null || !entry.getValue().origin().current(online, registry);
        });
    }

    void forget(UUID player) {
        wireViews.remove(player);
    }

    void clearPendingSummary(UUID player) {
        WireView view = wireViews.get(player);
        if (view != null) view.summaries().clearPending();
    }

    /**
     * The civilisations a join lists: none when every faction plays the default, so such a join is the bytes a client
     * from before civilisations reads (it rejects trailing bytes).
     */
    static List<String> civs(MatchConfig config) {
        return config.hasCustomCivs() ? config.civs().stream().map(CivId::value).toList() : List.of();
    }

    /**
     * Tells {@code player}, just seated in {@code rt} at {@code slot}, which match it is in ({@code match_join}); the
     * next flush sends the match's state to its members, the player among them, as {@code match_state} goes only to a
     * match.
     */
    void joined(NetGateway net, MatchRuntime rt, ServerPlayer player, PlayerSlot slot) {
        MatchCore core = rt.core();
        if (core == null) {
            return;
        }
        MatchRegistry registry = matches.get();
        MatchRegistry.Seat current = registry.seatOf(player.getUUID());
        if (current == null
                || current.match() != rt
                || !current.slot().equals(slot)
                || !rt.roster().isConnected(player.getUUID())) return;
        ServerPlayer online = server.getPlayerList().getPlayer(player.getUUID());
        RecipientContext origin = RecipientContext.capture(player, registry);
        if (online == null || !origin.current(online, registry)) return;
        var authority = current.authority();
        if (authority.isEmpty()) return;
        registry.renewRecipient(player.getUUID());
        long epoch = Math.incrementExact(nextEpoch);
        nextEpoch = epoch;
        wireViews.put(
                player.getUUID(),
                new WireView(
                        epoch, RecipientContext.capture(player, registry), new SummaryLane(server.getTickCount())));
        MatchSpace space = rt.space();
        String rules = CanonicalJson.write(MatchRules.CODEC
                .encodeStart(JsonOps.INSTANCE, core.queries().config().rules())
                .getOrThrow());
        net.send(
                new Audience.Player(player),
                new MatchJoinPayload(
                        epoch,
                        new MatchJoin(
                                rt.id().value(),
                                space.origin().getX(),
                                space.origin().getY(),
                                space.origin().getZ(),
                                space.sizeX(),
                                space.sizeZ(),
                                space.minY(),
                                space.maxY(),
                                core.queries().config().factions(),
                                slot,
                                rules,
                                authority.orElseThrow(),
                                civs(core.queries().config()))));
        net.send(new Audience.Player(player), new MatchPresentationPayload(presentation(rt)));
        var terrain = rt.fogTerrain();
        if (terrain != null && !core.queries().config().rules().play().revealMap()) {
            terrain.resendTrackedChunks(player);
        }
        long matchTick = core.queries().tick();
        for (var countdown : core.queries().countdowns()) {
            net.send(
                    new Audience.Player(player),
                    new MatchEventPayload(MatchNews.countdownStart(
                            rt.id().value(),
                            matchTick,
                            countdown.condition(),
                            countdown.holder(),
                            countdown.endTick())));
        }
        lastState.remove(rt.id().value());
        lastLooks.remove(rt.id().value());
    }

    /** Fresh private view validation; no client-supplied cache can create command authority. */
    void restoreGroups(NetGateway net, ServerPlayer player, MatchRegistry.Seat seat, Visibility visibility) {
        WireView view = wireViews.get(player.getUUID());
        MatchCore core = seat.match().core();
        MatchRegistry registry = matches.get();
        MatchRegistry.Seat current = registry.seatOf(player.getUUID());
        if (core == null
                || current == null
                || current.match() != seat.match()
                || !current.slot().equals(seat.slot())) return;
        var payload = groupRestore(view, origin -> origin.current(player, registry), core, seat::authority, visibility);
        if (payload != null) net.send(new Audience.Player(player), payload);
    }

    static @Nullable GroupRestorePayload groupRestore(
            @Nullable WireView view,
            Predicate<RecipientContext> current,
            MatchCore core,
            Supplier<Optional<PlayerAuthority>> authority,
            Visibility visibility) {
        if (view == null || !current.test(view.origin())) return null;
        var frame = authority.get();
        if (frame.isEmpty()) return null;
        return new GroupRestorePayload(
                GroupRestoreFrame.capture(view.epoch(), frame.orElseThrow(), core.queries(), visibility));
    }

    /** Adapter changes keep ordering even while the simulation is paused. */
    MatchPresentation presentation(MatchRuntime match) {
        MatchPresentation next = PublicPresentation.of(server, match);
        MatchPresentation previous = publicPresentations.get(match.id().value());
        if (previous != null && previous.sameView(next)) return previous;
        long revision = previous == null ? 1 : Math.addExact(previous.revision(), 1);
        var published = new MatchPresentation(next.matchId(), revision, next.factions(), next.participants());
        publicPresentations.put(match.id().value(), published);
        return published;
    }

    Set<Integer> flushMatchStates(NetGateway net, int tick, MatchRegistry registry) {
        Map<Integer, MatchLifecycle> now = new HashMap<>();
        Map<Integer, List<FactionLook>> nowLooks = new HashMap<>();
        for (MatchRuntime rt : registry.all()) {
            now.put(rt.id().value(), rt.lifecycle());
            MatchCore core = rt.core();
            List<FactionLook> looks = core == null ? List.of() : core.queries().factionLooks();
            nowLooks.put(rt.id().value(), looks);
            if (lastState.get(rt.id().value()) != rt.lifecycle()
                    || !looks.equals(lastLooks.get(rt.id().value()))
                    || tick % STATE_EVERY == 0) {
                net.send(
                        new Audience.Match(rt.id()), state(rt, looks, MatchSky.of(rt, registry) == MatchSky.Mode.TINT));
            }
        }
        publicPresentations.keySet().retainAll(now.keySet());
        lastState.clear();
        lastState.putAll(now); // a disposed match is forgotten
        lastLooks.clear();
        lastLooks.putAll(nowLooks);
        return now.keySet();
    }

    /** Offers this faction's live full projection to each authenticated current view. */
    void offerSummary(MatchRuntime match, @Nullable FactionSlot faction, Supplier<UnitSummaryPayload> project) {
        if (match.core() == null) return;
        int tick = server.getTickCount();
        var offer = new SummaryOffer(match, project, tick);
        for (UUID player : match.roster().members()) {
            var view = wireViews.get(player);
            if (view == null) continue;
            var seat = view.origin().seat();
            if (seat == null || seat.match() != match) continue;
            boolean samePerspective = faction == null
                    ? seat.omniscient()
                    : seat.viewingFaction().filter(faction::equals).isPresent();
            if (!samePerspective) continue;
            var lane = view.summaries();
            lane.pending = offer;
            lane.retryAt = tick;
        }
    }

    void flushSummaries(NetGateway net, int tick) {
        Map<SummaryOffer, SummaryFrame> projected = new HashMap<>();
        for (var entry : wireViews.entrySet()) {
            var lane = entry.getValue().summaries();
            var offer = lane.pending;
            if (offer == null) continue;
            var phase = offer.match().lifecycle();
            if (Integer.toUnsignedLong(tick - offer.tick()) > SUMMARY_MAX_AGE
                    || (phase != MatchLifecycle.RUNNING && phase != MatchLifecycle.PAUSED)) {
                lane.pending = null;
                continue;
            }
            if (tick - lane.retryAt < 0) continue;
            var origin = entry.getValue().origin();
            if (!origin.connection().hasChannel(UnitSummaryPayload.TYPE)) {
                lane.pending = null;
                continue;
            }
            var frame = projected.computeIfAbsent(offer, live -> {
                UnitSummaryPayload payload = live.project().get();
                if (payload.summary().matchId() != live.match().id().value()) {
                    throw new IllegalStateException("summary belongs to another match");
                }
                return new SummaryFrame(payload, NetGateway.size(payload));
            });
            if (!lane.budget.take(tick, frame.bytes())) {
                lane.retryAt = tick + Math.min(Replication.SUMMARY_EVERY, lane.budget.ticksUntil(frame.bytes()));
                continue;
            }
            net.queueFrame(entry.getKey(), frame.payload(), origin, frame.bytes());
            lane.pending = null;
        }
    }

    /** Project each event, not its coarse batching page; a control grant never grants vision. */
    void toVisibleEvents(NetGateway net, MatchId match, CustomPacketPayload payload, boolean eitherEnd) {
        toVisibleEvents(net, match, payload, eitherEnd, false);
    }

    void toVisibleEvents(
            NetGateway net, MatchId match, CustomPacketPayload payload, boolean eitherEnd, boolean observersOnly) {
        if (!(payload instanceof FxPayload frame)) {
            throw new IllegalArgumentException("visibility audiences require an fx payload");
        }
        if (frame.fx().matchId() != match.value()) {
            throw new IllegalArgumentException("fx audience and match differ");
        }
        MatchRegistry registry = matches.get();
        MatchRuntime rt = registry.get(match);
        if (rt == null) return;
        MatchCore core = rt.core();
        if (core == null) return;
        boolean revealed = core.queries().config().rules().play().revealMap();
        var vision = core.vision();
        for (UUID player : rt.roster().members()) {
            MatchRegistry.Seat seat = registry.seatOf(player);
            if (seat == null
                    || seat.match() != rt
                    || !seat.hasPerspective()
                    || (observersOnly && !seat.slot().isAdmin())) continue;
            if (seat.omniscient() || revealed) {
                net.queue(player, payload);
                continue;
            }
            var faction = seat.viewingFaction();
            if (faction.isEmpty() || vision == null) continue;
            VisionGrid grid = vision.grid(faction.orElseThrow().value());
            List<Fx.Event> visible = frame.fx().events().stream()
                    .filter(event -> seesEvent(grid, event, eitherEnd))
                    .toList();
            if (!visible.isEmpty()) {
                net.queue(player, new FxPayload(new Fx(match.value(), visible)));
            }
        }
    }

    private static boolean seesEvent(VisionGrid grid, Fx.Event event, boolean eitherEnd) {
        // Protocol coordinates are eighths of a block; vision cells are four blocks, not 16-block FX pages.
        return grid.count(event.x8() >> 5, event.z8() >> 5) > 0
                || (eitherEnd && event.kind().carriesPath() && grid.count(event.toX8() >> 5, event.toZ8() >> 5) > 0);
    }

    private static MatchStatePayload state(MatchRuntime rt, List<FactionLook> looks, boolean tint) {
        MatchStateMsg.Lifecycle lifecycle = switch (rt.lifecycle()) {
            case CREATED -> MatchStateMsg.Lifecycle.CREATED;
            case PREPARING -> MatchStateMsg.Lifecycle.PREPARING;
            case READY -> MatchStateMsg.Lifecycle.READY;
            case RUNNING -> MatchStateMsg.Lifecycle.RUNNING;
            case PAUSED -> MatchStateMsg.Lifecycle.PAUSED;
            case ENDED -> MatchStateMsg.Lifecycle.ENDED;
            case FAULTED -> MatchStateMsg.Lifecycle.FAULTED;
            case DISPOSED -> MatchStateMsg.Lifecycle.DISPOSED;
        };
        var core = rt.core();
        var results = lifecycle == MatchStateMsg.Lifecycle.ENDED && core != null
                ? core.queries().matchResults()
                : null;
        return new MatchStatePayload(
                new MatchStateMsg(rt.id().value(), lifecycle, Math.max(0, rt.tick()), results, looks, tint));
    }
}
