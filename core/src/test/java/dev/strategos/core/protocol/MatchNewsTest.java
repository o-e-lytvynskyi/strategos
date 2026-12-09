package dev.strategos.core.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.client.model.ClientMatchModel;
import org.junit.jupiter.api.Test;

/** The PHASE news (TECH-02): kind 4, the advancing faction and the phase's ordinal, no place. */
class MatchNewsTest {
    @Test
    void aPhaseNoticeRoundTripsWithoutAPlace() {
        MatchNews phase = new MatchNews(7, 1_200, MatchNews.PHASE, 0, 1);
        byte[] bytes = WireCodec.encode(MatchNews.WIRE, phase);
        assertThat(WireCodec.decode(MatchNews.WIRE, bytes)).isEqualTo(phase);
        assertThat(MatchNews.PHASE).isEqualTo(4);
        assertThat(bytes)
                .as("matchId, tick (2 bytes), kind, faction, ordinal: no coordinates, as a defeat")
                .hasSize(1 + 2 + 1 + 1 + 1);
        assertThat(WireCodec.encode(MatchNews.WIRE, new MatchNews(7, 1_200, MatchNews.DEFEATED, 0, 1)))
                .hasSameSizeAs(bytes);
        assertThat(bytes.length).isLessThanOrEqualTo(MatchNews.WIRE.maxSize());
    }

    @Test
    void countdownStartAndCancelRoundTripAndDriveModel() {
        MatchNews start = MatchNews.countdownStart(7, 1_200, 3, 1, 13_200);
        byte[] startBytes = WireCodec.encode(MatchNews.WIRE, start);
        assertThat(WireCodec.decode(MatchNews.WIRE, startBytes)).isEqualTo(start);
        assertThat(startBytes.length).isLessThanOrEqualTo(MatchNews.WIRE.maxSize());

        MatchNews cancel = MatchNews.countdownCancel(7, 2_500, 3, 1);
        byte[] cancelBytes = WireCodec.encode(MatchNews.WIRE, cancel);
        assertThat(WireCodec.decode(MatchNews.WIRE, cancelBytes)).isEqualTo(cancel);

        ClientMatchModel model = new ClientMatchModel();
        model.accept(start, 7);
        assertThat(model.latestTick()).isEqualTo(1_200);
        assertThat(model.countdowns()).containsExactly(new ClientMatchModel.Countdown(3, 1, 13_200));
        model.accept(cancel, 7);
        assertThat(model.latestTick()).isEqualTo(2_500);
        assertThat(model.countdowns()).isEmpty();
    }

    @Test
    void thereIsNoKindAfterCountdownCancel() {
        assertThatThrownBy(() -> new MatchNews(7, 1, MatchNews.COUNTDOWN_CANCEL + 1, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        byte[] bytes = WireCodec.encode(MatchNews.WIRE, new MatchNews(7, 1_200, MatchNews.PHASE, 0, 1));
        bytes[3] = (byte) (MatchNews.COUNTDOWN_CANCEL + 1); // the kind byte
        assertThatThrownBy(() -> WireCodec.decode(MatchNews.WIRE, bytes)).isInstanceOf(WireException.class);
    }

    @Test
    void thePhaseNoticeDefeatsNobody() {
        ClientMatchModel model = new ClientMatchModel();
        model.accept(new MatchNews(7, 1_200, MatchNews.PHASE, 0, 1), 7);
        assertThat(model.defeated(0)).as("a phase is not a defeat").isFalse();
        model.accept(new MatchNews(7, 1_300, MatchNews.DEFEATED, 1, 0), 7);
        assertThat(model.defeated(1)).isTrue();
    }
}
