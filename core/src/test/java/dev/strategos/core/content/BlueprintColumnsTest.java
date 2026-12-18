package dev.strategos.core.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class BlueprintColumnsTest {
    @Test
    void stackedBlocksAndHolesKeepLocalScoutOrderForEveryRotation() {
        var blueprint = new Blueprint(
                "sparse",
                4,
                2,
                3,
                List.of("minecraft:stone"),
                new int[] {3, 0, 0, 0, 0, 0, 2, 0, 1, 0, 1, 0, 0, 1, 2, 0, 0, 1, 0, 0},
                new int[] {-1, -1, -1, -1, -1},
                List.of());
        assertThat(blueprint.columnCount()).isEqualTo(4);
        for (int rotation = 0; rotation < 4; rotation++) {
            var at = Footprint.of(blueprint, 8, 12, rotation);
            int i = 0;
            for (int x = 0; x < blueprint.sizeX(); x++) {
                for (int z = 0; z < blueprint.sizeZ(); z++) {
                    if (!blueprint.covers(x, z)) continue;
                    int cell = blueprint.column(i++);
                    assertThat(at.worldX(cell >>> 16, cell & 0xFFFF)).isEqualTo(at.worldX(x, z));
                    assertThat(at.worldZ(cell >>> 16, cell & 0xFFFF)).isEqualTo(at.worldZ(x, z));
                }
            }
            assertThat(i).isEqualTo(blueprint.columnCount());
        }
    }
}
