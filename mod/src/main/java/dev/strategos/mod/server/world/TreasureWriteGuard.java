package dev.strategos.mod.server.world;

import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

/** Checks the live claim and the block/owner at the moment a delayed operation will be applied. */
record TreasureWriteGuard(int markerOwner, BlockState marker, boolean removal, BooleanSupplier active) {
    static int ownerFor(int id) {
        if (id <= 0) {
            throw new IllegalArgumentException("invalid treasure id " + id);
        }
        return -id;
    }

    boolean allows(ServerLevel level, BlockPos pos, BlockState current, int match, int ownerMatch, int owner) {
        return removal
                ? remove(match, markerOwner, ownerMatch, owner, current.is(marker.getBlock()))
                : place(active.getAsBoolean(), owner, current.canBeReplaced(), marker.canSurvive(level, pos));
    }

    static boolean place(boolean active, int owner, boolean replaceable, boolean supported) {
        return active && owner == 0 && replaceable && supported;
    }

    static boolean remove(int match, int markerOwner, int ownerMatch, int owner, boolean sameBlock) {
        return match == ownerMatch && owner == markerOwner && sameBlock;
    }
}
