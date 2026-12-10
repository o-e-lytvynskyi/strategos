package dev.strategos.mod.client.rts;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.WaterCells;
import dev.strategos.mod.server.world.BlockClassTable;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SeaPickleBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * PATH-14 on the client: the column reader the placement ghost uses reads the loaded blocks as the server's table
 * classifies them, so the server's naval-cell rule ({@link WaterCells#navalTop}) applies to them unchanged: a run of
 * two water blocks is a naval cell, a sea pickle on its bed keeps it one, one block is none, and a column whose chunk
 * is not loaded is air.
 */
class ClientColumnsTest {
    private static final BlockClassTable TABLE = BlockClassTable.build(block -> null);

    /** A level of {@code blocks}, stone below y 0 and air elsewhere. */
    private static final class Blocks3 implements BlockGetter {
        final Map<BlockPos, BlockState> blocks = new HashMap<>();

        @Override
        public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            BlockState state = blocks.get(pos);
            return state != null
                    ? state
                    : pos.getY() < 0 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState();
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public int getHeight() {
            return 16;
        }

        @Override
        public int getMinBuildHeight() {
            return 0;
        }
    }

    private static ClientColumns columns(Blocks3 level) {
        return new ClientColumns(level, (cx, cz) -> cx == 0 && cz == 0, TABLE, 0, 0, 0, 7);
    }

    @Test
    void aTwoDeepRunIsANavalCellAndASeaPickleOnItsBedDoesNotBreakIt() {
        Blocks3 level = new Blocks3();
        level.blocks.put(new BlockPos(3, 0, 3), Blocks.WATER.defaultBlockState());
        level.blocks.put(new BlockPos(3, 1, 3), Blocks.WATER.defaultBlockState());
        level.blocks.put(
                new BlockPos(4, 0, 3),
                Blocks.SEA_PICKLE.defaultBlockState().setValue(SeaPickleBlock.WATERLOGGED, true));
        level.blocks.put(new BlockPos(4, 1, 3), Blocks.WATER.defaultBlockState());
        level.blocks.put(new BlockPos(5, 0, 3), Blocks.WATER.defaultBlockState()); // one deep
        ClientColumns c = columns(level);

        assertThat(WaterCells.navalTop(c, 3, 3)).isEqualTo(1);
        assertThat(WaterCells.navalTop(c, 4, 3))
                .as("a waterlogged pickle is still water")
                .isEqualTo(1);
        assertThat(WaterCells.navalTop(c, 5, 3)).as("a shallow").isEqualTo(-1);
        assertThat(WaterCells.navalTop(c, 6, 3)).as("dry").isEqualTo(-1);
        assertThat(BlockClass.is(c.get(3, 0, 3), BlockClass.WATER)).isTrue();
        assertThat(c.get(3, 0, 3)).isEqualTo(BlockClass.forSlice(TABLE.classOf(Blocks.WATER.defaultBlockState())));
        assertThat(c.floor(3, 3)).as("water is no land").isNaN();
    }

    @Test
    void aColumnWhoseChunkIsNotLoadedIsAirAndNoLand() {
        Blocks3 level = new Blocks3();
        ClientColumns c = new ClientColumns(level, (cx, cz) -> false, TABLE, 0, 0, 0, 7);

        assertThat(c.get(3, 0, 3)).isEqualTo(BlockClass.AIR);
        assertThat(c.floor(3, 3)).isNaN();
        assertThat(WaterCells.navalTop(c, 3, 3)).isEqualTo(-1);
        assertThat(c.height()).isEqualTo(8);
    }
}
