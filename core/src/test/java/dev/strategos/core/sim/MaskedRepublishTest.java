package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.SliceMaterials;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * M13 T16b (§1.6 row 3): in a masked space a page captured again as it was is counted but changes nothing: the grid is
 * not rebuilt and its graphs are not touched. An arena publishes every page it is given, as before.
 */
final class MaskedRepublishTest {
    private static final int BOX = 4;

    private static TerrainPage page(int px, int pz, boolean wall) {
        int height = 16;
        short[] voxels = new short[VoxelSlice.SIDE * VoxelSlice.SIDE * height];
        Arrays.fill(voxels, BlockClass.AIR);
        for (int x = 0; x < VoxelSlice.SIDE; x++) {
            for (int z = 0; z < VoxelSlice.SIDE; z++) {
                voxels[VoxelSlice.index(x, 0, z, height)] = BlockClass.SOLID;
            }
        }
        if (wall) {
            for (int z = 0; z < 12; z++) {
                voxels[VoxelSlice.index(7, 1, z, height)] = BlockClass.SOLID;
            }
        }
        VoxelSlice slice = new VoxelSlice(height, 0, voxels, SliceMaterials.none());
        return TerrainPage.build(
                new PageCoord(px, pz), slice, new PageBuilder(MobilityClass.INFANTRY), TerrainPage.UNKNOWN);
    }

    private static SimHarness harness(boolean masked) {
        ChunkMask mask = masked ? ChunkMask.full(BOX, BOX) : null;
        return SimHarness.builder()
                .bounds(new MatchBounds(BOX * 16, BOX * 16, 0, 16, 1.0, mask))
                .build();
    }

    private static void fill(SimHarness h) {
        for (int p = 0; p < BOX * BOX; p++) {
            h.publish(page(p % BOX, p / BOX, false));
        }
        for (int i = 0; i < 12; i++) {
            h.step(); // the graphs catch up
        }
    }

    @Test
    void anIdenticalRepublishInAMaskedSpaceRebuildsNothing() {
        SimHarness h = harness(true);
        fill(h);
        SurfaceGrid before = h.queries().surfaces();
        long published = h.queries().pagePublications();
        long changed = h.queries().pagePublicationsChanged();
        assertThat(published).isEqualTo(BOX * BOX);
        assertThat(changed).isEqualTo(BOX * BOX);

        h.publish(page(1, 1, false));
        h.publish(page(2, 1, false));
        h.step();
        h.step();
        assertThat(h.queries().pagePublications()).as("ingested").isEqualTo(published + 2);
        assertThat(h.queries().pagePublicationsChanged()).as("changed").isEqualTo(changed);
        assertThat(h.queries().surfaces()).as("the grid is the same one").isSameAs(before);

        h.publish(page(1, 1, true));
        h.step();
        assertThat(h.queries().pagePublicationsChanged()).isEqualTo(changed + 1);
        assertThat(h.queries().surfaces().version()).isGreaterThan(before.version());
    }

    @Test
    void anArenaStillRebuildsOnEveryPublication() {
        SimHarness h = harness(false);
        fill(h);
        long version = h.queries().surfaces().version();
        h.publish(page(1, 1, false));
        h.step();
        assertThat(h.queries().surfaces().version()).isEqualTo(version + 1);
    }
}
