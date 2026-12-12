package dev.strategos.core.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.shared.PlayerSlot;
import org.junit.jupiter.api.Test;

/** MATCH-11 (M14 T18 slice B): an authority's open flag and the viewer's own stance masks, and their wire cost. */
class OpenAuthorityWireTest {
    private static final PlayerSlot P1 = new PlayerSlot(1);

    @Test
    void lockedAndLegacyAuthorityKeepTheirWireShapeByteForByte() {
        var locked = new PlayerAuthority(7, P1, 10, 1, 0b0010, 0b0011, 0b0100);
        byte[] bytes = WireCodec.encode(PlayerAuthority.WIRE, locked);
        // match id, slot, tick, primary (zigzag), control, allied, neutral: one byte each here
        assertThat(bytes).containsExactly(7, 2, 10, 2, 0b0010, 0b0011, 0b0100);
        assertThat(locked.open()).isFalse();
        assertThat(locked.allyStanceMask() | locked.enemyStanceMask()).isZero();
        assertThat(WireCodec.decode(PlayerAuthority.WIRE, bytes)).isEqualTo(locked);
    }

    @Test
    void anOpenAuthorityCarriesItsFlagInTheNeutralVarintAndTwoStanceMasks() {
        var open = new PlayerAuthority(7, P1, 10, 1, 0b0010, 0b0011, 0b0100, true, 0b0001, 0b1000);
        byte[] bytes = WireCodec.encode(PlayerAuthority.WIRE, open);
        var locked = WireCodec.encode(PlayerAuthority.WIRE, new PlayerAuthority(7, P1, 10, 1, 0b0010, 0b0011, 0b0100));
        assertThat(bytes.length - locked.length)
                .as("the neutral varint grows by two bytes for the flag bit, the two masks take one each: 4 in all")
                .isEqualTo(4);
        assertThat(bytes.length).isLessThanOrEqualTo(PlayerAuthority.WIRE.maxSize());
        assertThat(WireCodec.decode(PlayerAuthority.WIRE, bytes)).isEqualTo(open);
        var widest = new PlayerAuthority(
                Integer.MAX_VALUE,
                new PlayerSlot(15),
                Long.MAX_VALUE,
                15,
                0x8000,
                0xBFFF,
                0x4000,
                true,
                0x7FFF,
                0x8000);
        assertThat(WireCodec.encode(PlayerAuthority.WIRE, widest).length)
                .isLessThanOrEqualTo(PlayerAuthority.WIRE.maxSize());
        assertThat(WireCodec.decode(PlayerAuthority.WIRE, WireCodec.encode(PlayerAuthority.WIRE, widest)))
                .isEqualTo(widest);
    }

    @Test
    void aOneSidedStanceIsASeparateFactAndAChangeIsAnUpdate() {
        var before = new PlayerAuthority(7, P1, 10, 1, 0b0010, 0b0010, 0, true, 0, 0b0001);
        var after = new PlayerAuthority(7, P1, 11, 1, 0b0010, 0b0010, 0, true, 0, 0);
        assertThat(before.sameAuthority(after)).isFalse();
        assertThat(before.sameAuthority(new PlayerAuthority(7, P1, 12, 1, 0b0010, 0b0010, 0, true, 0, 0b0001)))
                .isTrue();
        var viewer = new MatchJoin(7, 0, 0, 0, 48, 48, 0, 31, 4, P1, "{}", before);
        assertThat(viewer.withAuthority(after).authority().enemyStanceMask()).isZero();
    }

    @Test
    void stanceMasksNeedAnOpenMatchStayDisjointAndInsideTheMatch() {
        assertThatIllegalArgumentException()
                .as("no matrix, no stances")
                .isThrownBy(() -> new PlayerAuthority(7, P1, 1, 1, 0b0010, 0b0010, 0, false, 1, 0));
        assertThatIllegalArgumentException()
                .as("one stance toward one faction")
                .isThrownBy(() -> new PlayerAuthority(7, P1, 1, 1, 0b0010, 0b0010, 0, true, 1, 1));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new PlayerAuthority(7, P1, 1, 1, 0b0010, 0b0010, 0, true, 0x10000, 0));
        assertThatIllegalArgumentException()
                .as("an observer says nothing")
                .isThrownBy(() -> new PlayerAuthority(7, PlayerSlot.ADMIN, 1, -1, 0, 0, 0, true, 1, 0));
        var foreign = new PlayerAuthority(7, P1, 1, 1, 0b0010, 0b0010, 0, true, 0b10000, 0);
        var viewer = new MatchJoin(7, 0, 0, 0, 48, 48, 0, 31, 4, P1, "{}", new PlayerAuthority(7, P1, 0, 1, 2, 2));
        assertThat(viewer.withAuthority(foreign))
                .as("a stance toward a faction the match lacks")
                .isSameAs(viewer);
    }

    @Test
    void aWireValueAboveTheFlagBitIsRefused() {
        byte[] bytes = WireCodec.encode(PlayerAuthority.WIRE, new PlayerAuthority(7, P1, 10, 1, 2, 3, 4));
        byte[] bad = bytes.clone();
        bad[bad.length - 1] = (byte) 0xFF; // neutral: continues into more bits than 17
        byte[] longer = java.util.Arrays.copyOf(bad, bad.length + 2);
        longer[bad.length] = (byte) 0xFF;
        longer[bad.length + 1] = 0x7F;
        assertThatThrownBy(() -> WireCodec.decode(PlayerAuthority.WIRE, longer)).isInstanceOf(WireException.class);
    }
}
