package dev.strategos.mod.client.net;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Feedback;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.TemplateAck;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.client.menu.ClientLobby;
import dev.strategos.mod.client.territory.BorderRenderer;
import dev.strategos.mod.server.net.MatchScopedPayload;
import dev.strategos.mod.server.net.payload.BuildingMemoryStatePayload;
import dev.strategos.mod.server.net.payload.BuildingStatePayload;
import dev.strategos.mod.server.net.payload.DebugFeedPayload;
import dev.strategos.mod.server.net.payload.DebugSubscribePayload;
import dev.strategos.mod.server.net.payload.DepositStatePayload;
import dev.strategos.mod.server.net.payload.FactionStatePayload;
import dev.strategos.mod.server.net.payload.FeedbackPayload;
import dev.strategos.mod.server.net.payload.FxPayload;
import dev.strategos.mod.server.net.payload.GroupRestorePayload;
import dev.strategos.mod.server.net.payload.LobbyReplyPayload;
import dev.strategos.mod.server.net.payload.LobbyStatePayload;
import dev.strategos.mod.server.net.payload.MatchEventPayload;
import dev.strategos.mod.server.net.payload.MatchJoinPayload;
import dev.strategos.mod.server.net.payload.MatchPresentationPayload;
import dev.strategos.mod.server.net.payload.MatchStatePayload;
import dev.strategos.mod.server.net.payload.PayloadArrived;
import dev.strategos.mod.server.net.payload.PlayerAuthorityPayload;
import dev.strategos.mod.server.net.payload.RelicStatePayload;
import dev.strategos.mod.server.net.payload.ScenarioObjectivesPayload;
import dev.strategos.mod.server.net.payload.TeamPingPayload;
import dev.strategos.mod.server.net.payload.TemplateAckPayload;
import dev.strategos.mod.server.net.payload.TemplateSetPayload;
import dev.strategos.mod.server.net.payload.TerritoryPayload;
import dev.strategos.mod.server.net.payload.TutorialStartPayload;
import dev.strategos.mod.server.net.payload.UnitDetailPayload;
import dev.strategos.mod.server.net.payload.UnitHudPayload;
import dev.strategos.mod.server.net.payload.UnitSummaryPayload;
import dev.strategos.mod.server.net.payload.VisionDeltaPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-to-client payloads on the client (spec §2.7): the match this player joined and its state go to the client's
 * holder, and so does the debug feed; feedback is logged until the command card (M2) shows it. And the client's one
 * sender: rule B6 keeps {@code PacketDistributor} to the server's gateway, so the client sends on its connection.
 */
public final class ClientPayloads {
    private static final Logger LOG = LoggerFactory.getLogger(ClientPayloads.class);

    private ClientPayloads() {}

