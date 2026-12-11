package dev.strategos.core.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** ECO-13 on the wire (M14 T17): the Trade command's id, size and round trips in both codecs. */
class TradeWireTest {
    private static final WireCodec<Command> COMMANDS = CommandKinds.DEFAULT.wireCodec();

    @Test
    void tradeIsWireId47AndAnOrdinaryPlayersCommandThatRoundTripsInBothCodecs() {
        var trade = new Trade(UnitSet.of(0x100005, 0x100007, 0x100009), 0x200003, QueueMode.QUEUE);
        assertThat(CommandKinds.DEFAULT.of(trade).wireId()).isEqualTo(47);
        assertThat(CommandKinds.DEFAULT.of(trade).id()).isEqualTo("strategos:trade");
        assertThat(CommandKinds.DEFAULT.of(trade).adminOnly()).isFalse();
        assertThat(CommandKinds.DEFAULT.byWireId(47)).isSameAs(CommandKinds.TRADE);
        assertThat(WireCodec.encode(Trade.WIRE, trade).length).isLessThanOrEqualTo(Trade.WIRE.maxSize());
        assertThat(WireCodec.decode(COMMANDS, WireCodec.encode(COMMANDS, trade)))
                .isEqualTo(trade);
        byte[] bytes = WireCodec.encode(COMMANDS, trade);
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, Arrays.copyOf(bytes, bytes.length - 1)))
                .isInstanceOf(WireException.class);
    }
}
