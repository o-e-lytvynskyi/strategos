package dev.strategos.mod.client.menu;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.Victory;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FullSetupEditorTest {
    @Test
    void keepsHiddenSlotsWhenChangingPlayerCount() {
        var edit = new FullSetupEditor();
        edit.setPlayers(4);
        var second = new FullSetup.AiChoice(SkirmishSetup.Level.VERY_EASY, Optional.of("balanced"));
        var third = new FullSetup.AiChoice(SkirmishSetup.Level.VERY_HARD, Optional.of("economic"));
        edit.setAi(2, second);
        edit.setAi(3, third);
        CivId romans = new CivId("strategos:romans");
        CivId gauls = new CivId("strategos:gauls");
        edit.setCiv(2, romans);
        edit.setCiv(3, gauls);
        edit.setTeam(2, 1);
        edit.setTeam(3, 2);
        for (var level : SkirmishSetup.Level.values()) {
            for (String personality : List.of("", "balanced", "aggressive", "defensive", "economic")) {
                var first =
                        new FullSetup.AiChoice(level, Optional.of(personality).filter(id -> !id.isEmpty()));
                edit.setAi(1, first);
                edit.setPlayers(2);
                FullSetup two = edit.build();
                assertThat(two.ai()).containsExactly(first);
                assertThat(two.teams()).containsExactly(0, 1);
                assertThat(two.base().civs()).containsExactly(CivId.DEFAULT, CivId.DEFAULT);
                edit.setPlayers(4);
                FullSetup four = edit.build();
                assertThat(four.ai()).containsExactly(first, second, third);
                assertThat(four.teams()).containsExactly(0, 1, 1, 2);
                assertThat(four.base().civs()).containsExactly(CivId.DEFAULT, CivId.DEFAULT, romans, gauls);
                assertThat(four.base().level()).isEqualTo(level);
            }
        }
    }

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
        edit.victory = Victory.CIVIC_CENTRE;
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

    @Test
    void wonderAndRegicideCombineWithBaseVictoryAndSurvivePresetRoundTrip(@TempDir Path directory) throws IOException {
        var edit = new FullSetupEditor();
        assertThat(edit.baseVictory()).isEqualTo(Victory.CONQUEST);
        assertThat(edit.wonder()).isFalse();
        assertThat(edit.regicide()).isFalse();

        edit.setWonder(true);
        edit.setRegicide(true);
        edit.setBaseVictory(Victory.CIVIC_CENTRE);
        FullSetup combined = edit.build();
        assertThat(combined.victory())
                .isEqualTo(Victory.of(Victory.Flag.CIVIC_CENTRE, Victory.Flag.WONDER, Victory.Flag.REGICIDE));
        assertThat(combined.victory().hasRelics()).isFalse();

        UUID profile = new UUID(4, 5);
        edit.savePreset(directory, profile, "Combined victory");
        var loaded = new FullSetupEditor();
        loaded.load(loaded.presets(directory, profile).get("Combined victory"));
        assertThat(loaded.baseVictory()).isEqualTo(Victory.CIVIC_CENTRE);
        assertThat(loaded.wonder()).isTrue();
        assertThat(loaded.regicide()).isTrue();
        assertThat(loaded.build()).isEqualTo(combined);
    }
}
