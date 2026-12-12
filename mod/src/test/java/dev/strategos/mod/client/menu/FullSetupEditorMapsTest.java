package dev.strategos.mod.client.menu;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.SkirmishSetup;
import org.junit.jupiter.api.Test;

/** M14 T21: the lake map is a choice of the setup screen's authored maps, for two players or four. */
class FullSetupEditorMapsTest {
    private static FullSetupEditor authored() {
        var edit = new FullSetupEditor();
        edit.mapKind = FullSetup.MapKind.AUTHORED;
        edit.chooseAuthored(SkirmishSetup.FIRST_SKIRMISH);
        return edit;
    }

    @Test
    void theLakeIsOfferedBesideTheFirstSkirmishAndACustomEntry() {
        assertThat(authored().authoredChoices())
                .containsExactly(SkirmishSetup.FIRST_SKIRMISH, SkirmishSetup.LAKESIDE, FullSetupEditor.CUSTOM);
    }

    @Test
    void theLakeKeepsItsIdWhateverThePlayerCount() {
        var edit = authored();
        edit.chooseAuthored(SkirmishSetup.LAKESIDE);
        assertThat(edit.build().base().map()).isEqualTo(SkirmishSetup.LAKESIDE);
        assertThat(edit.build().players()).isEqualTo(2);
        edit.setPlayers(4);
        assertThat(edit.build().base().map()).isEqualTo(SkirmishSetup.LAKESIDE);
        assertThat(edit.build().players()).isEqualTo(4);
        edit.setPlayers(2);
        assertThat(edit.build().base().map()).isEqualTo(SkirmishSetup.LAKESIDE);
        assertThat(edit.authoredChoice()).isEqualTo(SkirmishSetup.LAKESIDE);
    }

    @Test
    void theFirstSkirmishStillBecomesTheTeamSkirmishAtFourPlayersAndIsOneChoice() {
        var edit = authored();
        edit.setPlayers(4);
        assertThat(edit.build().base().map()).isEqualTo(SkirmishSetup.TEAM_SKIRMISH);
        assertThat(edit.authoredChoice()).isEqualTo(SkirmishSetup.FIRST_SKIRMISH);
        edit.chooseAuthored(SkirmishSetup.FIRST_SKIRMISH);
        assertThat(edit.build().base().map()).isEqualTo(SkirmishSetup.TEAM_SKIRMISH);
    }

    @Test
    void aTypedCustomIdIsTheMapAndIsValidatedAsAMapId() {
        var edit = authored();
        edit.chooseAuthored(FullSetupEditor.CUSTOM);
        assertThat(edit.authoredChoice()).isEqualTo(FullSetupEditor.CUSTOM);
        edit.typeCustom("exports:my_map");
        assertThat(edit.build().base().map()).isEqualTo("exports:my_map");
        edit.setPlayers(4);
        assertThat(edit.build().base().map()).as("a custom id is not resized").isEqualTo("exports:my_map");
        edit.typeCustom("Not A Map");
        assertThatIllegalArgumentException().isThrownBy(edit::build);
    }

    @Test
    void aPresetsCustomIdSurvivesACycleAndARebuild() {
        var preset = new FullSetupEditor();
        var base = preset.build();
        var custom = new FullSetup(
                new SkirmishSetup(
                        "datapack:river",
                        base.base().level(),
                        base.base().resources(),
                        base.base().populationCap(),
                        base.base().visibility()),
                FullSetup.MapKind.AUTHORED,
                base.size(),
                base.seed(),
                base.generatorVersion(),
                base.players(),
                base.victory(),
                base.teams(),
                base.ai());
        var edit = new FullSetupEditor();
        edit.load(custom);
        assertThat(edit.authoredChoice()).isEqualTo(FullSetupEditor.CUSTOM);
        assertThat(edit.customId()).isEqualTo("datapack:river");
        edit.chooseAuthored(SkirmishSetup.LAKESIDE);
        assertThat(edit.build().base().map()).isEqualTo(SkirmishSetup.LAKESIDE);
        edit.chooseAuthored(FullSetupEditor.CUSTOM); // the cycle comes back round, as a rebuilt screen reads it
        assertThat(edit.authoredChoice()).isEqualTo(FullSetupEditor.CUSTOM);
        assertThat(edit.build().base().map()).isEqualTo("datapack:river");
    }
}
