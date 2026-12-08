package dev.strategos.mod.server.net;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.client.model.ClientMatchModel;
import dev.strategos.core.content.ScenarioScript;
import dev.strategos.core.content.ScenarioScript.State;
import dev.strategos.core.protocol.ScenarioObjectivesView;
import dev.strategos.core.protocol.ScenarioObjectivesView.ObjectiveView;
import dev.strategos.core.protocol.WireCodec;
import dev.strategos.core.protocol.WireException;
import dev.strategos.core.protocol.WireWriter;
import dev.strategos.mod.server.net.payload.ScenarioObjectivesPayload;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.junit.jupiter.api.Test;

class ScenarioObjectivesWireTest {
    @Test
    void roundTripsWithinTheRegisteredBoundAndRejectsTooManyRowsOrHiddenStates() {
        var view = new ScenarioObjectivesView(
                7,
                321,
                List.of(
                        new ObjectiveView("supply", "pack.supply", State.COMPLETED),
                        new ObjectiveView("rally", "pack.rally", State.ACTIVE)));
        byte[] bytes = WireCodec.encode(ScenarioObjectivesView.WIRE, view);
        assertThat(WireCodec.decode(ScenarioObjectivesView.WIRE, bytes)).isEqualTo(view);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        try {
            var payload = new ScenarioObjectivesPayload(view);
            ScenarioObjectivesPayload.STREAM_CODEC.encode(buffer, payload);
            assertThat(buffer.readableBytes()).isLessThanOrEqualTo(ScenarioObjectivesPayload.SPEC.cap());
            assertThat(ScenarioObjectivesPayload.STREAM_CODEC.decode(buffer)).isEqualTo(payload);
        } finally {
            buffer.release();
        }

        WireWriter count = new WireWriter(16);
        count.writeVarInt(7);
        count.writeVarLong(321);
        count.writeVarInt(ScenarioScript.MAX_OBJECTIVES + 1);
        assertThatThrownBy(() -> WireCodec.decode(ScenarioObjectivesView.WIRE, count.toByteArray()))
                .isInstanceOf(WireException.class);

        bytes[bytes.length - 1] = 0;
        assertThatThrownBy(() -> WireCodec.decode(ScenarioObjectivesView.WIRE, bytes))
                .isInstanceOf(WireException.class);
    }

    @Test
    void clientRejectsStaleMatchAndRevisionAndClearsOnLeaving() {
        var model = new ClientMatchModel();
        var current =
                new ScenarioObjectivesView(7, 4, List.of(new ObjectiveView("supply", "pack.supply", State.ACTIVE)));
        model.accept(current, 7);
        model.accept(new ScenarioObjectivesView(6, 5, List.of()), 7);
        model.accept(new ScenarioObjectivesView(7, 3, List.of()), 7);
        assertThat(model.scenarioObjectives()).isEqualTo(current);
        model.clear();
        assertThat(model.scenarioObjectives()).isNull();
    }
}
