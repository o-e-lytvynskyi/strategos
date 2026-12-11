package dev.strategos.core.sim.journal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.protocol.WireException;
import dev.strategos.core.protocol.WireReader;
import dev.strategos.core.protocol.WireWriter;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.SliceSource;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import org.junit.jupiter.api.Test;

/** MATCH-11 in the journal (M14 T18): an open match's setup has tag 13, a locked one keeps tag 9 and its bytes. */
class OpenDiplomacyInputCodecTest {
    private static byte[] write(DiplomacySetup input) {
        WireWriter out = new WireWriter(256);
        InputCodec.write(out, input);
        return out.toByteArray();
    }

    @Test
    void anOpenSetupRoundTripsWithItsMatrixUnderTag13() {
        var state = DiplomacyState.identity(3)
                .withTeam(new FactionSlot(1), 0)
                .openRelations()
                .withStance(2, 0, DiplomacyState.NEUTRAL);
        DiplomacySetup input = new DiplomacySetup(state.snapshot());
        byte[] bytes = write(input);
        assertThat(Byte.toUnsignedInt(bytes[0])).isEqualTo(13);
        assertThat(InputCodec.read(new WireReader(bytes), SliceSource.NONE)).isEqualTo(input);
        assertThat(DiplomacyState.restore(
                        ((DiplomacySetup) InputCodec.read(new WireReader(bytes), SliceSource.NONE)).snapshot()))
                .isEqualTo(state);
    }

    @Test
    void aLockedSetupKeepsTagNineAndHasNoMatrixBytes() {
        var locked = DiplomacyState.identity(2).lockTeams();
        byte[] bytes = write(new DiplomacySetup(locked.snapshot()));
        assertThat(Byte.toUnsignedInt(bytes[0])).isEqualTo(9);
        // tag, 2 factions, 2 teams, lock, 2 bindings of 2 bytes, no grants
        assertThat(bytes).hasSize(1 + 1 + 2 + 1 + 1 + 4 + 1);
    }

    @Test
    void aTruncatedOrOutOfRangeMatrixIsAWireFault() {
        byte[] good = write(
                new DiplomacySetup(DiplomacyState.identity(2).openRelations().snapshot()));
        byte[] shortened = java.util.Arrays.copyOf(good, good.length - 1);
        assertThatThrownBy(() -> InputCodec.read(new WireReader(shortened), SliceSource.NONE))
                .isInstanceOf(WireException.class);
        byte[] outOfRange = good.clone();
        outOfRange[outOfRange.length - 1] = 3;
        assertThatThrownBy(() -> InputCodec.read(new WireReader(outOfRange), SliceSource.NONE))
                .isInstanceOf(WireException.class);
        byte[] lockedAndOpen = good.clone();
        lockedAndOpen[1 + 1 + 2] = 1; // the lock flag after the factions' teams
        assertThatThrownBy(() -> InputCodec.read(new WireReader(lockedAndOpen), SliceSource.NONE))
                .isInstanceOf(WireException.class);
    }
}
