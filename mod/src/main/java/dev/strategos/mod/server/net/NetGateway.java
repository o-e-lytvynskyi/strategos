package dev.strategos.mod.server.net;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.datafixers.util.Pair;
import dev.strategos.core.protocol.BuildingMemoryState;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.DebugFeedMsg;
import dev.strategos.core.protocol.FeedbackMsg;
import dev.strategos.core.protocol.Fx;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.MatchPresentation;
import dev.strategos.core.protocol.MatchStateMsg;
import dev.strategos.core.protocol.PlayerAuthority;
import dev.strategos.core.protocol.ScenarioObjectivesView;
import dev.strategos.core.protocol.UnitSummary;
import dev.strategos.core.protocol.WireCodec;
import dev.strategos.core.protocol.WireWriter;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.replicate.Visibility;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.registry.ModPayloads;
import dev.strategos.mod.server.match.MatchRegistry;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.net.payload.BuildingMemoryStatePayload;
import dev.strategos.mod.server.net.payload.CommandsPayload;
import dev.strategos.mod.server.net.payload.DebugFeedPayload;
import dev.strategos.mod.server.net.payload.FeedbackPayload;
import dev.strategos.mod.server.net.payload.FxPayload;
import dev.strategos.mod.server.net.payload.GroupRestorePayload;
import dev.strategos.mod.server.net.payload.MatchJoinPayload;
import dev.strategos.mod.server.net.payload.MatchPresentationPayload;
import dev.strategos.mod.server.net.payload.MatchStatePayload;
import dev.strategos.mod.server.net.payload.PingPayload;
import dev.strategos.mod.server.net.payload.PlayerAuthorityPayload;
import dev.strategos.mod.server.net.payload.ScenarioObjectivesPayload;
import dev.strategos.mod.server.net.payload.TeamPingPayload;
import dev.strategos.mod.server.net.payload.TutorialStartPayload;
import dev.strategos.mod.server.net.payload.UnitSummaryPayload;
import dev.strategos.mod.server.tick.FaultBarrier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jspecify.annotations.Nullable;

/**
 * The only sender (ADR-0016, rule B6). A payload goes to an audience its type declares; to players it is queued and
 * flushed once a tick ({@code ServerTickEvent.Post}), all of a player's in one bundle, and a player whose client lacks
 * our channel, such as a vanilla client, gets none; to a body's trackers it goes at once, through vanilla's tracking.
 * Every payload's record bytes are counted per type and player. It also reads the {@code commands} clients send:
 * refused batches and senders with no seat are violations, and the 101st in a minute disconnects (spec §6.5); a seated
 * sender's commands carry its slot as issuer and go to its match inside the match's fault barrier, and each result goes
 * back to it as {@code feedback}. Members of a match get its {@code match_state} on every change of its lifecycle and
 * every 5 seconds, and when a faction's equipment tiers change (TECH-03), which keeps their clients' clock of the match
 * in step (04 §12.2).
 */
public final class NetGateway {
    /** The reason a player hears when it is disconnected for its violations. */
    public static final String TOO_MANY = NetIngress.TOO_MANY;

    /**
     * What an Ungarrison naming no unit (everyone inside), a bell or an all clear counts: the civic centre's capacity,
     * the largest holder.
     */
    static final int EVERYONE_INSIDE = NetIngress.EVERYONE_INSIDE;

    private static final int FX_BYTES_PER_TICK = 512;

    private record QueuedFrame(CustomPacketPayload payload, RecipientContext recipient, int encodedBytes) {}

    private record FxLane(RecipientContext recipient, ChannelBudget budget) {}

    private final MinecraftServer server;
    private final Supplier<MatchRegistry> matches;
    private final Map<UUID, FxLane> fxLanes = new HashMap<>();
    private final Map<UUID, List<QueuedFrame>> queued = new LinkedHashMap<>();
    private final NetCounters counters = new NetCounters();
    private final NetViews views;
    private final NetIngress ingress;

    public NetGateway(MinecraftServer server, Supplier<MatchRegistry> matches, FaultBarrier faults) {
        this.server = server;
        this.matches = matches;
        this.views = new NetViews(server, matches);
        this.ingress = new NetIngress(server, matches, faults, counters);
    }

