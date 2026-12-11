package dev.strategos.mod.client.menu;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.SkirmishSetup.Level;
import dev.strategos.mod.client.menu.SkirmishScreen.DisclosureLayout;
import dev.strategos.mod.server.content.AiDisclosures;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

class SkirmishDisclosureTest {
    @Test
    void everyDifficultyHasTheShippedDisclosuresOrTheNoHandicapsLine() {
        for (Level level : Level.values()) {
            assertThat(SkirmishScreen.disclosureLines(level))
                    .hasSize(Math.max(1, AiDisclosures.of(level).size()));
        }
        assertThat(SkirmishScreen.disclosureLines(Level.HARD))
                .containsExactly(Component.translatable("strategos.skirmish.disclosure.none"));
        assertThat(SkirmishScreen.disclosureLines(Level.VERY_HARD))
                .containsExactly(
                        Component.translatable(
                                "strategos.skirmish.disclosure.bonus",
                                Component.translatable("strategos.skirmish.disclosure.what.gather", "3")),
                        Component.translatable(
                                "strategos.skirmish.disclosure.bonus",
                                Component.translatable("strategos.skirmish.disclosure.what.train", "0.35")));
    }

    @Test
    void placesTheFullListBelowPersonalityOnWideScreens() {
        // 840x480: left=270, row(3)=123, belowY=147, bottom=438.
        assertThat(DisclosureLayout.fit(270, 300, 147, 438, 240, 98)).isEqualTo(new DisclosureLayout(270, 147, 1));
    }

    @Test
    void fitsTheEntireListBetweenThePersonalityAndFooterOnNarrowScreens() {
        // 360x240: left=30, row(3)=123, belowY=147, bottom=198.
        var layout = DisclosureLayout.fit(30, 300, 147, 198, 310, 98);
        assertThat(layout.x()).isEqualTo(30);
        assertThat(layout.y()).isEqualTo(147);
        assertThat(layout.scale()).isBetween(0.5f, 1f);
        assertThat(layout.x() + layout.scale() * 310).isLessThanOrEqualTo(330f);
        assertThat(layout.y() + layout.scale() * 98).isLessThanOrEqualTo(198f);
    }

    @Test
    void keepsDisclosuresVisibleOnMinimumSupportedGuiSize() {
        // 320x174: row(3)=111 (personality bottom=131), belowY=135, bottom=132, Start/Cancel top=149.
        var layout = DisclosureLayout.fit(10, 300, 135, 132, 240, 98);
        assertThat(layout.x()).isEqualTo(10);
        assertThat(layout.y()).isGreaterThan(131);
        assertThat(layout.scale()).isGreaterThan(0f);
        assertThat(layout.x() + layout.scale() * 240).isLessThanOrEqualTo(310f);
        assertThat(layout.y() + layout.scale() * 98).isLessThan(149f);
    }

    @Test
    void aToggleShowsTheFullLabelOnlyWhereTheTextAndItsPaddingFit() {
        assertThat(SkirmishScreen.fullToggleFits(80, 70)).isTrue();
        assertThat(SkirmishScreen.fullToggleFits(78, 70)).isTrue(); // exactly text plus padding
        assertThat(SkirmishScreen.fullToggleFits(77, 70)).isFalse();
        assertThat(SkirmishScreen.fullToggleFits(53, 70)).isFalse();
    }
}
