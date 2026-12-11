package dev.strategos.mod.server.content;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** CMB-15: the lint lets the large body's template name the catapult's model beside the ram's, and no other model. */
class CatapultLintTest {
    @Test
    void theLargeBodyDrawsTheRamAndTheCatapult() {
        assertThat(TemplateLint.models("strategos:unit_large")).containsExactly("ram", "catapult");
        assertThat(TemplateLint.models("strategos:unit_humanoid"))
                .as("the humanoid's list is untouched")
                .containsExactly("humanoid");
    }
}
