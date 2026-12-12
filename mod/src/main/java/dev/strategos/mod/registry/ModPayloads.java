package dev.strategos.mod.registry;

import dev.strategos.mod.server.net.C2sHandlers;
import dev.strategos.mod.server.net.PayloadSpec;
import dev.strategos.mod.server.net.TutorialNetwork;
import dev.strategos.mod.server.net.payload.BuildingMemoryStatePayload;
import dev.strategos.mod.server.net.payload.BuildingStatePayload;
import dev.strategos.mod.server.net.payload.CameraJumpPayload;
import dev.strategos.mod.server.net.payload.CommandsPayload;
import dev.strategos.mod.server.net.payload.DebugFeedPayload;
import dev.strategos.mod.server.net.payload.DebugSubscribePayload;
import dev.strategos.mod.server.net.payload.DepositStatePayload;
import dev.strategos.mod.server.net.payload.FactionStatePayload;
import dev.strategos.mod.server.net.payload.FeedbackPayload;
import dev.strategos.mod.server.net.payload.FullSetupPayload;
import dev.strategos.mod.server.net.payload.FxPayload;
import dev.strategos.mod.server.net.payload.GroupRestorePayload;
import dev.strategos.mod.server.net.payload.LobbyActionPayload;
import dev.strategos.mod.server.net.payload.LobbyReplyPayload;
import dev.strategos.mod.server.net.payload.LobbyStatePayload;
import dev.strategos.mod.server.net.payload.MatchControlPayload;
import dev.strategos.mod.server.net.payload.MatchEventPayload;
import dev.strategos.mod.server.net.payload.MatchJoinPayload;
import dev.strategos.mod.server.net.payload.MatchPresentationPayload;
import dev.strategos.mod.server.net.payload.MatchStatePayload;
import dev.strategos.mod.server.net.payload.ModeSwitchPayload;
import dev.strategos.mod.server.net.payload.PayloadArrived;
import dev.strategos.mod.server.net.payload.PingPayload;
import dev.strategos.mod.server.net.payload.PlayerAuthorityPayload;
import dev.strategos.mod.server.net.payload.RelicStatePayload;
import dev.strategos.mod.server.net.payload.ScenarioObjectivesPayload;
import dev.strategos.mod.server.net.payload.SkirmishPayload;
import dev.strategos.mod.server.net.payload.TeamPingPayload;
import dev.strategos.mod.server.net.payload.TemplateAckPayload;
import dev.strategos.mod.server.net.payload.TemplateSetPayload;
import dev.strategos.mod.server.net.payload.TerritoryPayload;
import dev.strategos.mod.server.net.payload.TutorialRequestPayload;
import dev.strategos.mod.server.net.payload.TutorialStartPayload;
import dev.strategos.mod.server.net.payload.UiQueryPayload;
import dev.strategos.mod.server.net.payload.UnitDetailPayload;
import dev.strategos.mod.server.net.payload.UnitHudPayload;
import dev.strategos.mod.server.net.payload.UnitSummaryPayload;
import dev.strategos.mod.server.net.payload.VisionDeltaPayload;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.jspecify.annotations.Nullable;

/**
 * Every payload of spec §2.7, registered in {@code RegisterPayloadHandlersEvent#registrar} with the protocol version:
 * client-to-server ones with their handlers on the server thread, timed for budget C, server-to-client ones with
 * {@link PayloadArrived}, which the client takes (B5); the dev payloads optional (PayloadRegistrar.java:158). Each has
 * its {@link PayloadSpec}.
 */
public final class ModPayloads {
    /** The payload protocol's version: a client of another version cannot join. */
    public static final String VERSION = "13";

    private ModPayloads() {}

    public static void register(IEventBus modBus) {
        modBus.addListener(RegisterPayloadHandlersEvent.class, ModPayloads::onRegister);
    }

