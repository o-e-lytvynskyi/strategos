package dev.strategos.mod.server.net;

import dev.strategos.core.protocol.AllClear;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.AttackGround;
import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.AttackSpread;
import dev.strategos.core.protocol.Build;
import dev.strategos.core.protocol.CancelBuilding;
import dev.strategos.core.protocol.CancelTrain;
import dev.strategos.core.protocol.Capture;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.CommandBatch;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.DeleteUnits;
import dev.strategos.core.protocol.Demolish;
import dev.strategos.core.protocol.Feedback;
import dev.strategos.core.protocol.Follow;
import dev.strategos.core.protocol.FormationMove;
import dev.strategos.core.protocol.Garrison;
import dev.strategos.core.protocol.Gather;
import dev.strategos.core.protocol.Guard;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.Patrol;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.PlaceWall;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.Research;
import dev.strategos.core.protocol.Reseed;
import dev.strategos.core.protocol.RingBell;
import dev.strategos.core.protocol.SetAutoReseed;
import dev.strategos.core.protocol.SetRally;
import dev.strategos.core.protocol.SetStance;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Stop;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.protocol.TrainBatch;
import dev.strategos.core.protocol.Ungarrison;
import dev.strategos.core.protocol.UseAbility;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.mod.server.match.MatchRegistry;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.net.NetViews.WireView;
import dev.strategos.mod.server.net.payload.CommandsPayload;
import dev.strategos.mod.server.net.payload.FeedbackPayload;
import dev.strategos.mod.server.net.payload.PingPayload;
import dev.strategos.mod.server.net.payload.TeamPingPayload;
import dev.strategos.mod.server.tick.FaultBarrier;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Inbound transport, epoch, rate-limit, command-batch, map-ping and violation accounting for {@link NetGateway}.
 */
final class NetIngress {
    /** The reason a player hears when it is disconnected for its violations. */
    static final String TOO_MANY = "strategos: too many invalid packets";

    /**
     * What an Ungarrison naming no unit (everyone inside), a bell or an all clear counts: the civic centre's capacity,
     * the largest holder.
     */
    static final int EVERYONE_INSIDE = 20;

    private static final int PING_COOLDOWN = 40;
    private static final int STALE_GRACE_TICKS = 100;
    private static final int STALE_GAP_TICKS = 20;

    /** Old frames may drain after a join. Only a quiet interval ends the run, never a change of stale epoch. */
    private static final class StaleRun {
        private int first;
        private int last;

        StaleRun(int tick) {
            first = tick;
            last = tick;
        }

        boolean expired(int tick) {
            // Subtract before widening so a run can cross the signed server tick rollover.
            if (Integer.toUnsignedLong(tick - last) > STALE_GAP_TICKS) first = tick;
            last = tick;
            return Integer.toUnsignedLong(tick - first) >= STALE_GRACE_TICKS;
        }
    }

    private record SequencedRecipient(RecipientContext origin, CommandSequenceWindow window) {}

    private final MinecraftServer server;
    private final Supplier<MatchRegistry> matches;
    private final FaultBarrier faults;
    private final NetCounters counters;
    private final Map<UUID, SequencedRecipient> commandSequences = new HashMap<>();
    private final RateLimiter limiter = new RateLimiter();
    private final RateLimiter auxiliaryLimiter = new RateLimiter();
    private final RateLimiter staleEpochLimiter = new RateLimiter();
    private final Map<UUID, StaleRun> staleRuns = new HashMap<>();
    private final Map<Integer, long[]> pingAllowedAt = new HashMap<>();

    NetIngress(MinecraftServer server, Supplier<MatchRegistry> matches, FaultBarrier faults, NetCounters counters) {
        this.server = server;
        this.matches = matches;
        this.faults = faults;
        this.counters = counters;
    }

    void prune(MatchRegistry registry) {
        commandSequences.entrySet().removeIf(entry -> {
            ServerPlayer online = server.getPlayerList().getPlayer(entry.getKey());
            return online == null || !entry.getValue().origin().current(online, registry);
        });
    }

    void retainMatches(Set<Integer> activeMatchIds) {
        pingAllowedAt.keySet().retainAll(activeMatchIds);
    }

    void forget(UUID player) {
        commandSequences.remove(player);
        forgetBudgets(player);
    }

