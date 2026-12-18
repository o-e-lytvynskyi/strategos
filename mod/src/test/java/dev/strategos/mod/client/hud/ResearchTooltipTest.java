package dev.strategos.mod.client.hud;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.client.hud.CommandCard;
import dev.strategos.core.client.hud.TechTreeModel.Cell;
import dev.strategos.core.client.hud.TechTreeModel.State;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.TechId;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import org.junit.jupiter.api.Test;

class ResearchTooltipTest {
    @Test
    void bothResearchTooltipsRenderLocalisedOperatorsAndFilters() throws IOException {
        Language original = Language.getInstance();
        Map<String, String> translations = new HashMap<>();
        Path lang = Path.of(System.getProperty("strategos.repoRoot"))
                .resolve("mod/src/main/resources/assets/strategos/lang/en_us.json");
        try (var stream = Files.newInputStream(lang)) {
            Language.loadFromJson(stream, translations::put);
        }
        Language.inject(new Language() {
            @Override
            public String getOrDefault(String key, String fallback) {
                return translations.getOrDefault(key, original.getOrDefault(key, fallback));
            }

            @Override
            public boolean has(String key) {
                return translations.containsKey(key) || original.has(key);
            }

            @Override
            public boolean isDefaultRightToLeft() {
                return original.isDefaultRightToLeft();
            }

            @Override
            public FormattedCharSequence getVisualOrder(FormattedText text) {
                return original.getVisualOrder(text);
            }
        });
        try {
            assertTooltip("gather_wood_1", "ResourceGatherer/rates/wood/tree × 1.2 for Worker");
            assertTooltip("carry_1", "ResourceGatherer/capacities/food + 5 for Worker");
        } finally {
            Language.inject(original);
        }
    }

    private static void assertTooltip(String id, String effect) {
        TemplateSet templates = TemplateSet.builtin();
        var tech = Objects.requireNonNull(templates.tech(new TechId("strategos:" + id)));
        var cell = new Cell(tech, State.AVAILABLE, null, null, tech.cost(), tech.time());
        assertThat(TechTreeScreen.tooltip(cell))
                .extracting(Component::getString)
                .contains(effect)
                .allSatisfy(line -> assertThat(line).doesNotContain(" mul ", " add "));

        var button = new CommandCard.Button(CommandCard.Kind.RESEARCH, 0, tech.netIndex(), List.of(), true);
        assertThat(HudCardPresentation.describe(button, templates, List.of()))
                .contains(effect)
                .doesNotContain(" mul ", " add ");
    }
}
