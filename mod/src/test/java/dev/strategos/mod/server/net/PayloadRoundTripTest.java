package dev.strategos.mod.server.net;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.CommandBatch;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.DebugFeedMsg;
import dev.strategos.core.protocol.DebugLayer;
import dev.strategos.core.protocol.DebugSubscribe;
import dev.strategos.core.protocol.FactionPresentation;
import dev.strategos.core.protocol.Feedback;
import dev.strategos.core.protocol.Fx;
import dev.strategos.core.protocol.FxKind;
import dev.strategos.core.protocol.Limits;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.MatchPresentation;
import dev.strategos.core.protocol.MatchStateMsg;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.protocol.NoticeMsg;
import dev.strategos.core.protocol.PlayerAuthority;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.TerritoryUpdate;
import dev.strategos.core.protocol.UnitDetail;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.UnitSummary;
import dev.strategos.core.protocol.WireCodec;
import dev.strategos.core.protocol.WireWriter;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TerritoryGrid;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.territory.TerritoryUpdates;
import dev.strategos.mod.server.net.payload.CommandsPayload;
import dev.strategos.mod.server.net.payload.DebugFeedPayload;
import dev.strategos.mod.server.net.payload.DebugSubscribePayload;
import dev.strategos.mod.server.net.payload.FeedbackPayload;
import dev.strategos.mod.server.net.payload.FxPayload;
import dev.strategos.mod.server.net.payload.GroupRestorePayload;
import dev.strategos.mod.server.net.payload.MatchJoinPayload;
import dev.strategos.mod.server.net.payload.MatchPresentationPayload;
import dev.strategos.mod.server.net.payload.MatchStatePayload;
import dev.strategos.mod.server.net.payload.PlayerAuthorityPayload;
import dev.strategos.mod.server.net.payload.TeamPingPayload;
import dev.strategos.mod.server.net.payload.TerritoryPayload;
import dev.strategos.mod.server.net.payload.UnitDetailPayload;
import dev.strategos.mod.server.net.payload.UnitSummaryPayload;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.junit.jupiter.api.Test;

/**
 * NET-01.1 (spec §7.3): every payload round-trips through its stream codec with no byte left and stays within its
 * type's cap; a batch the server cannot read arrives as a refusal, with every byte consumed, never as an error.
 */
class PayloadRoundTripTest {
    @Test
    void everyPayloadRoundTripsWithinItsCap() {
        Move move = Move.replace(UnitSet.of(5, 9), new Vec2d(10.5, 20.5));
        roundTrip(
                CommandsPayload.STREAM_CODEC,
                CommandsPayload.of(new CommandBatch(3, List.of(move))),
                Limits.BATCH_BYTES);
        roundTrip(
                MatchJoinPayload.STREAM_CODEC,
                new MatchJoinPayload(
                        new MatchJoin(1, 100, -60, -200, 48, 48, -64, 319, 2, new PlayerSlot(0), "{\"a\":1}")),
                MatchJoinPayload.SPEC.cap());
        roundTrip(
                MatchJoinPayload.STREAM_CODEC,
                new MatchJoinPayload(new MatchJoin(
                        1,
                        100,
                        -60,
                        -200,
                        48,
                        48,
                        -64,
                        319,
                        2,
                        new PlayerSlot(0),
                        "{}",
                        List.of("strategos:default", "t:lean"))),
                MatchJoinPayload.SPEC.cap());
        roundTrip(
                MatchStatePayload.STREAM_CODEC,
                new MatchStatePayload(new MatchStateMsg(1, MatchStateMsg.Lifecycle.PAUSED, 77)),
                MatchStatePayload.SPEC.cap());
        roundTrip(
                FeedbackPayload.STREAM_CODEC,
                new FeedbackPayload(new Feedback(9, CommandOutcome.PARTIAL, RejectReason.NOT_OWNER, 1, 2)),
                FeedbackPayload.SPEC.cap());
        roundTrip(
                FeedbackPayload.STREAM_CODEC,
                new FeedbackPayload(new NoticeMsg(NoticeKind.STUCK, 12345, "boxed in")),
                FeedbackPayload.SPEC.cap());
        assertThat(MatchStatePayload.SPEC.cap()).isLessThanOrEqualTo(1056); // results 1024, looks 21 (TECH-03)
        assertThat(FeedbackPayload.SPEC.cap()).isLessThanOrEqualTo(1024);
        roundTrip(
                PlayerAuthorityPayload.STREAM_CODEC,
                new PlayerAuthorityPayload(new PlayerAuthority(1, new PlayerSlot(0), 3, 0, 1, 3)),
                PlayerAuthorityPayload.SPEC.cap());
        roundTrip(
                MatchPresentationPayload.STREAM_CODEC,
                new MatchPresentationPayload(new MatchPresentation(
                        1,
                        1,
                        FactionPresentation.legacy(2),
                        List.of(new MatchPresentation.Participant(new PlayerSlot(0), 0, "host", true)))),
                MatchPresentationPayload.SPEC.cap());
        var ping = new TeamPingPayload(7, new TeamPingPayload.Ping(1, new PlayerSlot(15), 256, 512));
        roundTrip(TeamPingPayload.STREAM_CODEC, ping, TeamPingPayload.SPEC.cap());
        assertThat(TeamPingPayload.SPEC.audiences()).containsExactly(Audience.Kind.PLAYER);
        assertThat(NetGateway.size(ping)).isEqualTo(21);
        var restoration = new GroupRestorePayload(new GroupRestoreFrame(7, 1, List.of(1048576)));
        roundTrip(GroupRestorePayload.STREAM_CODEC, restoration, GroupRestorePayload.SPEC.cap());
        assertThat(GroupRestorePayload.SPEC.audiences()).containsExactly(Audience.Kind.PLAYER);
        assertThat(NetGateway.size(restoration))
                .isEqualTo(WireCodec.encode(GroupRestoreFrame.WIRE, restoration.frame()).length);
        assertThat(MatchPresentationPayload.SPEC.cap()).isLessThanOrEqualTo(4096);
        assertThat(MatchJoinPayload.SPEC.cap()).isLessThanOrEqualTo(4096);
    }

