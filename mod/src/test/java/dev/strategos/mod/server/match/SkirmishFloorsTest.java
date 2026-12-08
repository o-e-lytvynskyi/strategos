package dev.strategos.mod.server.match;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.SliceMaterials;
import dev.strategos.core.sim.nav.VoxelSlice;
import java.util.Arrays;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/** An AI start's Y comes from the area's captured floor, as an absolute Y (M13 T9 review). */
class SkirmishFloorsTest {
    private static final int HEIGHT = 32;
    private static final int BASE = 40;
    private static final int MIN_Y = -64;

    /** Ground up to band {@code ground} everywhere; a one-block ledge in column (3, 3) that stands one block higher. */
    private static TerrainPage page(int ground) {
        short[] voxels = new short[VoxelSlice.SIDE * VoxelSlice.SIDE * HEIGHT];
        Arrays.fill(voxels, BlockClass.AIR);
        for (int x = 0; x < VoxelSlice.SIDE; x++) {
            for (int z = 0; z < VoxelSlice.SIDE; z++) {
                for (int y = 0; y <= ground; y++) {
                    voxels[VoxelSlice.index(x, y, z, HEIGHT)] = BlockClass.SOLID;
                }
            }
        }
        voxels[VoxelSlice.index(3, ground + 1, 3, HEIGHT)] = BlockClass.SOLID;
        VoxelSlice slice = new VoxelSlice(HEIGHT, BASE, voxels, SliceMaterials.none());
        return TerrainPage.build(new PageCoord(0, 0), slice, new PageBuilder(MobilityClass.INFANTRY));
    }

    @Test
    void theFloorIsAbsoluteAndComesFromTheStoredPageBand() {
        TerrainPage page = page(5);

        // standing on band 5's top: block Y = MIN_Y + BASE + 6
        assertThat(Skirmishes.floorAt(page, 8, 8, MIN_Y, 0)).isEqualTo(OptionalInt.of(MIN_Y + BASE + 6));
        assertThat(Skirmishes.floorAt(page, 3, 3, MIN_Y, 0))
                .as("the ledge's top")
                .isEqualTo(OptionalInt.of(MIN_Y + BASE + 7));
    }
}
