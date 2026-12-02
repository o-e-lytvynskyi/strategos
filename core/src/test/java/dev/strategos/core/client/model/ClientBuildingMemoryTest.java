package dev.strategos.core.client.model;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.client.hud.HudRect;
import dev.strategos.core.client.hud.Minimap;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.BuildingMemoryState;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.build.BuildingStore;
import java.util.List;
import org.junit.jupiter.api.Test;

class ClientBuildingMemoryTest {
    private static final BuildingMemoryState.Entry GHOST = new BuildingMemoryState.Entry(
            Handle.of(BuildingStore.BASE, 1), new TemplateId("custom:lost_temple"), 2, 8, 64, 12, 1, 4, 6, 125, 8);

    @Test
    void acceptsOnlyTheJoinedMatchAndUsesWholeNonolderFrames() {
        var model = new ClientMatchModel();
        model.accept(new BuildingMemoryState(2, 12, List.of(GHOST)), 1);
        assertThat(model.buildingMemory()).isEmpty();

        model.accept(new BuildingMemoryState(1, 12, List.of(GHOST)), 1);
        model.accept(new BuildingMemoryState(1, 11, List.of()), 1);
        assertThat(model.buildingMemory()).containsExactly(GHOST);

        model.accept(new BuildingMemoryState(1, 12, List.of()), 1);
        assertThat(model.buildingMemory()).isEmpty();
        model.accept(new BuildingMemoryState(1, 50, List.of(GHOST)), 1);
        model.clear();
        assertThat(model.buildingMemory()).isEmpty();
        model.accept(new BuildingMemoryState(1, 9, List.of(GHOST)), 1);
        assertThat(model.buildingMemory()).containsExactly(GHOST);
    }

    @Test
    void minimapUsesRememberedFootprintWithoutAddingAPickableBuilding() {
        var model = new ClientMatchModel();
        model.accept(new BuildingMemoryState(1, 12, List.of(GHOST)), 1);
        assertThat(model.buildings()).isEmpty();
        assertThat(model.buildingAt(TemplateSet.builtin(), GHOST.x(), GHOST.z()))
                .isNull();

        var map = new Minimap(new HudRect(4, 6, 64, 64), 32, 64);
        assertThat(map.memoryDots(model.buildingMemory())).containsExactly(new Minimap.Dot(28, 18, 4, 6, 2));
        assertThat(map.dots(List.of(), model.buildings(), TemplateSet.builtin()))
                .isEmpty();
    }
}