    /** Sends {@code payload} to {@code audience}; a type that does not declare the audience is refused. */
    public void send(Audience audience, CustomPacketPayload payload) {
        if (payload instanceof UnitSummaryPayload) {
            throw new IllegalArgumentException("unit summaries require a live projection");
        }
        check(ModPayloads.spec(payload.type().id()), payload.type().id(), audience.kind());
        switch (audience) {
            case Audience.Player p -> queue(p.player(), payload);
            case Audience.TrackersOf t -> toTrackers(t, payload);
            case Audience.Faction f -> {
                MatchRuntime rt = matches.get().get(f.match());
                if (rt != null) {
                    MatchCore core = rt.core();
                    if (core != null)
                        rt.roster()
                                .of(f.faction(), core.queries().diplomacy())
                                .forEach(player -> queue(player, payload));
                }
            }
            case Audience.ViewingFaction f -> {
                MatchRegistry registry = matches.get();
                MatchRuntime rt = registry.get(f.match());
                if (rt != null) {
                    for (UUID member : rt.roster().members()) {
                        MatchRegistry.Seat seat = registry.seatOf(member);
                        if (seat == null || seat.match() != rt) continue;
                        if (seat.omniscient()
                                || seat.viewingFaction()
                                        .filter(f.faction()::equals)
                                        .isPresent()) {
                            queue(member, payload);
                        }
                    }
                }
            }
            case Audience.SeesCell c -> views.toVisibleEvents(this, c.match(), payload, false);
            case Audience.SeesEither e -> views.toVisibleEvents(this, e.match(), payload, true);
            case Audience.Match m -> toMembers(m.match(), payload);
        }
    }

    /**
     * Sends {@code payload} to {@code player} at once rather than with the tick's flush: the template set, which must
     * reach a joining player before any body it could pair (DATA-03.6).
     */
    public void sendNow(ServerPlayer player, CustomPacketPayload payload) {
        check(ModPayloads.spec(payload.type().id()), payload.type().id(), Audience.Kind.PLAYER);
        if (player.connection.hasChannel(payload)) {
            counters.sent(payload.type().id(), player.getGameProfile().getName(), size(payload));
            PacketDistributor.sendToPlayer(player, payload);
        }
    }

    /**
     * A body's hands changed (ECO-05): its trackers get vanilla's equipment packet at once, the tool in the main hand and
     * the load in the off hand, as {@code LivingEntity#detectEquipmentUpdates} would send it if a body's server tick ran.
     * Vanilla's tracking is the audience, so the fog gate that decides who tracks a body decides who sees them.
     */
    public void equipment(UnitEntity body, ItemStack tool, ItemStack load) {
        if (body.level() instanceof ServerLevel level && body.isAddedToLevel()) {
            level.getChunkSource()
                    .broadcast(
                            body,
                            new ClientboundSetEquipmentPacket(
                                    body.getId(),
                                    List.of(
                                            Pair.of(EquipmentSlot.MAINHAND, tool.copy()),
                                            Pair.of(EquipmentSlot.OFFHAND, load.copy()))));
        }
    }

    /**
     * The civilisations a join lists: none when every faction plays the default, so such a join is the bytes a client
     * from before civilisations reads (it rejects trailing bytes).
     */
    static List<String> civs(MatchConfig config) {
        return NetViews.civs(config);
    }

    /**
     * Tells {@code player}, just seated in {@code rt} at {@code slot}, which match it is in ({@code match_join}); the
     * next flush sends the match's state to its members, the player among them, as {@code match_state} goes only to a
     * match.
     */
    public void joined(MatchRuntime rt, ServerPlayer player, PlayerSlot slot) {
        views.joined(this, rt, player, slot);
    }

    /** Fresh private view validation; no client-supplied cache can create command authority. */
    public void restoreGroups(ServerPlayer player, MatchRegistry.Seat seat, Visibility visibility) {
        views.restoreGroups(this, player, seat, visibility);
    }

    /** Adapter changes keep ordering even while the simulation is paused. */
    MatchPresentation presentation(MatchRuntime match) {
        return views.presentation(match);
    }

    /** Bounded player-name team packets; the caller owns an isolated board, never a global broadcast. */
    void sendPlayerPacket(ServerPlayer player, Packet<?> packet) {
        sendRawPacket(player, packet);
    }

    /** Sends a vanilla fog, terrain or camera update to one resolved match viewer (B6 single-sender boundary). */
    public static void sendRawPacket(ServerPlayer player, Packet<?> packet) {
        player.connection.send(packet);
    }

    /** Forwards a filtered or pass-through packet at the listener's transport boundary (B6 single-sender boundary). */
    public static void sendTransportPacket(
            Connection connection,
            Packet<?> packet,
            @Nullable PacketSendListener listener,
            boolean flush,
            Operation<Void> original) {
        original.call(connection, packet, listener, flush);
    }

