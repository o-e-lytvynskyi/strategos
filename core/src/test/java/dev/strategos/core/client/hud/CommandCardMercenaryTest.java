package dev.strategos.core.client.hud;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.TemplateProblem;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.testkit.ProbeCiv;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CommandCardMercenaryTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void contractHiresAppearOnceAndUseOnlyThePremiumResource(boolean alsoTrained) {
        TemplateSet templates = ProbeCiv.signatureSet();
        TemplateId host =
                new TemplateId(alsoTrained ? "strategos:building/barracks" : "strategos:building/probe_barracks");
        int building = Objects.requireNonNull(templates.byId(host)).netIndex();
        int horseman = Objects.requireNonNull(templates.byId(new TemplateId("strategos:unit/horseman")))
                .netIndex();
        assertThat(CommandCard.trains(templates, building).contains(horseman)).isEqualTo(alsoTrained);

        var civ = Objects.requireNonNull(templates.civ(ProbeCiv.SIGNATURE));
        if (alsoTrained) {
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

        var lacking = hireButton(templates, civ, building, horseman, 4_999);
        assertThat(lacking.cost()).containsExactly(0L, 0L, 0L, 0L, 5_000L);
        assertThat(lacking.affordable()).isFalse();
        assertThat(lacking.reason()).isEqualTo("Needs 1 renown");
        var funded = hireButton(templates, civ, building, horseman, 5_000);
        assertThat(funded.cost()).isEqualTo(lacking.cost());
        assertThat(funded.affordable()).isTrue();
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
