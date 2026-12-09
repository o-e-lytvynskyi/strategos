package dev.strategos.core.client.hud;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.TemplateProblem;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.testkit.ProbeCiv;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CommandCardMercenaryTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void contractHiresAppearOnceAndUseOnlyThePremiumResource(boolean alsoTrained) {
        var setup = setup(alsoTrained);
        var lacking = hireButton(setup.templates(), setup.civ(), setup.building(), setup.horseman(), 4_999);
        assertThat(lacking.cost()).containsExactly(0L, 0L, 0L, 0L, 5_000L);
        assertThat(lacking.affordable()).isFalse();
        assertThat(lacking.reason()).isEqualTo("Needs 1 renown");
        var funded = hireButton(setup.templates(), setup.civ(), setup.building(), setup.horseman(), 5_000);
        assertThat(funded.cost()).isEqualTo(lacking.cost());
        assertThat(funded.affordable()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void delegatedCardsShowTheOwnersContractWithoutDisclosingItsCost(boolean alsoTrained) {
        var setup = setup(alsoTrained);
        var building = new BuildingState.Entry(
                7,
                setup.building(),
                1,
                4,
                4,
                0,
                1,
                CommandCard.COMPLETE,
                1000,
                255,
                false,
                List.of(),
                false,
                0,
                0,
                0,
                -1,
                0,
                false);
        var input = new CommandCard.Input(setup.templates(), List.of(), null, List.of(), false);
        var card = CommandCard.of(input, building, faction -> faction == 1, faction -> {
            assertThat(faction).isEqualTo(1);
            return setup.civ();
        });
        assertThat(card.buttons().stream()
                        .filter(b -> b.kind() == CommandCard.Kind.TRAIN && b.template() == setup.horseman())
                        .toList())
                .singleElement()
                .satisfies(button -> {
                    assertThat(button.cost()).isEmpty();
                    assertThat(button.affordable()).isTrue();
                    assertThat(button.reason()).isNull();
                });
        assertThat(CommandCard.of(input, building, faction -> faction == 0, faction -> setup.civ()))
                .isSameAs(CommandCard.EMPTY);
    }

    @Test
    void malformedSyncedMercenaryParametersDoNotBreakTheCard() {
        var setup = setup(false);
        var source = setup.civ();
        var rules = new TreeMap<>(source.rules());
        var params = JsonParser.parseString(
                        "{\"resource\":\"renown\",\"hires\":[{\"building\":\"bad id\",\"unit\":\"bad"
                                + " id\",\"cost\":{}}]}")
                .getAsJsonObject();
        rules.put("mercenary", new CivDef.Rule("mercenaries@1", params));
        var civ = new CivDef(
                source.id(),
                source.name(),
                source.phases(),
                source.roster(),
                source.centreClass(),
                source.roles(),
                source.start(),
                source.bonuses(),
                rules,
                source.aiProfile());
        var selected = CommandCardResearchTest.building(7, setup.building(), List.of(), 0);
        var input = new CommandCard.Input(
                setup.templates(), List.of(), null, List.of(), false, List.of(selected), false, null, civ);
        assertThat(CommandCard.of(input, selected).buttons())
                .noneMatch(button -> button.kind() == CommandCard.Kind.TRAIN && button.template() == setup.horseman());
    }

    private record Setup(TemplateSet templates, CivDef civ, int building, int horseman) {}

    private static Setup setup(boolean alsoTrained) {
        TemplateSet templates = ProbeCiv.signatureSet();
        TemplateId host =
                new TemplateId(alsoTrained ? "strategos:building/probe_barracks" : "strategos:building/civic_centre");
        int building = Objects.requireNonNull(templates.byId(host)).netIndex();
        int horseman = Objects.requireNonNull(templates.byId(new TemplateId("strategos:unit/horseman")))
                .netIndex();
        assertThat(CommandCard.trains(templates, building).contains(horseman)).isEqualTo(alsoTrained);

        var civ = Objects.requireNonNull(templates.civ(ProbeCiv.SIGNATURE));
        if (!alsoTrained) {
            var json = civ.toJson();
            json.getAsJsonObject("rules")
                    .getAsJsonObject("mercenary")
                    .getAsJsonObject("params")
                    .getAsJsonArray("hires")
                    .get(0)
                    .getAsJsonObject()
                    .addProperty("building", host.value());
            List<TemplateProblem> problems = new ArrayList<>();
            civ = Objects.requireNonNull(CivDef.fromJson(ProbeCiv.SIGNATURE, json, "test", problems));
            assertThat(problems).isEmpty();
        }

        return new Setup(templates, civ, building, horseman);
    }

    private static CommandCard.Button hireButton(
            TemplateSet templates, CivDef civ, int building, int horseman, long premium) {
        var zeros = List.of(0L, 0L, 0L, 0L, 0L);
        var faction = new FactionState(
                CommandCardTest.MATCH,
                0,
                10,
                List.of(0L, 0L, 0L, 0L, premium),
                zeros,
                zeros,
                0,
                20,
                0,
                List.of(0, 0, 0, 0, 0));
        var selected = CommandCardResearchTest.building(7, building, List.of(), 0);
        var input = new CommandCard.Input(
                templates,
                List.of("food", "wood", "stone", "iron", ProbeCiv.PREMIUM),
                faction,
                List.of(),
                false,
                List.of(selected),
                false,
                null,
                civ);
        var buttons = CommandCard.of(input, selected).buttons().stream()
                .filter(button -> button.kind() == CommandCard.Kind.TRAIN && button.template() == horseman)
                .toList();
        assertThat(buttons).hasSize(1);
        return buttons.getFirst();
    }
}