    /** Refuses a payload type the server does not send ({@code spec} null or client-to-server) or an audience it lacks. */
    public static void check(@Nullable PayloadSpec spec, ResourceLocation id, Audience.Kind audience) {
        if (spec == null || !spec.toClient()) {
            throw new IllegalArgumentException(id + " is not a payload the server sends");
        }
        if (!spec.audiences().contains(audience)) {
            throw new IllegalArgumentException(id + " may not go to " + audience);
        }
    }

    /**
     * Sends every queued payload, a player's together; once a tick, after the matches have stepped. A match's members
     * first get its {@code match_state} when its lifecycle changed, and every 100 ticks.
     */
    public void flush() {
        int tick = server.getTickCount();
        MatchRegistry registry = matches.get();
        ingress.prune(registry);
        views.prune(registry);
        fxLanes.entrySet().removeIf(entry -> {
            ServerPlayer online = server.getPlayerList().getPlayer(entry.getKey());
            return online == null || !entry.getValue().recipient().current(online, registry);
        });
        Set<Integer> activeMatchIds = views.flushMatchStates(this, tick, registry);
        ingress.retainMatches(activeMatchIds);
        views.flushSummaries(this, tick);
        for (Map.Entry<UUID, List<QueuedFrame>> e : queued.entrySet()) {
            ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
            if (player == null) {
                continue; // it left this tick
            }
            List<CustomPacketPayload> sendable = new ArrayList<>();
            for (QueuedFrame frame : e.getValue()) {
                if (!frame.recipient().current(player, matches.get())) continue;
                CustomPacketPayload p = frame.payload();
                if (player.connection.hasChannel(p)) {
                    sendable.add(p);
                    int bytes = frame.encodedBytes() >= 0 ? frame.encodedBytes() : size(p);
                    counters.sent(p.type().id(), player.getGameProfile().getName(), bytes);
                }
            }
            if (!sendable.isEmpty()) {
                PacketDistributor.sendToPlayer(
                        player,
                        sendable.get(0),
                        sendable.subList(1, sendable.size()).toArray(new CustomPacketPayload[0]));
            }
        }
        queued.clear();
    }

    /** A lifecycle notification may initialize modes only for the current open transport; it is not a packet violation. */
    public boolean acceptsLogin(ServerPlayer player) {
        return ingress.acceptsLogin(player);
    }

    /** Logout may follow a closed transport, but never owns a newer player's UUID-scoped state. */
    public boolean acceptsLogout(ServerPlayer player) {
        return ingress.acceptsLogout(player);
    }

    /** The live transport may speak before match admission; freshness alone confers no match authority. */
    public boolean acceptsSender(ServerPlayer player, Connection transport) {
        return ingress.acceptsSender(player, transport);
    }

    /** A wire epoch authorizes only the exact currently authenticated full view, never a later runtime or seat. */
    public boolean acceptsEpoch(ServerPlayer player, long epoch) {
        return ingress.acceptsEpoch(views, player, epoch);
    }

    /** A batch dispatched after the registered handler's epoch gate, on the server thread. */
    public void commands(ServerPlayer player, CommandsPayload payload) {
        ingress.commands(this, player, payload);
    }

    public NetCounters counters() {
        return counters;
    }

    /** Drop unsent match data during preparation rollback without resetting the incoming violation budget. */
    public void discardQueued(UUID player) {
        queued.remove(player);
        views.clearPendingSummary(player);
    }

    /** A player who left starts afresh. */
    public void forget(ServerPlayer player) {
        ingress.forget(player.getUUID());
        views.forget(player.getUUID());
        queued.remove(player.getUUID());
        fxLanes.remove(player.getUUID());
    }

    /** Lobby intents use the auxiliary budget, independently of simulation commands and handle costs. */
    public boolean allowLobbyIntent(ServerPlayer player) {
        return ingress.allowLobbyIntent(player);
    }

    /** Admit a map-local intent from the timed handler and project it to current primary allies. */
    public void ping(ServerPlayer player, PingPayload payload) {
        PingPayload.Point point = payload.point();
        if (point == null) {
            refused(player, IngressReason.INVALID_PING);
            return;
        }
        if (allowAuxiliaryIntent(player)) ingress.ping(this, views, player, point);
    }

    /** A well-formed auxiliary request, before its type-specific permission/rate/state checks. */
    public boolean allowAuxiliaryIntent(ServerPlayer player) {
        return ingress.allowAuxiliaryIntent(player);
    }

    /** A normal unavailable action is audited without charging the protocol kick budget. */
    public void rejected(ServerPlayer player, IngressReason reason) {
        ingress.rejected(player, reason);
    }

    /** Another handler refused what {@code player} sent: a violation, counted as the gateway's own are. */
    public void refused(ServerPlayer player, IngressReason reason) {
        ingress.refused(player, reason);
    }

