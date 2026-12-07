package dev.strategos.mod.server.world.archfixture;

import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** M13 T7's violating fixtures: synchronous chunk-loading calls in server world/body/match code. */
public final class ChunkLoadFixtures {
    private ChunkLoadFixtures() {}

    public static final class GetChunk {
        static Object read(ServerLevel level) {
            return level.getChunk(0, 0);
        }
    }

    public static final class GetChunkAt {
        static Object read(Level level, Object pos) {
            return level.getChunkAt(pos);
        }
    }

    public static final class CacheGetChunk {
        static Object read(ServerChunkCache cache) {
            return cache.getChunk(0, 0, ChunkStatus.FULL, true);
        }
    }

    public static final class SetBlock {
        static boolean write(Level level, Object pos, Object state) {
            return level.setBlock(pos, state, 3);
        }
    }

    public static final class GetBlockState {
        static Object read(ServerLevel level, Object pos) {
            return level.getBlockState(pos);
        }
    }

    public static final class GetBlockStateOfGetter {
        static Object read(BlockGetter getter, Object pos) {
            return getter.getBlockState(pos);
        }
    }

    public static final class GetFluidState {
        static Object read(ServerLevel level, Object pos) {
            return level.getFluidState(pos);
        }
    }

    public static final class GetBlockEntity {
        static Object read(ServerLevel level, Object pos) {
            return level.getBlockEntity(pos);
        }
    }

    /** Allowed by simple name so T9 can add Pregeneration without touching the rule. */
    public static final class Pregeneration {
        static Object read(Level level) {
            return level.getChunk(0, 0);
        }
    }
}
