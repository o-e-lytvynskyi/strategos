package dev.strategos.mod.client;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.mod.server.content.TemplateLint;
import java.util.List;
import org.junit.jupiter.api.Test;

/** UNIT-08: the ship renderer draws every model the lint lets a ship template name, and no layer is registered twice. */
class ShipModelTest {

    @Test
    void theHullsCoverEveryModelTheLintAllows() {
        List<String> drawn =
                ShipModel.hulls().stream().map(ShipModel.Hull::model).toList();

        assertThat(drawn).containsExactlyInAnyOrderElementsOf(TemplateLint.models("strategos:unit_ship"));
        assertThat(ShipModel.hulls().stream().map(ShipModel.Hull::layer).distinct())
                .hasSameSizeAs(ShipModel.hulls());
    }
}
