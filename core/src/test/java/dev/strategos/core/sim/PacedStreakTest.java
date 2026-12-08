package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.NavContent;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import org.junit.jupiter.api.Test;

/**
 * M13 T16b: on a masked match's ticks that publish pages the clusters wait (the portals come first), but only for
 * {@code STREAK} (3) ticks in a row: with a page published every tick, the first cluster is rebuilt on the 4th, and
 * the busy-tick count stops at 3 rather than growing.
 */
final class PacedStreakTest {
    private static final int PAGES_X = 16;
    private static final int PAGES_Z = 8;

    @Test
    void tenConsecutivePublishingTicksRebuildAClusterOnTheFourth() {
        MatchBounds bounds = new MatchBounds(PAGES_X * 16, PAGES_Z * 16, 0, 16, 1.0, ChunkMask.full(PAGES_X, PAGES_Z));
        SimHarness h = SimHarness.builder()
                .bounds(bounds)
                .rules(MatchRules.DEFAULTS.withResidentPages(MatchRules.MIN_RESIDENT_PAGES))
                .build();
        VoxelWorld world = VoxelFixtures.flat(PAGES_X * 16, PAGES_Z * 16, 16, 1);
        h.publishAll(world);
        h.runTicks(5);
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        SurfaceGrid start = h.queries().surfaces();
        int[] rebuiltAfter = new int[11];
        for (int tick = 1; tick <= 10; tick++) {
            int px = 1 + (tick % 3);
            int pz = 1 + (tick % 2);
            world.fill(px * 16 + tick, 1, pz * 16, px * 16 + tick, 3, pz * 16 + 1, VoxelFixtures.SOLID);
            PageCoord coord = new PageCoord(px, pz);
            h.publish(TerrainPage.build(coord, world.slice(coord), builder));
            h.runTicks(1);
            rebuiltAfter[tick] = NavContent.clustersRebuilt(start, h.queries().surfaces());
        }
        for (int tick = 1; tick <= 3; tick++) {
            assertThat(rebuiltAfter[tick])
                    .as("clusters rebuilt after busy tick %d", tick)
                    .isZero();
        }
        assertThat(rebuiltAfter[4])
                .as("clusters rebuilt after the 4th busy tick")
                .isPositive();
        assertThat(h.core().snapshot().residency().nav().busy())
                .as("the busy-tick count stops at STREAK")
                .isEqualTo(3);
    }
}