    private void forgetBudgets(UUID player) {
        limiter.forget(player);
        auxiliaryLimiter.forget(player);
        staleEpochLimiter.forget(player);
        staleRuns.remove(player);
    }

    /** A lifecycle notification may initialize modes only for the current open transport; it is not a packet violation. */
    boolean acceptsLogin(ServerPlayer player) {
        return currentTransport(player, player.connection.getConnection());
    }

    /** Logout may follow a closed transport, but never owns a newer player's UUID-scoped state. */
    boolean acceptsLogout(ServerPlayer player) {
        ServerPlayer online = server.getPlayerList().getPlayer(player.getUUID());
        return online == null || RecipientContext.samePlayer(online, player);
    }

    /** The live transport may speak before match admission; freshness alone confers no match authority. */
    boolean acceptsSender(ServerPlayer player, Connection transport) {
        if (currentTransport(player, transport)) return true;
        // Do not let an old handler spend the replacement connection's rate or kick budget.
        counters.violation(player.getGameProfile().getName(), IngressReason.STALE_CONNECTION);
        return false;
    }

    private boolean currentTransport(ServerPlayer player, Connection transport) {
        ServerPlayer online = server.getPlayerList().getPlayer(player.getUUID());
        return online != null && RecipientContext.capture(player, matches.get()).connectionCurrent(online, transport);
    }

    /** A wire epoch authorizes only the exact currently authenticated full view, never a later runtime or seat. */
    boolean acceptsEpoch(NetViews views, ServerPlayer player, long epoch) {
        WireView view = views.wireView(player.getUUID());
        ServerPlayer online = server.getPlayerList().getPlayer(player.getUUID());
        if (epoch > 0
                && view != null
                && view.epoch() == epoch
                && online != null
                && view.origin().current(online, matches.get())) return true;
        if (staleEpoch(player.getUUID(), player.getGameProfile().getName(), server.getTickCount(), epoch)) {
            player.connection.disconnect(Component.literal(TOO_MANY));
        }
        return false;
    }

    /** True when this stale packet must disconnect the authenticated sender. */
    boolean staleEpoch(UUID player, String name, int tick, long epoch) {
        boolean expired = epoch > 0
                && staleRuns.computeIfAbsent(player, id -> new StaleRun(tick)).expired(tick);
        if (epoch > 0 && !expired && staleEpochLimiter.take(player, Integer.toUnsignedLong(tick), 1, 0)) {
            counters.rejected(name, IngressReason.STALE_MATCH_EPOCH);
            return false;
        }
        return violation(player, name, tick, IngressReason.STALE_MATCH_EPOCH, expired);
    }

    /** A batch dispatched after the registered handler's epoch gate, on the server thread. */
    void commands(NetGateway net, ServerPlayer player, CommandsPayload payload) {
        MatchRegistry registry = matches.get();
        RecipientContext origin = RecipientContext.capture(player, registry);
        ServerPlayer online = server.getPlayerList().getPlayer(player.getUUID());
        if (online == null || !origin.current(online, registry)) {
            // A stale handler must not mutate the new seat or spend the replacement's violation budget.
            counters.violation(player.getGameProfile().getName(), IngressReason.STALE_CONNECTION);
            return;
        }
        long tick = server.getTickCount();
        CommandBatch batch = payload.batch();
        if (batch == null) {
            refuse(player, tick, IngressReason.UNREADABLE);
            return;
        }
        int handles = 0;
        for (Command command : batch.commands()) {
            handles += handles(command);
        }
        if (!limiter.take(player.getUUID(), tick, batch.commands().size(), handles)) {
            refuse(player, tick, IngressReason.COMMAND_RATE);
            return;
        }
        MatchRegistry.Seat seat = matches.get().seatOf(player.getUUID());
        if (seat == null) {
            refuse(player, tick, IngressReason.UNSEATED);
            return;
        }
        if (seat.slot().isAdmin()) {
            // the admin's slot seats watchers, whose commands would rule every faction: dropped, not a fault
            counters.violation(player.getGameProfile().getName(), IngressReason.OBSERVER);
            return;
        }
        MatchRuntime rt = seat.match();
        if (rt.lifecycle() != MatchLifecycle.RUNNING && rt.lifecycle() != MatchLifecycle.PAUSED) {
            counters.violation(player.getGameProfile().getName(), IngressReason.INACTIVE_MATCH); // dropped, not a fault
            return;
        }
        SequencedRecipient sequenced = commandSequences.get(player.getUUID());
        if (sequenced == null || !sequenced.origin().current(player, registry)) {
            sequenced = new SequencedRecipient(origin, new CommandSequenceWindow());
        }
        if (!sequenced.window().take(batch.clientSeq(), batch.commands().size())) {
            refuse(player, tick, IngressReason.COMMAND_SEQUENCE);
            return;
        }
        commandSequences.put(player.getUUID(), sequenced);
        if (!rt.canQueueCommands(batch.commands().size())) {
            for (int k = 0; k < batch.commands().size(); k++) {
                net.send(
                        new Audience.Player(player),
                        new FeedbackPayload(new Feedback(
                                batch.clientSeq() + k,
                                CommandOutcome.REJECTED,
                                RejectReason.QUEUE_FULL,
                                0,
                                feedbackTargets(batch.commands().get(k)))));
            }
            return;
        }
        faults.run(rt, "commands", () -> {
            for (int k = 0; k < batch.commands().size(); k++) {
                int seq = batch.clientSeq() + k;
                rt.submit(seat.slot(), batch.commands().get(k), seq, result -> feedback(net, origin, seq, result));
            }
        });
    }