    private static void onRegister(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(VERSION);
        registrar.playToServer(
                CommandsPayload.TYPE, CommandsPayload.STREAM_CODEC, C2sHandlers.timed(C2sHandlers::commands));
        registrar.playToClient(MatchJoinPayload.TYPE, MatchJoinPayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(GroupRestorePayload.TYPE, GroupRestorePayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(
                MatchPresentationPayload.TYPE, MatchPresentationPayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(PlayerAuthorityPayload.TYPE, PlayerAuthorityPayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(MatchStatePayload.TYPE, MatchStatePayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(FeedbackPayload.TYPE, FeedbackPayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(LobbyStatePayload.TYPE, LobbyStatePayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(LobbyReplyPayload.TYPE, LobbyReplyPayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToServer(
                LobbyActionPayload.TYPE, LobbyActionPayload.STREAM_CODEC, C2sHandlers.timed(C2sHandlers::lobby));
        registrar.playToClient(TemplateSetPayload.TYPE, TemplateSetPayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(UnitSummaryPayload.TYPE, UnitSummaryPayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(UnitHudPayload.TYPE, UnitHudPayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(FactionStatePayload.TYPE, FactionStatePayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(
                BuildingMemoryStatePayload.TYPE, BuildingMemoryStatePayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(BuildingStatePayload.TYPE, BuildingStatePayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(
                ScenarioObjectivesPayload.TYPE, ScenarioObjectivesPayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(DepositStatePayload.TYPE, DepositStatePayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(RelicStatePayload.TYPE, RelicStatePayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(UnitDetailPayload.TYPE, UnitDetailPayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(FxPayload.TYPE, FxPayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(MatchEventPayload.TYPE, MatchEventPayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(TeamPingPayload.TYPE, TeamPingPayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToServer(PingPayload.TYPE, PingPayload.STREAM_CODEC, C2sHandlers.timed(C2sHandlers::ping));
        registrar.playToClient(VisionDeltaPayload.TYPE, VisionDeltaPayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToClient(TerritoryPayload.TYPE, TerritoryPayload.STREAM_CODEC, PayloadArrived::post);
        registrar.playToServer(
                UiQueryPayload.TYPE, UiQueryPayload.STREAM_CODEC, C2sHandlers.timed(C2sHandlers::uiQuery));
        registrar.playToServer(
                TemplateAckPayload.TYPE, TemplateAckPayload.STREAM_CODEC, C2sHandlers.timed(C2sHandlers::templateAck));
        registrar.playToServer(
                CameraJumpPayload.TYPE, CameraJumpPayload.STREAM_CODEC, C2sHandlers.timed(C2sHandlers::cameraJump));
        registrar.playToServer(
                ModeSwitchPayload.TYPE, ModeSwitchPayload.STREAM_CODEC, C2sHandlers.timed(C2sHandlers::modeSwitch));
        registrar.playToServer(
                SkirmishPayload.TYPE, SkirmishPayload.STREAM_CODEC, C2sHandlers.timed(C2sHandlers::skirmish));
        registrar.playToServer(
                FullSetupPayload.TYPE, FullSetupPayload.STREAM_CODEC, C2sHandlers.timed(C2sHandlers::fullSetup));
        registrar.playToServer(
                MatchControlPayload.TYPE,
                MatchControlPayload.STREAM_CODEC,
                C2sHandlers.timed(C2sHandlers::matchControl));
        registrar.playToServer(
                TutorialRequestPayload.TYPE,
                TutorialRequestPayload.STREAM_CODEC,
                C2sHandlers.timed(TutorialNetwork::request));
        registrar.playToClient(TutorialStartPayload.TYPE, TutorialStartPayload.STREAM_CODEC, PayloadArrived::post);
        // The dev payloads (PATH-10): a client or server without them still connects.
        PayloadRegistrar optional = registrar.optional();
        optional.playToServer(
                DebugSubscribePayload.TYPE,
                DebugSubscribePayload.STREAM_CODEC,
                C2sHandlers.timed(C2sHandlers::debugSubscribe));
        optional.playToClient(DebugFeedPayload.TYPE, DebugFeedPayload.STREAM_CODEC, PayloadArrived::post);
    }

    /** Every registered payload's spec. */
    public static List<PayloadSpec> specs() {
        return List.of(
                CommandsPayload.SPEC,
                MatchJoinPayload.SPEC,
                GroupRestorePayload.SPEC,
                PlayerAuthorityPayload.SPEC,
                MatchPresentationPayload.SPEC,
                MatchStatePayload.SPEC,
                FeedbackPayload.SPEC,
                TemplateSetPayload.SPEC,
                UnitSummaryPayload.SPEC,
                UnitHudPayload.SPEC,
                FactionStatePayload.SPEC,
                BuildingMemoryStatePayload.SPEC,
                BuildingStatePayload.SPEC,
                DepositStatePayload.SPEC,
                RelicStatePayload.SPEC,
                ScenarioObjectivesPayload.SPEC,
                UnitDetailPayload.SPEC,
                FxPayload.SPEC,
                MatchEventPayload.SPEC,
                VisionDeltaPayload.SPEC,
                TerritoryPayload.SPEC,
                UiQueryPayload.SPEC,
                TemplateAckPayload.SPEC,
                CameraJumpPayload.SPEC,
                PingPayload.SPEC,
                TeamPingPayload.SPEC,
                ModeSwitchPayload.SPEC,
                MatchControlPayload.SPEC,
                SkirmishPayload.SPEC,
                FullSetupPayload.SPEC,
                TutorialRequestPayload.SPEC,
                TutorialStartPayload.SPEC,
                LobbyActionPayload.SPEC,
                LobbyStatePayload.SPEC,
                LobbyReplyPayload.SPEC,
                DebugSubscribePayload.SPEC,
                DebugFeedPayload.SPEC);
    }

    public static @Nullable PayloadSpec spec(ResourceLocation id) {
        for (PayloadSpec spec : specs()) {
            if (spec.id().equals(id)) {
                return spec;
            }
        }
        return null;
    }
}
