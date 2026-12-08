package dev.strategos.mod.server.world;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.mod.server.match.MatchSpace;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

/** M13 T7: verifies {@link PageJobs#chunkLoaded} dirties only the pages overlapping the loaded chunk. */
class PageJobsChunkLoadTest {
    @Test
    void alignedChunkDirtiesOnlyItsOwnPage() {
        MatchSpace space = new MatchSpace(Level.OVERWORLD, new BlockPos(0, 0, 0), 64, 64, 0, 127);
        PageJobs jobs = new PageJobs(space, 1);

        jobs.chunkLoaded(2, 1, 10);
        assertThat(jobs.dirtyPages()).isEqualTo(1);

        // Outside the space: no page dirtied.
        jobs.chunkLoaded(4, 0, 10);
        assertThat(jobs.dirtyPages()).isEqualTo(1);
    }

    @Test
    void unalignedChunkDirtiesOverlappingPagesWithoutDuplicates() {
        MatchSpace space = new MatchSpace(Level.OVERWORLD, new BlockPos(8, 0, 8), 48, 48, 0, 127);
        PageJobs jobs = new PageJobs(space, 1);

        // Chunk (1, 1) covers x 16..31, z 16..31 -> overlaps pages (0,0), (1,0), (0,1), (1,1).
        jobs.chunkLoaded(1, 1, 5);
        assertThat(jobs.dirtyPages()).isEqualTo(4);

        // Repeating the load keeps dirtyPages unchanged.
        jobs.chunkLoaded(1, 1, 6);
        assertThat(jobs.dirtyPages()).isEqualTo(4);
    }
}
