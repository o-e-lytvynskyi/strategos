package dev.strategos.core.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class FactionDyesTest {
    @Test
    void thePaletteIsTheEnginesInItsOrderAndTheLegacyDyesAreTheReleasedOnes() {
        String[] names = {
            "white",
            "orange",
            "magenta",
            "light_blue",
            "yellow",
            "lime",
            "pink",
            "gray",
            "light_gray",
            "cyan",
            "purple",
            "blue",
            "brown",
            "green",
            "red",
            "black"
        };
        for (int colour = 0; colour < FactionDyes.COUNT; colour++) {
            assertThat(FactionDyes.name(colour)).isEqualTo(names[colour]);
            assertThat(FactionDyes.name(colour, 3))
                    .as("a chosen colour wins over the faction's number")
                    .isEqualTo(names[colour]);
        }
        assertThat(FactionDyes.rgb(14)).isEqualTo(0xB02E26);
        assertThat(FactionDyes.rgb(11)).isEqualTo(0x3C44AA);
        String[] legacy = {"blue", "red", "lime", "yellow", "purple", "orange", "cyan", "white", "white"};
        for (int faction = 0; faction < legacy.length; faction++) {
            assertThat(FactionDyes.name(-1, faction)).isEqualTo(legacy[faction]);
            assertThat(FactionDyes.legacyName(faction)).isEqualTo(legacy[faction]);
        }
        assertThatIllegalArgumentException().isThrownBy(() -> FactionDyes.name(16));
        assertThatIllegalArgumentException().isThrownBy(() -> FactionDyes.rgb(-1));
    }
}
