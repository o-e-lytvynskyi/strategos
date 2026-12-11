package dev.strategos.mod.client.menu;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.CivilisationArt;
import dev.strategos.core.content.RawCiv;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.shared.CivId;
import dev.strategos.mod.server.net.LobbyConfiguration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** T26: a lobby seat cycles the default civilisation's two looks, then every other civilisation with its own art. */
class LobbyCivChoicesTest {
    private static final CivId TRIBE = new CivId("t:tribe");

    private static List<CivDef> civs() {
        TemplateSet builtin = TemplateSet.builtin();
        List<TemplateCompiler.Flat> flats = new ArrayList<>();
        for (UnitTemplate t : builtin.all()) {
            flats.add(new TemplateCompiler.Flat(t.id(), t.netIndex(), builtin.flattened(t.id())));
        }
        List<TemplateCompiler.TechFlat> techs =
                builtin.techs().stream().map(TemplateCompiler.TechFlat::of).toList();
        RawCiv tribe = new RawCiv(
                TRIBE,
                "data/t/strategos/civs/tribe.json",
                JsonParser.parseString("{\"roles\":{\"house\":\"strategos:building/house\"},"
                                + "\"art\":{\"palette\":\"strategos:roman\"}}")
                        .getAsJsonObject());
        RawCiv base = new RawCiv(
                CivId.DEFAULT,
                "data/strategos/strategos/civs/default.json",
                JsonParser.parseString("{\"roles\":{\"house\":\"strategos:building/house\"}}")
                        .getAsJsonObject());
        return TemplateCompiler.fromFlattened(flats, techs, List.of(base, tribe))
                .set()
                .civs();
    }

    private static LobbyConfiguration config() {
        return new LobbyConfiguration(
                2,
                List.of(
                        new LobbyConfiguration.Seat(
                                0, LobbyConfiguration.Kind.HUMAN, 0, 0, CivilisationArt.PLACEHOLDER, 0),
                        new LobbyConfiguration.Seat(
                                1, LobbyConfiguration.Kind.AI, 1, 1, CivilisationArt.PLACEHOLDER, 1)),
                SkirmishSetup.DEFAULTS);
    }

    @Test
    void aSetWithOnlyTheDefaultOffersTodaysTwoLooks() {
        var choices = LobbyCivChoices.of(TemplateSet.builtin().civs());

        assertThat(choices)
                .containsExactly(
                        new LobbyCivChoices.Choice(CivId.DEFAULT, CivilisationArt.PLACEHOLDER),
                        new LobbyCivChoices.Choice(CivId.DEFAULT, CivilisationArt.ROMAN));
        var config = config();
        var next = LobbyCivChoices.next(choices, config, config.seats().get(0));
        var applied = LobbyCivChoices.apply(config, 0, next);

        assertThat(applied.seats().get(0).civilisation()).isEqualTo(CivilisationArt.ROMAN);
        assertThat(applied.seats().get(1).civilisation()).isEqualTo(CivilisationArt.PLACEHOLDER);
        assertThat(applied.setup().civs())
                .as("the default civilisation stays the wire's empty list")
                .isEmpty();
    }

    @Test
    void anotherCivilisationJoinsTheCycleWithItsArtAndSetsTheFactionsEntry() {
        var choices = LobbyCivChoices.of(civs());
        assertThat(choices).hasSize(3);
        assertThat(choices.get(2)).isEqualTo(new LobbyCivChoices.Choice(TRIBE, CivilisationArt.ROMAN));

        var applied = LobbyCivChoices.apply(config(), 1, choices.get(2));

        assertThat(applied.setup().civs()).containsExactly(CivId.DEFAULT, TRIBE);
        assertThat(applied.seats().get(1).civilisation()).isEqualTo(CivilisationArt.ROMAN);
        assertThat(applied.seats().get(0).civilisation()).isEqualTo(CivilisationArt.PLACEHOLDER);
        // the cycle comes back to the start after the last choice
        assertThat(LobbyCivChoices.next(choices, applied, applied.seats().get(1)))
                .isEqualTo(choices.get(0));
        // and the default faction beside it keeps its own
        assertThat(LobbyCivChoices.next(choices, applied, applied.seats().get(0)))
                .isEqualTo(choices.get(1));
    }
}
