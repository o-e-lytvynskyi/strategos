package dev.strategos.mod.server.world;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.world.WritePriority;
import dev.strategos.core.sim.world.WriteScheduler;
import dev.strategos.core.sim.world.WriteSite;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.Test;

/**
 * M13 T7 (PATH-13): L2 tests for the per-chunk unloaded-write queue and {@link BlockWriter}'s loaded vs unloaded
 * queueing and budget-capped flush on load, without a server.
 */
class ChunkWriteQueueTest {
    @Test
    void laterWriteReplacesEarlierAtSamePosition() {
        ChunkWriteQueue<String> queue = new ChunkWriteQueue<>();
        BlockPos pos = new BlockPos(35, 64, 19); // chunk (2, 1)
        BlockPos other = new BlockPos(36, 64, 19); // same chunk
        BlockPos far = new BlockPos(80, 64, 19); // chunk (5, 1)

        queue.enqueue(1, pos, "first");
        queue.enqueue(1, other, "other");
        queue.enqueue(1, pos, "second");
        queue.enqueue(2, far, "far");

        assertThat(queue.pending()).isEqualTo(3);
        assertThat(queue.pendingInChunk(2, 1)).isEqualTo(2);
        assertThat(queue.pendingInChunk(5, 1)).isEqualTo(1);

        List<String> drained = new ArrayList<>();
        queue.drainChunk(2, 1, drained::add);
        assertThat(drained).containsExactly("second", "other");
        assertThat(queue.pendingInChunk(2, 1)).isZero();
        assertThat(queue.pending()).isEqualTo(1);

        queue.dropMatch(2);
        assertThat(queue.pending()).isZero();
    }

    @Test
    void flushOnLoadAppliesAtMostBudgetPerTick() {
        BlockWriter writer = new BlockWriter(WriteScheduler.BUDGET, 1024);
        BlockWriter.LevelWrites writes = BlockWriter.newLevelWrites();
        WriteSite site = new WriteSite(1, 1);
        BlockState stone = Blocks.STONE.defaultBlockState();
        int total = WriteScheduler.BUDGET * 2 + 17;

        for (int i = 0; i < total; i++) {
            BlockPos pos = new BlockPos(i % 16, 64 + (i / 256), (i / 16) % 16);
            writer.enqueue(writes, false, site, WritePriority.CONSTRUCTION, pos, stone, 0);
        }

        assertThat(writes.scheduler.pending()).isZero();
        assertThat(writes.deferred.pending()).isEqualTo(total);

        // A later write to an already-queued position replaces the earlier one before chunk load.
        BlockPos replaced = new BlockPos(0, 64, 0);
        BlockState oak = Blocks.OAK_PLANKS.defaultBlockState();
        writer.enqueue(writes, false, site, WritePriority.CONSTRUCTION, replaced, oak, 7);
        assertThat(writes.deferred.pending()).isEqualTo(total);

        writer.onChunkLoad(writes, 0, 0);
        assertThat(writes.deferred.pending()).isZero();
        assertThat(writes.scheduler.pending()).isEqualTo(total);

        List<BlockWriter.Pending> tick0 = new ArrayList<>();
        writer.drain(writes, 0, WriteScheduler.BUDGET, (s, p) -> tick0.add(p));
        assertThat(tick0).hasSize(WriteScheduler.BUDGET);
        assertThat(tick0.getFirst().pos()).isEqualTo(replaced);
        assertThat(tick0.getFirst().state()).isEqualTo(oak);
        assertThat(tick0.getFirst().owner()).isEqualTo(7);

        // Site burst cooldown prevents more writes until BURST_INTERVAL ticks later.
        List<BlockWriter.Pending> tick1 = new ArrayList<>();
        writer.drain(writes, 1, WriteScheduler.BUDGET, (s, p) -> tick1.add(p));
        assertThat(tick1).isEmpty();

        List<BlockWriter.Pending> tick4 = new ArrayList<>();
        writer.drain(writes, WriteScheduler.BURST_INTERVAL, WriteScheduler.BUDGET, (s, p) -> tick4.add(p));
        assertThat(tick4).hasSize(WriteScheduler.BUDGET);

        List<BlockWriter.Pending> tick8 = new ArrayList<>();
        writer.drain(writes, WriteScheduler.BURST_INTERVAL * 2L, WriteScheduler.BUDGET, (s, p) -> tick8.add(p));
        assertThat(tick8).hasSize(17);
        assertThat(writes.scheduler.pending()).isZero();
    }

