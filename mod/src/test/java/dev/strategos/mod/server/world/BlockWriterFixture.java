package dev.strategos.mod.server.world;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** Access to the protected blocks of an offline match without a live server level. */
public final class BlockWriterFixture {
    private BlockWriterFixture() {}

    public static ProtectedBlockIndex protectedBlocks(BlockWriter writer, ResourceKey<Level> dimension) {
        return writer.protectedBlocks(dimension);
    }
}
