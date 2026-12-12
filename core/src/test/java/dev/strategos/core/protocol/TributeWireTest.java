package dev.strategos.core.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.shared.FactionSlot;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** MATCH-11 tribute on the wire (M14 T18): TRIBUTE's id, size and codecs, and its notice kind. */
class TributeWireTest {
    private static final WireCodec<Command> COMMANDS = CommandKinds.DEFAULT.wireCodec();

    @Test
    void tributeIsWireId49AndAnOrdinaryPlayersCommandThatRoundTripsInBothCodecs() {
        var tribute = new Tribute(new FactionSlot(3), new FactionSlot(1), 2, 500);
        assertThat(CommandKinds.DEFAULT.of(tribute).wireId()).isEqualTo(49);
        assertThat(CommandKinds.DEFAULT.of(tribute).id()).isEqualTo("strategos:tribute");
        assertThat(CommandKinds.DEFAULT.of(tribute).adminOnly()).isFalse();
        assertThat(CommandKinds.DEFAULT.byWireId(49)).isSameAs(CommandKinds.TRIBUTE);
        assertThat(CommandKinds.DEFAULT.byWireId(54)).isNull();
        byte[] body = WireCodec.encode(Tribute.WIRE, tribute);
        assertThat(body).hasSizeLessThanOrEqualTo(Tribute.WIRE.maxSize());
        byte[] bytes = WireCodec.encode(COMMANDS, tribute);
        assertThat(WireCodec.decode(COMMANDS, bytes)).isEqualTo(tribute);
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, Arrays.copyOf(bytes, bytes.length - 1)))
                .isInstanceOf(WireException.class);
        var biggest =
                new Tribute(new FactionSlot(0), new FactionSlot(15), FactionState.MAX_RESOURCES, Tribute.MAX_AMOUNT);
        assertThat(WireCodec.encode(Tribute.WIRE, biggest)).hasSizeLessThanOrEqualTo(Tribute.WIRE.maxSize());
        assertThat(WireCodec.decode(COMMANDS, WireCodec.encode(COMMANDS, biggest)))
                .isEqualTo(biggest);
        JsonElement json = CommandKinds.DEFAULT
                .codec()
                .encodeStart(JsonOps.INSTANCE, tribute)
                .getOrThrow();
        assertThat(CommandKinds.DEFAULT.codec().parse(JsonOps.INSTANCE, json).getOrThrow())
                .isEqualTo(tribute);
    }

    @Test
    void anAmountOrResourceAboveTheBoundsIsRefusedOnTheWire() {
        var over = new Tribute(new FactionSlot(0), new FactionSlot(1), 0, Tribute.MAX_AMOUNT + 1);
        byte[] tooMuch = WireCodec.encode(Tribute.WIRE, over);
        assertThatThrownBy(() -> WireCodec.decode(Tribute.WIRE, tooMuch)).isInstanceOf(WireException.class);
        var resource = new Tribute(new FactionSlot(0), new FactionSlot(1), FactionState.MAX_RESOURCES + 1, 1);
        byte[] tooMany = WireCodec.encode(Tribute.WIRE, resource);
        assertThatThrownBy(() -> WireCodec.decode(Tribute.WIRE, tooMany)).isInstanceOf(WireException.class);
    }

    @Test
    void theTributeNoticeKindIsAppendedAtTheEndOfItsWire() {
        NoticeKind[] kinds = NoticeKind.values();
        assertThat(kinds[kinds.length - 1]).isEqualTo(NoticeKind.TRIBUTE);
        assertThat(WireCodec.encode(WireCodecs.NOTICE_KIND, NoticeKind.TRIBUTE)).containsExactly(10);
        assertThat(WireCodec.decode(WireCodecs.NOTICE_KIND, new byte[] {10})).isEqualTo(NoticeKind.TRIBUTE);
    }
}