    public static void onPayload(PayloadArrived event) {
        switch (event.payload()) {
            case TutorialStartPayload p -> TutorialClient.begin(p);
            case MatchJoinPayload p -> StrategosClient.match(p.epoch(), p.join());
            case GroupRestorePayload p -> StrategosClient.rts().restoreGroups(p.frame());
            case TeamPingPayload p -> StrategosClient.teamPings().accept(p);
            case MatchPresentationPayload p -> StrategosClient.presentation(p.presentation());
            case PlayerAuthorityPayload p -> StrategosClient.authority(p.authority());
            case LobbyStatePayload p -> ClientLobby.accept(p.state());
            case LobbyReplyPayload p -> ClientLobby.reply(p.reply());
            case MatchStatePayload p -> StrategosClient.state(p.state());
            case FeedbackPayload p -> {
                LOG.info("feedback: {}", p.message());
                StrategosClient.hud().feedback(p.message());
                if (p.message() instanceof Feedback f) {
                    StrategosClient.sounds().feedback(f);
                }
            }
            case FxPayload p -> {
                MatchJoin join = StrategosClient.match();
                if (join != null) {
                    StrategosClient.sounds().accept(p.fx(), join);
                }
            }
            case DebugFeedPayload p -> StrategosClient.debug().accept(p.message());
            case TemplateSetPayload p -> templates(p);
            case UnitSummaryPayload p -> {
                MatchJoin join = StrategosClient.match();
                if (join != null) {
                    StrategosClient.model().accept(p.summary(), join.matchId());
                }
            }
            case UnitHudPayload p -> {
                MatchJoin join = StrategosClient.match();
                if (join != null) {
                    StrategosClient.model().accept(p.hud(), join.matchId());
                }
            }
            case MatchEventPayload p -> {
                MatchJoin join = StrategosClient.match();
                if (join != null) {
                    StrategosClient.model().accept(p.news(), join.matchId());
                }
            }
            case BuildingMemoryStatePayload p -> {
                MatchJoin join = StrategosClient.match();
                if (join != null) StrategosClient.model().accept(p.state(), join.matchId());
            }
            case BuildingStatePayload p -> {
                MatchJoin join = StrategosClient.match();
                if (join != null) {
                    StrategosClient.model().accept(p.state(), join.matchId());
                }
            }
            case ScenarioObjectivesPayload p -> {
                MatchJoin join = StrategosClient.match();
                if (join != null) StrategosClient.model().accept(p.view(), join.matchId());
            }
            case DepositStatePayload p -> {
                MatchJoin join = StrategosClient.match();
                if (join != null) {
                    StrategosClient.model().accept(p.state(), join.matchId());
                }
            }
            case RelicStatePayload p -> {
                MatchJoin join = StrategosClient.match();
                if (join != null) {
                    StrategosClient.model().accept(p.state(), join.matchId());
                }
            }
            case FactionStatePayload p -> {
                MatchJoin join = StrategosClient.match();
                if (join != null) {
                    StrategosClient.model().accept(p.state(), join.matchId());
                }
            }
            case UnitDetailPayload p -> {
                MatchJoin join = StrategosClient.match();
                if (join != null) {
                    StrategosClient.model().accept(p.detail(), join.matchId());
                }
            }
            case VisionDeltaPayload p -> {
                MatchJoin join = StrategosClient.match();
                if (join != null) {
                    StrategosClient.model().acceptVision(p.delta(), join.matchId());
                }
            }
            case TerritoryPayload p -> {
                MatchJoin join = StrategosClient.match();
                if (join != null) {
                    var territory = StrategosClient.model().territory();
                    int before = territory.version();
                    StrategosClient.model().acceptTerritory(p.update(), join.matchId());
                    if (territory.version() != before) {
                        BorderRenderer.territoryChanged(territory, join); // TERR-03: the borders' sections rebuild
                    }
                }
            }
            default -> LOG.debug("unhandled payload {}", event.payload().type().id());
        }
    }

    /**
     * The server's template set (DATA-03.6): decoded and kept, then acknowledged with the SHA-256 of what this client
     * decoded; a set that does not decode is acknowledged with zeros, so the server sends it again.
     */
    static void templates(TemplateSetPayload payload) {
        byte[] sha = new byte[TemplateAck.SHA_BYTES];
        try {
            TemplateSet set = payload.view().toSet();
            StrategosClient.templates(set);
            sha = set.sha();
        } catch (IllegalArgumentException e) {
            LOG.error("the server's template set does not decode", e);
        }
        toServer(new TemplateAckPayload(new TemplateAck(sha)));
    }

    /** Sends {@code payload} to the server if the connection has its channel; false when it has none. */
    public static boolean toServer(CustomPacketPayload payload) {
        if (payload instanceof MatchScopedPayload scoped && scoped.epoch() == 0) {
            long epoch = StrategosClient.epoch();
            if (epoch == 0 && !(payload instanceof DebugSubscribePayload)) return false;
            if (epoch != 0) payload = scoped.withEpoch(epoch);
        }
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (connection == null || !connection.hasChannel(payload)) {
            return false;
        }
        connection.send(payload);
        return true;
    }
}