    void queue(UUID player, CustomPacketPayload payload) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online != null) queue(online, payload);
    }

    private void queue(ServerPlayer player, CustomPacketPayload payload) {
        RecipientContext context = RecipientContext.capture(player, matches.get());
        int fxBytes = -1;
        if (payload instanceof FxPayload) {
            fxBytes = size(payload);
            int now = server.getTickCount();
            UUID id = player.getUUID();
            FxLane lane = fxLanes.get(id);
            if (lane == null || !lane.recipient().current(player, matches.get())) {
                lane = new FxLane(context, new ChannelBudget(FX_BYTES_PER_TICK, FxPayload.SPEC.cap(), now));
                fxLanes.put(id, lane);
            }
            if (!lane.budget().take(now, fxBytes)) {
                counters.dropFx(player.getGameProfile().getName(), fxBytes);
                return;
            }
        }
        queueFrame(player.getUUID(), payload, context, fxBytes);
    }

    void queueFrame(UUID player, CustomPacketPayload payload, RecipientContext recipient, int encodedBytes) {
        queued.computeIfAbsent(player, k -> new ArrayList<>()).add(new QueuedFrame(payload, recipient, encodedBytes));
    }

    /** Offers this faction's live full projection to each authenticated current view. */
    public void offerSummary(MatchRuntime match, @Nullable FactionSlot faction, Supplier<UnitSummaryPayload> project) {
        views.offerSummary(match, faction, project);
    }

    private void toMembers(MatchId match, CustomPacketPayload payload) {
        MatchRuntime rt = matches.get().get(match);
        if (rt != null) {
            rt.roster().members().forEach(player -> queue(player, payload));
        }
    }

    private void toTrackers(Audience.TrackersOf trackers, CustomPacketPayload payload) {
        MatchRuntime rt = matches.get().get(trackers.match());
        UnitEntity body = rt == null ? null : rt.bodies().get(trackers.handle());
        if (body == null) return;
        if (payload instanceof FxPayload && body.level() instanceof ServerLevel level) {
            // Pairing can lag sight changes during a step. Observers get FX from their current view.
            for (ServerPlayer player : level.getChunkSource().chunkMap.getPlayersWatching(body)) {
                var seat = matches.get().seatOf(player.getUUID());
                if (seat != null && seat.match() == rt && !seat.slot().isAdmin() && acceptsLogin(player)) {
                    PacketDistributor.sendToPlayer(player, payload);
                }
            }
            views.toVisibleEvents(this, trackers.match(), payload, false, true);
        } else {
            PacketDistributor.sendToPlayersTrackingEntity(body, payload);
        }
        counters.sent(payload.type().id(), "trackers", size(payload));
    }

    /** The units a command names, which the rate limiter counts (security.md): every unit-set command counts. */
    static int handles(Command command) {
        return NetIngress.handles(command);
    }

    /** A payload's record bytes, as the wire carries them. */
    static int size(CustomPacketPayload payload) {
        return switch (payload) {
            case UnitSummaryPayload p -> {
                WireWriter out = new WireWriter(16 + 8 * p.summary().units().size());
                UnitSummary.WIRE.write(out, p.summary());
                yield out.size();
            }
            case ScenarioObjectivesPayload p -> WireCodec.encode(ScenarioObjectivesView.WIRE, p.view()).length;
            case BuildingMemoryStatePayload p -> WireCodec.encode(BuildingMemoryState.WIRE, p.state()).length;
            case TutorialStartPayload p -> TutorialStartPayload.SPEC.cap();
            case TeamPingPayload p -> TeamPingPayload.SPEC.cap();
            case MatchPresentationPayload p -> WireCodec.encode(MatchPresentation.WIRE, p.presentation()).length;
            case GroupRestorePayload p -> WireCodec.encode(GroupRestoreFrame.WIRE, p.frame()).length;
            case MatchJoinPayload p -> Long.BYTES + WireCodec.encode(MatchJoin.WIRE, p.join()).length;
            case PlayerAuthorityPayload p -> WireCodec.encode(PlayerAuthority.WIRE, p.authority()).length;
            case MatchStatePayload p -> WireCodec.encode(MatchStateMsg.WIRE, p.state()).length;
            case FeedbackPayload p -> WireCodec.encode(FeedbackMsg.WIRE, p.message()).length;
            case DebugFeedPayload p -> WireCodec.encode(DebugFeedMsg.WIRE, p.message()).length;
            case FxPayload p -> WireCodec.encode(Fx.WIRE, p.fx()).length;
            default -> 0;
        };
    }
}
