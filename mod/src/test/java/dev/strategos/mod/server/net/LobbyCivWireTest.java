package dev.strategos.mod.server.net;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.protocol.WireCodec;
import dev.strategos.core.shared.CivId;
import java.util.List;
import org.junit.jupiter.api.Test;

/** T26: the lobby's civilisation choice rides the configuration's setup and leaves a choice-free one's bytes alone. */
class LobbyCivWireTest {
    private static final CivId TRIBE = new CivId("t:tribe");

    private static LobbyConfiguration config(List<CivId> civs) {
        SkirmishSetup d = SkirmishSetup.DEFAULTS;
        return new LobbyConfiguration(
                2,
                List.of(
                        new LobbyConfiguration.Seat(0, LobbyConfiguration.Kind.HUMAN, 0, 0, "strategos:placeholder", 0),
                        new LobbyConfiguration.Seat(1, LobbyConfiguration.Kind.AI, 1, 1, "strategos:roman", 1)),
                new SkirmishSetup(d.map(), d.level(), d.resources(), d.populationCap(), d.visibility(), civs));
    }

    @Test
    void aChosenCivilisationRoundTripsPerFaction() {
        var chosen = config(List.of(CivId.DEFAULT, TRIBE));

        byte[] bytes = WireCodec.encode(LobbyConfiguration.WIRE, chosen);
        var read = WireCodec.decode(LobbyConfiguration.WIRE, bytes);

        assertThat(read).isEqualTo(chosen);
        assertThat(read.setup().civ(0)).isEqualTo(CivId.DEFAULT);
        assertThat(read.setup().civ(1)).isEqualTo(TRIBE);
        assertThat(bytes).hasSizeLessThanOrEqualTo(LobbyConfiguration.WIRE.maxSize());
    }

    @Test
    void aSeatWithNoChoiceIsTheDefaultCivilisationInTheSameBytesAsBefore() {
        byte[] none = WireCodec.encode(LobbyConfiguration.WIRE, config(List.of()));
        byte[] explicit = WireCodec.encode(LobbyConfiguration.WIRE, config(List.of(CivId.DEFAULT, CivId.DEFAULT)));

        assertThat(explicit).as("an all-default choice is the legacy encoding").isEqualTo(none);
        assertThat(WireCodec.decode(LobbyConfiguration.WIRE, none).setup().civ(1))
                .isEqualTo(CivId.DEFAULT);
    }
}