    /** UNIT-10: {@code unit_detail} with a unit's cooldowns round-trips through its stream codec within its cap. */
    @Test
    void aUnitDetailWithCooldownsRoundTripsWithinItsCap() {
        UnitDetail detail = new UnitDetail(
                1,
                99,
                List.of(new UnitDetail.Unit(
                        5,
                        2,
                        1,
                        100f,
                        200f,
                        0.34f,
                        List.of(),
                        -1,
                        0,
                        UnitDetail.NO_TARGET,
                        UnitDetail.NO_STANCE,
                        List.of(new UnitDetail.Cooldown(0, 600)))));
        roundTrip(UnitDetailPayload.STREAM_CODEC, new UnitDetailPayload(detail), UnitDetailPayload.SPEC.cap());
        assertThat(UnitDetailPayload.SPEC.cap()).isEqualTo(UnitDetail.WIRE.maxSize());
    }

    /** ORD-06: {@code unit_summary} with a formation id on some units round-trips through its stream codec within its cap. */
    @Test
    void aUnitSummaryWithFormationsRoundTripsWithinItsCap() {
        UnitSummary summary = new UnitSummary(
                1,
                99,
                List.of(
                        UnitSummary.Entry.at(3, 0, 2, 1, 10.5, 20.25, 12),
                        UnitSummary.Entry.at(4, 0, 2, 0, 11, 20, 12),
                        UnitSummary.Entry.at(9, 0, 2, 0, 12, 20, 0, true),
                        UnitSummary.Entry.at(7, 0, 5, 0, 40, 41, 0),
                        UnitSummary.Entry.at(2, 1, 2, 0, 90, 41, 0)));
        roundTrip(UnitSummaryPayload.STREAM_CODEC, new UnitSummaryPayload(summary), UnitSummaryPayload.SPEC.cap());
        assertThat(UnitSummaryPayload.SPEC.cap()).isEqualTo(UnitSummary.WIRE.maxSize());
    }

