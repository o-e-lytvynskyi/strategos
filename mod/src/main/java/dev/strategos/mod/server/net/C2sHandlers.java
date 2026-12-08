package dev.strategos.mod.server.net;

import dev.strategos.core.protocol.MatchControl;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.match.FullSkirmishes;
import dev.strategos.mod.server.match.LobbyUnavailableException;
import dev.strategos.mod.server.match.MatchRefusedException;
import dev.strategos.mod.server.match.MatchRegistry;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.net.payload.CameraJumpPayload;
import dev.strategos.mod.server.net.payload.CommandsPayload;
import dev.strategos.mod.server.net.payload.DebugSubscribePayload;
import dev.strategos.mod.server.net.payload.FullSetupPayload;
import dev.strategos.mod.server.net.payload.LobbyActionPayload;
import dev.strategos.mod.server.net.payload.LobbyReplyPayload;
import dev.strategos.mod.server.net.payload.MatchControlPayload;
import dev.strategos.mod.server.net.payload.ModeSwitchPayload;
import dev.strategos.mod.server.net.payload.PingPayload;
import dev.strategos.mod.server.net.payload.SkirmishPayload;
import dev.strategos.mod.server.net.payload.TemplateAckPayload;
import dev.strategos.mod.server.net.payload.UiQueryPayload;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.handling.IPayloadHandler;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The handlers of client-to-server payloads, on the server thread. A fault in one is logged and goes no further: it
 * never reaches the network layer, which would disconnect the client, nor the tick (a seated sender's command runs
 * inside its match's fault barrier, T15.2).
 */
public final class C2sHandlers {
    private static final Logger LOG = LoggerFactory.getLogger(C2sHandlers.class);

    private C2sHandlers() {}

    /** {@code handler}, its time counted as our work between ticks when it runs outside one (budget C). */
    public static <P extends CustomPacketPayload> IPayloadHandler<P> timed(IPayloadHandler<P> handler) {
        return (payload, context) -> {
            long start = System.nanoTime();
            try {
                StrategosServer active = StrategosServer.getOrNull();
                if (active != null
                        && context.player() instanceof ServerPlayer player
                        && !active.net().acceptsSender(player, context.connection())) return;
                if (active != null
                        && context.player() instanceof ServerPlayer player
                        && payload instanceof MatchScopedPayload scoped
                        && scoped.decoded()) {
                    boolean globalDebug = payload instanceof DebugSubscribePayload
                            && scoped.epoch() == 0
                            && active.matches().seatOf(player.getUUID()) == null;
                    if (!globalDebug && !active.net().acceptsEpoch(player, scoped.epoch())) return;
                }
                handler.handle(payload, context);
            } catch (RuntimeException failure) {
                LOG.error("Strategos client payload {} failed", payload.type().id(), failure);
            } finally {
                StrategosServer server = StrategosServer.getOrNull();
                if (server != null) {
                    server.betweenTicks().handled(System.nanoTime() - start);
                }
            }
        };
    }

    public static void commands(CommandsPayload payload, IPayloadContext context) {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null || !(context.player() instanceof ServerPlayer player)) {
            return;
        }
        try {
            server.net().commands(player, payload);
        } catch (RuntimeException e) {
            LOG.error("the commands of {} failed", player.getGameProfile().getName(), e);
        }
    }

    /** A client's answer to a template set (DATA-03.6): a mismatch is resent. */
    public static void templateAck(TemplateAckPayload payload, IPayloadContext context) {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null || !(context.player() instanceof ServerPlayer player)) {
            return;
        }
        var message = payload.ack();
        if (message == null) {
            server.net().refused(player, IngressReason.INVALID_TEMPLATE_ACK);
            return;
        }
        if (!server.net().allowAuxiliaryIntent(player)) return;
        try {
            server.templateSync().ack(server, player, message);
        } catch (RuntimeException e) {
            LOG.error("the template ack of {} failed", player.getGameProfile().getName(), e);
        }
    }

    /** A commander's camera jump (CAM-03): checked, queued for the next tick's start, or refused. */
    public static void cameraJump(CameraJumpPayload payload, IPayloadContext context) {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null || !(context.player() instanceof ServerPlayer player)) {
            return;
        }
        var message = payload.jump();
        if (message == null) {
            server.net().refused(player, IngressReason.INVALID_CAMERA_JUMP);
            return;
        }
        if (!server.net().allowAuxiliaryIntent(player)) return;
        MatchRegistry.Seat seat = server.matches().seatOf(player.getUUID());
        if (seat == null
                || !server.commanders()
                        .jump(player, seat.match(), message, server.server().getTickCount())) {
            server.net().rejected(player, IngressReason.CAMERA_REFUSED);
        }
    }

    public static void ping(PingPayload payload, IPayloadContext context) {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null || !(context.player() instanceof ServerPlayer player)) return;
        server.net().ping(player, payload);
    }

    /** A seated player's detail subscription (NET-08), kept by replication within its rate. */
    public static void uiQuery(UiQueryPayload payload, IPayloadContext context) {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null || !(context.player() instanceof ServerPlayer player)) {
            return;
        }
        var message = payload.query();
        if (message == null) {
            server.net().refused(player, IngressReason.INVALID_UI_QUERY);
            return;
        }
        if (!server.net().allowAuxiliaryIntent(player)) return;
        MatchRegistry.Seat seat = server.matches().seatOf(player.getUUID());
        if (seat != null) {
            server.replication().query(player, seat, message, server.server().getTickCount());
        } else {
            server.net().rejected(player, IngressReason.UI_QUERY_UNAVAILABLE);
        }
    }

    /**
     * A seated player's pause, resume or game speed (MATCH-05), for the owner of an unpublished singleplayer world only: a pause stops its match's steps
     * while commands keep coming in, a resume steps it again, and a speed offered sets the server's tick rate, which
     * in singleplayer is this match's alone. A match that is neither running nor paused, or a speed not offered, is
     * ignored.
     */
    public static void matchControl(MatchControlPayload payload, IPayloadContext context) {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null || !(context.player() instanceof ServerPlayer player)) {
            return;
        }
        var message = payload.control();
        if (message == null) {
            server.net().refused(player, IngressReason.INVALID_MATCH_CONTROL);
            return;
        }
        if (!server.net().allowAuxiliaryIntent(player)) return;
        MatchRegistry.Seat seat = server.matches().seatOf(player.getUUID());
        if (rejectObserver(server, player, seat)) return;
        MatchRuntime rt = seat == null ? null : seat.match();
        if (rt == null
                || !MatchControlPolicy.allows(
                        server.server().isSingleplayer(), server.server().isPublished(),
                        server.server().isSingleplayerOwner(player.getGameProfile()), rt.lifecycle())) {
            server.net().rejected(player, IngressReason.MATCH_CONTROL_UNAVAILABLE);
            return;
        }
        MatchControl c = message;
        switch (c.action()) {
            case MatchControl.PAUSE -> {
                if (rt.lifecycle() == MatchLifecycle.RUNNING) {
                    server.matches().pause(rt.id());
                }
            }
            case MatchControl.RESUME -> {
                if (rt.lifecycle() == MatchLifecycle.PAUSED) {
                    server.matches().resume(rt.id());
                }
            }
            default -> {
                if (MatchControl.offered(c.speed())) {
                    server.server().tickRateManager().setTickRate(20 * c.speed());
                }
            }
        }
    }

    /** A seated player's switch to first person or back (CAM-05), checked and applied by the commanders. */
    public static void modeSwitch(ModeSwitchPayload payload, IPayloadContext context) {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null || !(context.player() instanceof ServerPlayer player)) {
            return;
        }
        var message = payload.request();
        if (message == null) {
            server.net().refused(player, IngressReason.INVALID_MODE_SWITCH);
            return;
        }
        if (!server.net().allowAuxiliaryIntent(player)) return;
        MatchRegistry.Seat seat = server.matches().seatOf(player.getUUID());
        if (rejectObserver(server, player, seat)) return;
        if (seat == null
                || !server.commanders()
                        .switchMode(
                                player, seat.match(), message, server.server().getTickCount())) {
            server.net().rejected(player, IngressReason.MODE_REFUSED);
        }
    }

    /**
     * A skirmish from the setup screen (MATCH-02): the integrated server's owner, or an operator; never a player who
     * already sits in a match. A refusal is logged and told to the player.
     */
    public static void skirmish(SkirmishPayload payload, IPayloadContext context) {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null || !(context.player() instanceof ServerPlayer player)) {
            return;
        }
        var message = payload.setup();
        if (message == null) {
            server.net().refused(player, IngressReason.INVALID_SKIRMISH);
            return;
        }
        if (!server.net().allowAuxiliaryIntent(player)) return;
        boolean owner = server.server().isSingleplayerOwner(player.getGameProfile());
        if (!owner && !player.hasPermissions(2)) {
            server.net().rejected(player, IngressReason.SKIRMISH_PERMISSION);
            LOG.warn("{} asked for a skirmish without being the host or an operator", player.getScoreboardName());
            return;
        }
        try {
            server.skirmishes().start(server, message, player);
        } catch (MatchRefusedException e) {
            server.net().rejected(player, IngressReason.SKIRMISH_REFUSED);
            player.sendSystemMessage(Component.literal("[Strategos] skirmish refused: " + e.getMessage()));
        }
    }

    /** Full solo setup, subject to the same connection authentication, quota and permissions as legacy skirmish. */
    public static void fullSetup(FullSetupPayload payload, IPayloadContext context) {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null || !(context.player() instanceof ServerPlayer player)) return;
        var setup = payload.setup();
        if (setup == null) {
            server.net().refused(player, IngressReason.INVALID_SKIRMISH);
            return;
        }
        if (!server.net().allowAuxiliaryIntent(player)) return;
        if (!server.server().isSingleplayerOwner(player.getGameProfile()) && !player.hasPermissions(2)) {
            server.net().rejected(player, IngressReason.SKIRMISH_PERMISSION);
            return;
        }
        try {
            server.fullSkirmishes().start(server, setup, player);
        } catch (MatchRefusedException refused) {
            FullSkirmishes.refuse(server, player, refused.getMessage());
        } catch (RuntimeException failure) {
            LOG.warn("Could not start the configured skirmish for {}", player.getScoreboardName(), failure);
            FullSkirmishes.refuse(server, player, null);
        }
    }

    /** Connection-authenticated lobby ingress: bounded refusals never expose backend exception details. */
    public static void lobby(LobbyActionPayload payload, IPayloadContext context) {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null || !(context.player() instanceof ServerPlayer player)) return;
        if (!server.net().allowLobbyIntent(player)) {
            server.net().send(new Audience.Player(player), new LobbyReplyPayload(LobbyReply.RATE_LIMITED));
            return;
        }
        LobbyAction action = payload.action();
        if (action == null) {
            server.net().refused(player, IngressReason.INVALID_LOBBY_ACTION);
            server.net().send(new Audience.Player(player), new LobbyReplyPayload(LobbyReply.INVALID));
            player.sendSystemMessage(Component.translatable("message.strategos.invalid_lobby_action"));
            return;
        }
        if (rejectObserver(server, player, server.matches().seatOf(player.getUUID()))) {
            server.net().send(new Audience.Player(player), new LobbyReplyPayload(LobbyReply.REFUSED));
            return;
        }
        try {
            server.lobby().accept(player.getUUID(), action);
        } catch (IllegalArgumentException | IllegalStateException refused) {
            if (refused instanceof LobbyUnavailableException) {
                server.net().rejected(player, IngressReason.LOBBY_REFUSED);
            } else {
                server.net().refused(player, IngressReason.LOBBY_REFUSED);
            }
            server.net().send(new Audience.Player(player), new LobbyReplyPayload(LobbyReply.REFUSED));
            player.sendSystemMessage(Component.translatable("message.strategos.lobby_refused"));
        } catch (RuntimeException failure) {
            LOG.error("Lobby intent failed", failure);
            server.net().send(new Audience.Player(player), new LobbyReplyPayload(LobbyReply.ERROR));
            player.sendSystemMessage(Component.translatable("message.strategos.lobby_error"));
        }
    }

    private static boolean rejectObserver(
            StrategosServer server, ServerPlayer player, MatchRegistry.@Nullable Seat seat) {
        if (seat == null || !seat.slot().isAdmin()) return false;
        server.net().rejected(player, IngressReason.OBSERVER);
        return true;
    }

    /** An operator's overlay subscription (PATH-10), for the debug feed to check and keep. */
    public static void debugSubscribe(DebugSubscribePayload payload, IPayloadContext context) {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null || !(context.player() instanceof ServerPlayer player)) {
            return;
        }
        var message = payload.request();
        if (message == null) {
            server.net().refused(player, IngressReason.INVALID_DEBUG_SUBSCRIBE);
            return;
        }
        if (!server.net().allowAuxiliaryIntent(player)) return;
        try {
            server.debug().subscribe(player, message);
        } catch (RuntimeException e) {
            LOG.error(
                    "the debug subscription of {} failed",
                    player.getGameProfile().getName(),
                    e);
        }
    }
}