    @Test
    void writesToLoadedChunksGoDirectlyToSchedulerUnchanged() {
        BlockWriter writer = new BlockWriter(WriteScheduler.BUDGET, 1024);
        BlockWriter.LevelWrites writes = BlockWriter.newLevelWrites();
        WriteSite site = new WriteSite(1, 1);
        BlockPos pos = new BlockPos(4, 64, 4);

        writer.enqueue(writes, true, site, WritePriority.CONSTRUCTION, pos, Blocks.STONE.defaultBlockState(), 0);
        writer.enqueue(writes, true, site, WritePriority.CONSTRUCTION, pos, Blocks.AIR.defaultBlockState(), 0);

        assertThat(writes.deferred.pending()).isZero();
        assertThat(writes.scheduler.pending()).isEqualTo(2);

        List<BlockState> states = new ArrayList<>();
        writer.drain(writes, 0, WriteScheduler.BUDGET, (s, p) -> states.add(p.state()));
        assertThat(states).containsExactly(Blocks.STONE.defaultBlockState(), Blocks.AIR.defaultBlockState());
    }

    @Test
    void thePropertiesOfAnUnloadedBlockWaitForItsChunkAndTheLastOneWins() {
        BlockWriter writer = new BlockWriter(WriteScheduler.BUDGET, 1024);
        BlockWriter.LevelWrites writes = BlockWriter.newLevelWrites();
        WriteSite site = new WriteSite(1, 1);
        BlockPos crop = new BlockPos(35, 64, 19); // chunk (2, 1)
        BlockPos replaced = new BlockPos(36, 64, 19);
        BlockPos elsewhere = new BlockPos(80, 64, 19); // chunk (5, 1)

        assertThat(writer.enqueueProperties(writes, site, WritePriority.CONSTRUCTION, crop, "[age=1]", 0))
                .isTrue();
        assertThat(writer.enqueueProperties(writes, site, WritePriority.CONSTRUCTION, crop, "[age=2]", 0))
                .isTrue();
        writer.enqueueProperties(writes, site, WritePriority.CONSTRUCTION, replaced, "[age=3]", 0);
        writer.enqueueProperties(writes, site, WritePriority.CONSTRUCTION, elsewhere, "[age=3]", 0);
        assertThat(writes.properties.pending()).as("one per block").isEqualTo(3);
        assertThat(writes.scheduler.pending())
                .as("nothing is written before the load")
                .isZero();

        BlockState wheat = Blocks.WHEAT.defaultBlockState();
        writer.onChunkLoad(writes, 2, 1, pos -> pos.equals(replaced) ? Blocks.STONE.defaultBlockState() : wheat);

        List<BlockState> written = new ArrayList<>();
        writes.scheduler.forEachPending(1, w -> written.add(w.state()));
        assertThat(written)
                .as("the crop's last age; the replaced block lacks the property")
                .hasSize(1);
        assertThat(written.getFirst().getValue(CropBlock.AGE)).isEqualTo(2);
        assertThat(writes.properties.pending())
                .as("the other chunk's still waits")
                .isEqualTo(1);

        writes.properties.dropMatch(1);
        assertThat(writes.properties.pending())
                .as("a match's end drops what it kept")
                .isZero();
    }

    @Test
    void thePropertiesKeptForUnloadedChunksAreBounded() {
        BlockWriter writer = new BlockWriter(WriteScheduler.BUDGET, 1024);
        BlockWriter.LevelWrites writes = BlockWriter.newLevelWrites();
        WriteSite site = new WriteSite(1, 1);
        for (int i = 0; i < BlockWriter.PROPERTY_CAP; i++) {
            assertThat(writer.enqueueProperties(
                            writes, site, WritePriority.CONSTRUCTION, new BlockPos(i, 64, 0), "[age=1]", 0))
                    .isTrue();
        }
        assertThat(writer.enqueueProperties(
                        writes, site, WritePriority.CONSTRUCTION, new BlockPos(-1, 64, 0), "[age=1]", 0))
                .as("a further block is dropped")
                .isFalse();
        assertThat(writer.enqueueProperties(
                        writes, site, WritePriority.CONSTRUCTION, new BlockPos(0, 64, 0), "[age=2]", 0))
                .as("a block already kept is replaced")
                .isTrue();
        assertThat(writes.properties.pending()).isEqualTo(BlockWriter.PROPERTY_CAP);
    }
}
