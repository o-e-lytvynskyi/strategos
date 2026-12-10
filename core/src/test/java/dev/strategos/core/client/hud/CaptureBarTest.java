package dev.strategos.core.client.hud;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.BuildingState;
import java.util.List;
import org.junit.jupiter.api.Test;

/** CMB-10's capture bar (L1): the segments tile the bar by each faction's share, in faction order, Gaia's grey. */
class CaptureBarTest {
    private static BuildingState.Entry building(List<Integer> shares) {
        return new BuildingState.Entry(
                1, 2, 0, 3, 4, 0, 5, 2, 0, 255, false, List.of(), false, 0, 0, 0, -1, 0, false, List.of(), shares);
    }

    @Test
    void theSegmentsTileTheBarByShare() {
        HudRect panel = new HudRect(10, 20, 100, 60);
        HudRect bar = SelectionPanel.captureBar(panel, 4);
        assertThat(bar.x()).isEqualTo(14);
        assertThat(bar.width()).isEqualTo(92);

        List<int[]> segments = SelectionPanel.captureSegments(bar, building(List.of(153, 102)));

        assertThat(segments).hasSize(2);
        assertThat(segments.get(0)).containsExactly(0, 14, 55); // 60 % of 92
        assertThat(segments.get(1)).containsExactly(1, 69, 37);
        assertThat(segments.get(1)[1] + segments.get(1)[2]).isEqualTo(bar.right());
    }

    @Test
    void aFactionWithNoShareHasNoSegmentAndNoCaptureNone() {
        HudRect bar = SelectionPanel.captureBar(new HudRect(0, 0, 100, 60), 4);
        List<int[]> segments = SelectionPanel.captureSegments(bar, building(List.of(0, 0, 255)));
        assertThat(segments).hasSize(1);
        assertThat(segments.get(0)[0]).isEqualTo(2);
        assertThat(segments.get(0)[2]).isEqualTo(bar.width());
        assertThat(SelectionPanel.captureSegments(bar, building(List.of()))).isEmpty();
    }

    /**
     * TERR-04: a share in the slot after the players' is Gaia's, which a cut-off building's ground pays — drawn in the
     * theme's neutral grey, not a colour of a player's; the players' segments keep their own colours.
     */
    @Test
    void gaiasShareIsGreyAndThePlayersStayTheirColours() {
        HudRect bar = SelectionPanel.captureBar(new HudRect(10, 20, 100, 60), 4);
        // two players and Gaia's third slot: a share at index 2 would be a player's green in theme.faction
        List<int[]> segments = SelectionPanel.captureSegments(bar, building(List.of(76, 0, 179)), 2);

        assertThat(segments).hasSize(2);
        assertThat(segments.get(0)).containsExactly(0, 14, 27); // 76 of 255 of 92 px
        assertThat(segments.get(1)).containsExactly(SelectionPanel.GAIA_SLOT, 41, bar.width() - 27);
        assertThat(segments.get(1)[1] + segments.get(1)[2]).isEqualTo(bar.right());

        HudTheme theme = HudTheme.DEFAULT;
        int gaia = SelectionPanel.captureColour(theme, SelectionPanel.GAIA_SLOT);
        assertThat(gaia).as("a neutral grey, not a player's colour").isEqualTo(theme.dimText());
        assertThat(gaia).isNotEqualTo(theme.faction(2)); // the colour a third slot would take
        assertThat(SelectionPanel.captureColour(theme, 0))
                .as("player 0's, unchanged")
                .isEqualTo(theme.faction(0));
        assertThat(SelectionPanel.captureColour(theme, 1))
                .as("player 1's, unchanged")
                .isEqualTo(theme.faction(1));

        // the same share in a three-player match is player 2's own: its green, its own index
        List<int[]> three = SelectionPanel.captureSegments(bar, building(List.of(76, 0, 179)), 3);
        assertThat(three.get(1)[0]).isEqualTo(2);
        assertThat(SelectionPanel.captureColour(theme, three.get(1)[0]))
                .as("a player's slot is never grey")
                .isEqualTo(theme.faction(2))
                .isNotEqualTo(gaia);
    }
}