    /** A command's result for the player who sent it, if it is still here. */
    private void feedback(NetGateway net, RecipientContext origin, int seq, CommandResult result) {
        ServerPlayer online = server.getPlayerList().getPlayer(origin.player().getUUID());
        if (online != null && origin.current(online, matches.get())) {
            net.send(
                    new Audience.Player(online),
                    new FeedbackPayload(new Feedback(
                            seq,
                            result.outcome(),
                            result.firstReason(),
                            result.accepted(),
                            result.accepted() + result.rejected(),
                            result.missing())));
        }
    }

    /** Lobby intents use the auxiliary budget, independently of simulation commands and handle costs. */
    boolean allowLobbyIntent(ServerPlayer player) {
        return takeAuxiliaryIntent(player, IngressReason.LOBBY_RATE);
    }

    /** Admit a map-local intent from the timed handler and project it to current primary allies. */
    void ping(NetGateway net, NetViews views, ServerPlayer player, PingPayload.Point point) {
        var registry = matches.get();
        var seat = registry.seatOf(player.getUUID());
        if (seat == null) {
            rejected(player, IngressReason.PING_UNAVAILABLE);
            return;
        }
        if (seat.slot().isAdmin()) {
            rejected(player, IngressReason.OBSERVER);
            return;
        }
        var match = seat.match();
        var space = match.space();
        var core = match.core();
        var primary = seat.primaryFaction();
        var lifecycle = match.lifecycle();
        if (core == null
                || primary.isEmpty()
                || (lifecycle != MatchLifecycle.RUNNING && lifecycle != MatchLifecycle.PAUSED)
                || !player.level().dimension().equals(space.level())
                || point.x() < 0
                || point.z() < 0
                || point.x() >= space.sizeX()
                || point.z() >= space.sizeZ()) {
            rejected(player, IngressReason.PING_UNAVAILABLE);
            return;
        }

        int matchId = match.id().value();
        int slot = seat.slot().value();
        long tick = Integer.toUnsignedLong(server.getTickCount());
        long[] next = pingAllowedAt.computeIfAbsent(matchId, id -> new long[FactionSlot.MAX + 1]);
        if (tick < next[slot]) {
            rejected(player, IngressReason.PING_RATE);
            return;
        }
        next[slot] = tick + PING_COOLDOWN;

        var diplomacy = core.queries().diplomacy();
        var from = primary.orElseThrow();
        var ping = new TeamPingPayload.Ping(matchId, seat.slot(), point.x(), point.z());
        for (UUID member : match.roster().members()) {
            if (!match.roster().isConnected(member)) continue;
            var online = server.getPlayerList().getPlayer(member);
            var view = views.wireView(member);
            if (online == null || view == null || !view.origin().current(online, registry)) continue;
            var recipient = view.origin().seat();
            if (recipient == null || recipient.match() != match) continue;
            var faction = recipient.primaryFaction();
            if (faction.isPresent() && diplomacy.allied(from, faction.orElseThrow())) {
                net.send(new Audience.Player(online), new TeamPingPayload(view.epoch(), ping));
            }
        }
    }

