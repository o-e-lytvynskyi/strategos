package dev.strategos.mod.client.rts;

import dev.strategos.core.content.PlacementRules;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.WaterCells;
import dev.strategos.mod.server.world.BlockClassTable;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * What a client reads of a match's columns from the blocks it has loaded (BLD-02, PATH-14): the top standing floor,
 * leaves skipped and water no land, and the nav class of each block for the server's shore rule ({@link
 * dev.strategos.core.sim.nav.WaterCells}), through the same {@link BlockClassTable} that classifies the server's pages
 * (without the server's data-map overrides, which are not synced). A seam over {@link BlockGetter} and a chunk test so
 * it runs without a client.
 */
class ClientColumns implements WaterCells.Voxels {
    private final BlockGetter level;
    private final BiPredicate<Integer, Integer> chunkLoaded; // chunk x, chunk z
    private final BlockClassTable classes;
    private final int originX;
    private final int originZ;
    private final int minY;
    private final int maxY;
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

    ClientColumns(
            BlockGetter level,
            BiPredicate<Integer, Integer> chunkLoaded,
            BlockClassTable classes,
            int originX,
            int originZ,
            int minY,
            int maxY) {
        this.level = level;
        this.chunkLoaded = chunkLoaded;
        this.classes = classes;
        this.originX = originX;
        this.originZ = originZ;
        this.minY = minY;
        this.maxY = maxY;
    }

    private boolean loaded(int wx, int wz) {
        return chunkLoaded.test(wx >> 4, wz >> 4);
    }

    double floor(int x, int z) {
        int wx = originX + x;
        int wz = originZ + z;
        if (!loaded(wx, wz)) {
            return PlacementRules.NO_LAND;
        }
        for (int y = maxY; y >= minY; y--) {
            BlockState state = level.getBlockState(pos.set(wx, y, wz));
            if (state.getFluidState().is(FluidTags.WATER)) {
                return PlacementRules.NO_LAND;
            }
            if (state.isAir() || state.is(BlockTags.LEAVES)) {
                continue;
            }
            VoxelShape shape = state.getCollisionShape(level, pos);
            if (!shape.isEmpty()) {
                return y + shape.max(Direction.Axis.Y);
            }
        }
        return PlacementRules.NO_LAND;
    }

    @Override
    public int height() {
        return maxY - minY + 1;
    }

    int minY() {
        return minY;
    }

    /** The class of the block, air for a column whose chunk is not loaded. */
    @Override
    public short get(int x, int y, int z) {
        int wx = originX + x;
        int wz = originZ + z;
        if (!loaded(wx, wz)) {
            return BlockClass.AIR;
        }
        BlockPos at = pos.set(wx, minY + y, wz);
        short c = classes.classAt(level.getBlockState(at), level, at);
        return BlockClass.forSlice(c);
    }
}
