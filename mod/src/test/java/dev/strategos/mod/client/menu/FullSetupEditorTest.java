package dev.strategos.mod.client.menu;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.shared.CivId;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FullSetupEditorTest {
    @Test
    void initialSelectionIsTheDefaultTwoClickSkirmish() {
        assertThat(new FullSetupEditor().build()).isEqualTo(FullSetup.DEFAULTS);
    }

    @Test
    void aSeedIsValidatedWithoutTruncatingOrReplacingInput() {
        var edit = new FullSetupEditor();
        edit.mapKind = FullSetup.MapKind.MAINLAND;
        for (String invalid : List.of("", "-", "12x", "9223372036854775808", "-9223372036854775809")) {
            edit.seed = invalid;
            assertThat(edit.validSeed()).isFalse();
            assertThatIllegalArgumentException().isThrownBy(edit::build);
        }
        for (long seed : List.of(Long.MIN_VALUE, Long.MAX_VALUE, 0L)) {
            edit.seed = Long.toString(seed);
            assertThat(edit.validSeed()).isTrue();
            assertThat(edit.build().seed()).isEqualTo(seed);
        }
    }

    @Test
    void resizingRetainsSurvivingSlotsAndRepairsTeamsOutsideTheNewRange() {
        var edit = new FullSetupEditor();
        edit.setPlayers(4);
        assertThat(edit.build().base().map()).isEqualTo(SkirmishSetup.TEAM_SKIRMISH);
        CivId civ = new CivId("strategos:romans");
        edit.setCiv(1, civ);
        edit.setTeam(1, 3);
        edit.setAi(1, new FullSetup.AiChoice(SkirmishSetup.Level.HARD, Optional.of("defensive")));
        edit.setPlayers(2);
        FullSetup result = edit.build();
        assertThat(result.base().map()).isEqualTo(SkirmishSetup.FIRST_SKIRMISH);
        assertThat(result.base().civs()).containsExactly(CivId.DEFAULT, civ);
        assertThat(result.ai())
                .containsExactly(new FullSetup.AiChoice(SkirmishSetup.Level.HARD, Optional.of("defensive")));
        assertThat(result.teams()).containsExactly(0, 1);
        assertThat(result.base().level()).isEqualTo(SkirmishSetup.Level.HARD);
    }

    @Test
    void chosenOptionsRoundTripThroughTheProfilePreset(@TempDir Path directory) throws IOException {
        var edit = new FullSetupEditor();
        edit.setPlayers(4);
        edit.mapKind = FullSetup.MapKind.FOREST;
        edit.size = 512;
        edit.seed = Long.toString(Long.MIN_VALUE);
        edit.victory = FullSetup.Victory.CIVIC_CENTRE;
        edit.resources = SkirmishSetup.StartResources.HIGH;
        edit.population = 180;
        edit.visibility = SkirmishSetup.Visibility.REVEALED;
        edit.dayNight = true;
        edit.setCiv(3, new CivId("strategos:gauls"));
        edit.setTeam(3, 1);
        edit.setAi(3, new FullSetup.AiChoice(SkirmishSetup.Level.EASY, Optional.of("economic")));
        FullSetup chosen = edit.build();
        UUID profile = new UUID(1, 2);
        edit.savePreset(directory, profile, "Forest duel");
        var loaded = new FullSetupEditor();
        loaded.load(loaded.presets(directory, profile).get("Forest duel"));
        assertThat(loaded.build()).isEqualTo(chosen);
        assertThat(loaded.presets(directory, new UUID(2, 3))).isEmpty();
    }
}
