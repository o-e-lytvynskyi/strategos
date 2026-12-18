package dev.strategos.mod.server.match;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import dev.strategos.core.content.CivilisationArt;
import dev.strategos.core.content.RawCiv;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.civ.AiHint;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** T26: the lobby's civilisation choice reaches the launch plan, and the faction's presentation follows its art. */
class LobbyCivChainTest {
    private static final CivId TRIBE = new CivId("t:tribe");
    private static final Set<String> ARTS = Set.of(CivilisationArt.PLACEHOLDER, CivilisationArt.ROMAN);
    private static final List<StartSlot> STARTS = List.of(new StartSlot(8, 1, 8, 0), new StartSlot(24, 1, 24, 180));

    /** The built-in set with the default and {@code t:tribe}, whose art is Roman. */
    private static TemplateSet set() {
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
                                + "\"art\":{\"palette\":\"strategos:roman\"},"
                                + "\"rules\":{\"delivery\":{\"id\":\"direct\"}}}")
                        .getAsJsonObject());
        RawCiv base = new RawCiv(
                CivId.DEFAULT,
                "data/strategos/strategos/civs/default.json",
                JsonParser.parseString("{\"roles\":{\"house\":\"strategos:building/house\"}}")
                        .getAsJsonObject());
        TemplateCompiler.Result r = TemplateCompiler.fromFlattened(flats, techs, List.of(base, tribe));
        assertThat(r.problems()).isEmpty();
        return r.set();
    }

    private static MatchLobby.Seat seat(int faction, String art) {
        return new MatchLobby.Seat(
                new PlayerSlot(faction),
                MatchLobby.Kind.HUMAN,
                new UUID(9, faction + 1),
                new FactionSlot(faction),
                faction,
                art,
                faction);
    }

    private static SkirmishSetup with(List<CivId> civs) {
        SkirmishSetup d = SkirmishSetup.DEFAULTS;
        return new SkirmishSetup(d.map(), d.level(), d.resources(), d.populationCap(), d.visibility(), civs);
    }

    private static LobbyLaunchPlan plan(SkirmishSetup setup, String art0, String art1) {
        List<MatchLobby.Seat> seats = List.of(seat(0, art0), seat(1, art1));
        MatchLobby lobby = MatchLobby.create(2, seats);
        for (MatchLobby.Seat s : seats) lobby = lobby.withReady(s.occupant(), true, 0);
        Scenario scenario = new Scenario(
                SkirmishSetup.FIRST_SKIRMISH,
                "civic_centre",
                List.of(
                        new Scenario.Slot("human", Map.of(), List.of()),
                        new Scenario.Slot("human", Map.of(), List.of())));
        return LobbyLaunchPlan.create(lobby.prepare(), setup, scenario, STARTS, set(), ARTS, null);
    }

    @Test
    void aLobbyWithNoCivilisationChoicePresentsTheSeatsLookAsBefore() {
        var styles = plan(with(List.of()), CivilisationArt.PLACEHOLDER, CivilisationArt.ROMAN)
                .presentation()
                .presentation()
                .styles();

        assertThat(styles)
                .extracting(s -> s.civilisation())
                .containsExactly(CivilisationArt.PLACEHOLDER, CivilisationArt.ROMAN);
        assertThat(styles).extracting(s -> s.colour()).containsExactly(0, 1);
    }

    @Test
    void aChosenCivilisationsPresentationIsItsArtWhateverTheSeatSays() {
        var presentation = plan(
                        with(List.of(CivId.DEFAULT, TRIBE)), CivilisationArt.PLACEHOLDER, CivilisationArt.PLACEHOLDER)
                .presentation()
                .presentation();

        assertThat(presentation.hasCivilisation(0, CivilisationArt.PLACEHOLDER)).isTrue();
        assertThat(presentation.hasCivilisation(1, CivilisationArt.ROMAN))
                .as("the tribe's art, not the seat's")
                .isTrue();
        assertThat(presentation.style(1).colour()).isEqualTo(1);
    }

    @Test
    void preparationBindsTheChosenCivilisationsRules() {
        var launch =
                plan(with(List.of(CivId.DEFAULT, TRIBE)), CivilisationArt.PLACEHOLDER, CivilisationArt.PLACEHOLDER);
        var options = LobbyPreparation.options(launch);
        assertThat(options.civs()).containsExactly(CivId.DEFAULT, TRIBE);

        var config = new MatchConfig(
                new MatchId(1),
                1L,
                new MatchBounds(32, 32, 0, 16, 1.0),
                options.factions(),
                MatchRules.DEFAULTS.withPlay(options.play()),
                STARTS,
                options.civs());
        var queries = MatchCore.create(config, set(), CorePorts.of(() -> 0L)).queries();

        assertThat(AiHint.NEEDS_DROPSITES.in(queries.aiHints(new FactionSlot(0))))
                .isTrue();
        assertThat(AiHint.NEEDS_DROPSITES.in(queries.aiHints(new FactionSlot(1))))
                .isFalse();
    }

    @Test
    void aCivilisationTheSetLacksIsRefusedBeforeAMatchExists() {
        org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> plan(
                        with(List.of(CivId.DEFAULT, new CivId("t:gone"))),
                        CivilisationArt.PLACEHOLDER,
                        CivilisationArt.PLACEHOLDER))
                .withMessageContaining("t:gone");
    }
}
