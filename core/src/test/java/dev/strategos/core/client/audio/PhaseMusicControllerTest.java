package dev.strategos.core.client.audio;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.client.audio.PhaseMusicController.Command;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.shared.PlayerSlot;
import java.util.List;
import org.junit.jupiter.api.Test;

class PhaseMusicControllerTest {
    private static final MatchJoin JOIN = join(7, 1);
    private final PhaseMusicController music = new PhaseMusicController();

    @Test
    void playsEachPhaseOnceWhileItsFactionSnapshotChanges() {
        assertThat(music.update(JOIN, faction(7, 1, 0, 1), false)).isEqualTo(Command.PLAY_VILLAGE);
        assertThat(music.update(JOIN, faction(7, 1, 0, 2), false)).isEqualTo(Command.KEEP);
        assertThat(music.update(JOIN, faction(7, 1, 1, 3), false)).isEqualTo(Command.PLAY_TOWN);
        assertThat(music.update(JOIN, faction(7, 1, 1, 4), false)).isEqualTo(Command.KEEP);
        assertThat(music.update(JOIN, faction(7, 1, 2, 5), false)).isEqualTo(Command.PLAY_CITY);
    }

    @Test
    void ignoresPhaseSnapshotsOutsideTheViewersOwnFactionAndMatch() {
        assertThat(music.update(JOIN, faction(7, 0, 2, 1), false)).isEqualTo(Command.KEEP);
        assertThat(music.update(JOIN, faction(8, 1, 2, 1), false)).isEqualTo(Command.KEEP);
        assertThat(music.update(JOIN, faction(7, 1, 0, 2), false)).isEqualTo(Command.PLAY_VILLAGE);
    }

    @Test
    void stopsOnObserverMissingFactionMatchEndAndExitAndCanStartAgain() {
        FactionState town = faction(7, 1, 1, 1);
        assertThat(music.update(JOIN, town, false)).isEqualTo(Command.PLAY_TOWN);
        assertThat(music.update(join(7, -1), town, false)).isEqualTo(Command.STOP);
        assertThat(music.update(JOIN, null, false)).isEqualTo(Command.KEEP);
        assertThat(music.update(JOIN, town, false)).isEqualTo(Command.PLAY_TOWN);
        assertThat(music.update(JOIN, null, false)).isEqualTo(Command.STOP);
        assertThat(music.update(JOIN, town, false)).isEqualTo(Command.PLAY_TOWN);
        assertThat(music.update(JOIN, town, true)).isEqualTo(Command.STOP);
        assertThat(music.update(JOIN, town, true)).isEqualTo(Command.KEEP);
        assertThat(music.update(JOIN, town, false)).isEqualTo(Command.PLAY_TOWN);
        assertThat(music.update(null, null, false)).isEqualTo(Command.STOP);
        assertThat(music.update(JOIN, town, false)).isEqualTo(Command.PLAY_TOWN);
    }

    @Test
    void replacesTheTrackWhenAnotherMatchStartsInTheSamePhase() {
        assertThat(music.update(JOIN, faction(7, 1, 0, 1), false)).isEqualTo(Command.PLAY_VILLAGE);
        assertThat(music.update(join(8, 1), faction(8, 1, 0, 1), false)).isEqualTo(Command.PLAY_VILLAGE);
    }

    private static MatchJoin join(int match, int faction) {
        return new MatchJoin(match, 0, 0, 0, 16, 16, 0, 16, 2, new PlayerSlot(faction), "");
    }

    private static FactionState faction(int match, int faction, int phase, long tick) {
        return new FactionState(
                match, faction, tick, List.of(), List.of(), List.of(), 0, 0, 0, List.of(), List.of(), phase);
    }
}
