package dev.strategos.mod.server.net;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.Victory;
import dev.strategos.mod.registry.ModPayloads;
import dev.strategos.mod.server.net.payload.FullSetupPayload;
import dev.strategos.mod.server.net.payload.SkirmishPayload;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.junit.jupiter.api.Test;

class FullSetupPayloadTest {
    @Test
    void streamCodecAcceptsEveryAiChoiceAndRejectsUnknownWireCodes() {
        var defaults = FullSetup.DEFAULTS;
        List<String> personalities = List.of("", "balanced", "aggressive", "defensive", "economic");
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        try {
            for (var level : SkirmishSetup.Level.values()) {
                for (String personality : personalities) {
                    var choice = new FullSetup.AiChoice(
                            level, Optional.of(personality).filter(id -> !id.isEmpty()));
                    var payload = new FullSetupPayload(new FullSetup(
                            defaults.base(),
                            defaults.mapKind(),
                            defaults.size(),
                            defaults.seed(),
                            defaults.players(),
                            defaults.victory(),
                            defaults.teams(),
                            List.of(choice)));
                    FullSetupPayload.STREAM_CODEC.encode(buf, payload);
                    assertThat(FullSetupPayload.STREAM_CODEC.decode(buf)).isEqualTo(payload);
                    assertThat(buf.readableBytes()).isZero();
                    buf.clear();
                }
            }
            var payload = new FullSetupPayload(defaults);
            for (int offset : List.of(1, 2)) {
                FullSetupPayload.STREAM_CODEC.encode(buf, payload);
                buf.setByte(buf.writerIndex() - offset, 5);
                assertThat(FullSetupPayload.STREAM_CODEC.decode(buf).setup()).isNull();
                assertThat(buf.readableBytes()).isZero();
                buf.clear();
            }
        } finally {
            buf.release();
        }
    }

    @Test
    void boundedFullSetupUsesItsOwnRegisteredClientIntent() {
        var base = new SkirmishSetup(
                SkirmishSetup.TEAM_SKIRMISH,
                SkirmishSetup.Level.HARD,
                SkirmishSetup.StartResources.HIGH,
                125,
                SkirmishSetup.Visibility.EXPLORED,
                List.of(CivId.DEFAULT),
                false);
        var setup = new FullSetup(
                base,
                FullSetup.MapKind.HIGHLANDS,
                512,
                Long.MIN_VALUE,
                4,
                Victory.CIVIC_CENTRE,
                List.of(1, 0, 1, 0),
                List.of(
                        new FullSetup.AiChoice(SkirmishSetup.Level.HARD, Optional.of("aggressive")),
                        new FullSetup.AiChoice(SkirmishSetup.Level.NORMAL, Optional.of("defensive")),
                        new FullSetup.AiChoice(SkirmishSetup.Level.EASY, Optional.empty())));
        var payload = new FullSetupPayload(setup);
        assertThat(FullSetupPayload.TYPE.id()).isNotEqualTo(SkirmishPayload.TYPE.id());
        assertThat(ModPayloads.spec(FullSetupPayload.TYPE.id())).isEqualTo(FullSetupPayload.SPEC);
        assertThat(FullSetupPayload.SPEC.toClient()).isFalse();
        assertThat(FullSetupPayload.SPEC.audiences()).isEmpty();
        assertThat(FullSetupPayload.SPEC.cap()).isEqualTo(FullSetup.WIRE.maxSize());

        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        try {
            FullSetupPayload.STREAM_CODEC.encode(buf, payload);
            assertThat(buf.readableBytes()).isLessThanOrEqualTo(FullSetupPayload.SPEC.cap());
            assertThat(FullSetupPayload.STREAM_CODEC.decode(buf)).isEqualTo(payload);
            assertThat(buf.readableBytes()).isZero();

            FullSetupPayload.STREAM_CODEC.encode(buf, payload);
            buf.writeByte(0);
            assertThat(FullSetupPayload.STREAM_CODEC.decode(buf).setup()).isNull();
            assertThat(buf.readableBytes()).isZero();

            buf.writeZero(FullSetupPayload.SPEC.cap() + 1);
            var refused = FullSetupPayload.STREAM_CODEC.decode(buf);
            assertThat(refused.setup()).isNull();
            assertThat(buf.readableBytes()).isZero();
            assertThatThrownBy(() -> FullSetupPayload.STREAM_CODEC.encode(buf, refused))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            buf.release();
        }
    }
}
