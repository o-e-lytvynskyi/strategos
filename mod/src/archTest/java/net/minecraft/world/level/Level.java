package net.minecraft.world.level;

import net.minecraft.world.level.chunk.LevelChunk;

/** Same-named stubs for B7 and M13 T7's fixtures. */
public class Level {
    public boolean setBlock(Object pos, Object state, int flags) {
        return true;
    }

    public LevelChunk getChunk(int chunkX, int chunkZ) {
        return new LevelChunk();
    }

    public LevelChunk getChunkAt(Object pos) {
        return new LevelChunk();
    }

    public Object getBlockState(Object pos) {
        return new Object();
    }

    public Object getFluidState(Object pos) {
        return new Object();
    }

    public Object getBlockEntity(Object pos) {
        return null;
    }
}
