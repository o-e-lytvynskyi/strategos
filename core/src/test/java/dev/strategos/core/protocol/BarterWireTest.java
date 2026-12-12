package dev.strategos.core.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.shared.FactionSlot;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** ECO-13 on the wire (M14 T16): the Barter command's id, size and round trips, and the prices of a faction state. */
class BarterWireTest {
    private static final WireCodec<Command> COMMANDS = CommandKinds.DEFAULT.wireCodec();

    @Test
    void barterIsWireId46AndAnOrdinaryPlayersCommandThatRoundTripsInBothCodecs() {
        var barter = new Barter(new FactionSlot(2), 3, 1, Barter.MAX_LOTS);
        assertThat(CommandKinds.DEFAULT.of(barter).wireId()).isEqualTo(46);
        assertThat(CommandKinds.DEFAULT.of(barter).id()).isEqualTo("strategos:barter");
        assertThat(CommandKinds.DEFAULT.of(barter).adminOnly()).isFalse();
        assertThat(CommandKinds.DEFAULT.byWireId(46)).isSameAs(CommandKinds.BARTER);
        assertThat(WireCodec.encode(Barter.WIRE, barter).length).isLessThanOrEqualTo(Barter.WIRE.maxSize());
        assertThat(WireCodec.decode(COMMANDS, WireCodec.encode(COMMANDS, barter)))
                .isEqualTo(barter);
        byte[] bytes = WireCodec.encode(COMMANDS, barter);
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, Arrays.copyOf(bytes, bytes.length - 1)))
                .isInstanceOf(WireException.class);
    }

    @Test
    void aBarterWhoseFieldsAreBeyondTheLimitsDoesNotDecode() {
        WireWriter out = new WireWriter();
        out.writeShort(46);
        WireCodecs.FACTION_SLOT.write(out, new FactionSlot(0));
        out.writeVarInt(0).writeVarInt(1).writeVarInt(Barter.MAX_LOTS + 1);
        byte[] lots = out.toByteArray();
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, lots)).isInstanceOf(WireException.class);
        WireWriter wide = new WireWriter();
        wide.writeShort(46);
        WireCodecs.FACTION_SLOT.write(wide, new FactionSlot(0));
        wide.writeVarInt(FactionState.MAX_RESOURCES + 1).writeVarInt(1).writeVarInt(1);
        byte[] resource = wide.toByteArray();
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, resource)).isInstanceOf(WireException.class);
    }

    @Test
    void theFactionStateCarriesItsPricesWithinItsSizeAndNoneForAFactionThatNeverBartered() {
        FactionState none = state(List.of());
        assertThat(WireCodec.decode(FactionState.WIRE, WireCodec.encode(FactionState.WIRE, none)))
                .isEqualTo(none);
        FactionState priced = state(List.of(980, 1_020, 4_000, 250));
        byte[] bytes = WireCodec.encode(FactionState.WIRE, priced);
        assertThat(bytes.length).isLessThanOrEqualTo(FactionState.WIRE.maxSize());
        assertThat(WireCodec.decode(FactionState.WIRE, bytes)).isEqualTo(priced);
        assertThat(priced.sameAs(none)).as("a price change is a change").isFalse();
        assertThat(priced.sameAs(state(List.of(980, 1_020, 4_000, 250)))).isTrue();
        assertThatThrownBy(() -> state(List.of(980, 1_020)))
                .as("prices for some of the resources only")
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static FactionState state(List<Integer> prices) {
        return new FactionState(
                1,
                0,
                5,
                List.of(1L, 2L, 3L, 4L),
                List.of(0L, 0L, 0L, 0L),
                List.of(0L, 0L, 0L, 0L),
                1,
                10,
                0,
                List.of(0, 0, 0, 0),
                List.of(),
                0,
                prices);
    }
}