    /** A well-formed auxiliary request, before its type-specific permission/rate/state checks. */
    boolean allowAuxiliaryIntent(ServerPlayer player) {
        return takeAuxiliaryIntent(player, IngressReason.AUXILIARY_RATE);
    }

    private boolean takeAuxiliaryIntent(ServerPlayer player, IngressReason reason) {
        if (auxiliaryLimiter.take(player.getUUID(), server.getTickCount(), 1, 0)) return true;
        refused(player, reason);
        return false;
    }

    /** A normal unavailable action is audited without charging the protocol kick budget. */
    void rejected(ServerPlayer player, IngressReason reason) {
        counters.rejected(player.getGameProfile().getName(), reason);
    }

    /** Another handler refused what {@code player} sent: a violation, counted as the gateway's own are. */
    void refused(ServerPlayer player, IngressReason reason) {
        refuse(player, server.getTickCount(), reason);
    }

    private void refuse(ServerPlayer player, long tick, IngressReason reason) {
        if (violation(player.getUUID(), player.getGameProfile().getName(), tick, reason, false)) {
            player.connection.disconnect(Component.literal(TOO_MANY));
        }
    }

    private boolean violation(UUID player, String name, long tick, IngressReason reason, boolean disconnect) {
        counters.violation(name, reason);
        if (!disconnect && !limiter.violation(player, tick)) return false;
        forgetBudgets(player);
        return true;
    }

    /** The units a command names, which the rate limiter counts (security.md): every unit-set command counts. */
    static int handles(Command command) {
        return switch (command) {
            case Move move -> move.units().size();
            case Stop stop -> stop.units().size();
            case Attack attack -> attack.units().size();
            case AttackMove move -> move.units().size();
            case AttackGround ground -> ground.units().size();
            case Follow follow -> follow.units().size();
            case AttackSpread spread -> spread.units().size();
            case SetStance stance -> stance.units().size();
            case Garrison garrison -> garrison.units().size();
            case Capture capture -> capture.units().size();
            case UseAbility use -> use.units().size();
            case FormationMove formation -> formation.units().size();
            case Patrol patrol -> patrol.units().size();
            case Guard guard -> guard.units().size();
            case DeleteUnits delete -> delete.units().size();
            case PlaceWall wall -> wall.builders().size();
            case Ungarrison ungarrison ->
                ungarrison.units().size() == 0
                        ? EVERYONE_INSIDE
                        : ungarrison.units().size();
            case RingBell bell -> EVERYONE_INSIDE; // every worker within reach, as many as a holder takes
            case AllClear clear -> EVERYONE_INSIDE;
            default -> 0;
        };
    }

    /** Counts targets declared by a refused command without consulting match state. */
    private static int feedbackTargets(Command command) {
        return switch (command) {
            case Move move -> move.units().size();
            case Stop stop -> stop.units().size();
            case Attack attack -> attack.units().size();
            case AttackMove move -> move.units().size();
            case AttackGround ground -> ground.units().size();
            case Follow follow -> follow.units().size();
            case AttackSpread spread -> spread.units().size();
            case SetStance stance -> stance.units().size();
            case Garrison garrison -> garrison.units().size();
            case Ungarrison ungarrison -> Math.max(1, ungarrison.units().size());
            case Build build -> build.units().size();
            case Gather gather -> gather.units().size();
            case PlaceBuilding place -> place.builders().size();
            case SetRally rally -> rally.buildings().size();
            case SpawnUnits spawn -> Math.max(0, spawn.count());
            case AllClear ignored -> 1;
            case CancelBuilding ignored -> 1;
            case CancelTrain ignored -> 1;
            case Demolish ignored -> 1;
            case Research ignored -> 1;
            case Reseed ignored -> 1;
            case RingBell ignored -> 1;
            case SetAutoReseed ignored -> 1;
            case Train ignored -> 1;
            case TrainBatch ignored -> 1;
            default -> 0;
        };
    }
}