    /** PATH-10's dev payloads (spec §2.7): {@code debug_subscribe} within 64 B, {@code debug_feed} within 64 KiB. */
    @Test
    void theDevPayloadsRoundTripWithinTheirCaps() {
        roundTrip(
                DebugSubscribePayload.STREAM_CODEC,
                new DebugSubscribePayload(new DebugSubscribe(DebugLayer.ALL, 48)),
                DebugSubscribePayload.SPEC.cap());
        DebugFeedMsg.Origin origin = new DebugFeedMsg.Origin(-1_000, 60, 2_000);
        roundTrip(
                DebugFeedPayload.STREAM_CODEC,
                new DebugFeedPayload(new DebugFeedMsg(
                        DebugLayer.COMPONENTS,
                        7,
                        new DebugFeedMsg.Cells(origin, 2, 3, List.of(new DebugFeedMsg.Cell(255, 64, 70_000))))),
                DebugFeedPayload.SPEC.cap());
        roundTrip(
                DebugFeedPayload.STREAM_CODEC,
                new DebugFeedPayload(new DebugFeedMsg(
                        DebugLayer.PATHS,
                        7,
                        new DebugFeedMsg.Paths(
                                origin,
                                List.of(new DebugFeedMsg.PathLine(
                                        42,
                                        1,
                                        true,
                                        List.of(
                                                new DebugFeedMsg.Point(8, 16, 8),
                                                new DebugFeedMsg.Point(-24, 32, 400))))))),
                DebugFeedPayload.SPEC.cap());
        assertThat(DebugSubscribePayload.SPEC.cap()).isLessThanOrEqualTo(64);
        assertThat(DebugFeedPayload.SPEC.cap()).isLessThanOrEqualTo(64 * 1024);
    }

    @Test
    void aTerritoryPayloadRoundTripsWithinItsCap() {
        TerritoryGrid grid = new TerritoryGrid(40, 30);
        grid.set(5, (byte) 0x41);
        grid.set(700, (byte) 2);
        for (TerritoryUpdate part : TerritoryUpdates.encode(3, 99, 1, null, grid)) {
            roundTrip(TerritoryPayload.STREAM_CODEC, new TerritoryPayload(part), TerritoryPayload.SPEC.cap());
        }
        assertThat(TerritoryPayload.SPEC.cap()).isEqualTo(TerritoryUpdate.CAP);
        assertThat(TerritoryPayload.SPEC.id().getPath()).isEqualTo("territory");
    }

    @Test
    void anUnreadableBatchArrivesAsARefusal() {
        byte[] thirtyThree =
                new WireWriter().writeLong(1).writeVarInt(0).writeVarInt(33).toByteArray();
        CommandsPayload malformed = read(thirtyThree);
        assertThat(malformed.ok()).isFalse();
        assertThat(malformed.problem()).isNotEmpty();

        CommandsPayload oversized = read(new byte[Limits.BATCH_BYTES + 100]);
        assertThat(oversized.ok()).isFalse();
        assertThat(oversized.problem()).contains("above the framed batch's 4104");
    }

    private static CommandsPayload read(byte[] bytes) {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(
                Unpooled.wrappedBuffer(bytes), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        try {
            CommandsPayload payload = CommandsPayload.STREAM_CODEC.decode(buf);
            assertThat(buf.readableBytes()).as("bytes left unread").isZero();
            return payload;
        } finally {
            buf.release();
        }
    }

    /** CMB-04: a payload of shot events, a full 64, round-trips through the real codec within the type's cap. */
    @Test
    void aShotFxPayloadRoundTripsWithinItsCap() {
        List<Fx.Event> events = new java.util.ArrayList<>();
        for (int k = 0; k < Fx.MAX_EVENTS; k++) {
            events.add(Fx.Event.shot(
                    k % 2 == 0 ? FxKind.SHOT_LAUNCH : FxKind.SHOT_IMPACT,
                    12.5 + k,
                    -3.25,
                    200,
                    8_000,
                    90.125,
                    7_000.5,
                    Fx.MAX_FLIGHT_TICKS - k));
        }
        roundTrip(FxPayload.STREAM_CODEC, new FxPayload(new Fx(7, events)), FxPayload.SPEC.cap());
    }

    private static <P> void roundTrip(StreamCodec<RegistryFriendlyByteBuf, P> codec, P payload, int cap) {
        RegistryFriendlyByteBuf buf =
                new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        try {
            codec.encode(buf, payload);
            assertThat(buf.readableBytes()).as("%s within its cap", payload).isLessThanOrEqualTo(cap);
            assertThat(codec.decode(buf)).isEqualTo(payload);
            assertThat(buf.readableBytes()).as("bytes left after %s", payload).isZero();
        } finally {
            buf.release();
        }
    }
}
