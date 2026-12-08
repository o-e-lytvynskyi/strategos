package dev.strategos.mod.server.area;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.mod.server.match.MatchSpace;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/**
 * The chunk-aligned footprint of an open-world area (MAP-06, M13 §2.1, §1.6 row 4): at least {@value #MIN_CHUNKS} ×
 * {@value #MIN_CHUNKS} chunks, at most {@value #MAX_CHUNKS} × {@value #MAX_CHUNKS} chunks (2,048 × 2,048 blocks), with a
 * non-empty {@link ChunkMask}.
 */
public record AreaShape(int originChunkX, int originChunkZ, ChunkMask mask) {
    public static final int MIN_CHUNKS = 8;
    public static final int MAX_CHUNKS = MatchBounds.MAX_SIZE / ChunkMask.CHUNK;

    public static final Codec<AreaShape> CODEC = Raw.CODEC.flatXmap(Raw::toShape, Raw::of);

    public AreaShape {
        String problem = problem(mask);
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
    }

    public int chunksX() {
        return mask.chunksX();
    }

    public int chunksZ() {
        return mask.chunksZ();
    }

    public int minBlockX() {
        return originChunkX << 4;
    }

    public int minBlockZ() {
        return originChunkZ << 4;
    }

    public int sizeX() {
        return mask.chunksX() << 4;
    }

    public int sizeZ() {
        return mask.chunksZ() << 4;
    }

    public int chunkCount() {
        return mask.count();
    }

    /** Whether world chunk {@code (worldChunkX, worldChunkZ)} is inside this area's mask. */
    public boolean containsChunk(int worldChunkX, int worldChunkZ) {
        return mask.contains(worldChunkX - originChunkX, worldChunkZ - originChunkZ);
    }

    /** Whether world column {@code (worldX, worldZ)} is inside this area's mask. */
    public boolean containsBlock(int worldX, int worldZ) {
        return containsChunk(worldX >> 4, worldZ >> 4);
    }

    /**
     * All in-mask world chunks in the mask's ascending bit order ({@code cx * chunksZ + cz}, so {@code cx} outer, {@code
     * cz} inner). Index {@code i} in this list is the chunk addressed by pregeneration cursor {@code i}.
     */
    public List<ChunkPos> orderedChunks() {
        List<ChunkPos> result = new ArrayList<>(mask.count());
        int cxMax = mask.chunksX();
        int czMax = mask.chunksZ();
        for (int cx = 0; cx < cxMax; cx++) {
            for (int cz = 0; cz < czMax; cz++) {
                if (mask.contains(cx, cz)) {
                    result.add(new ChunkPos(originChunkX + cx, originChunkZ + cz));
                }
            }
        }
        return result;
    }

    /** The first in-mask chunk in ascending bit order ({@code cx} outer, {@code cz} inner). */
    public ChunkPos anchorChunk() {
        int cxMax = mask.chunksX();
        int czMax = mask.chunksZ();
        for (int cx = 0; cx < cxMax; cx++) {
            for (int cz = 0; cz < czMax; cz++) {
                if (mask.contains(cx, cz)) {
                    return new ChunkPos(originChunkX + cx, originChunkZ + cz);
                }
            }
        }
        throw new IllegalStateException("empty area mask");
    }

    /** The {@link MatchSpace} spanning this area's bounding box and mask across {@code minY..maxY}. */
    public MatchSpace toMatchSpace(ResourceKey<Level> level, int minY, int maxY) {
        return new MatchSpace(level, new BlockPos(minBlockX(), minY, minBlockZ()), sizeX(), sizeZ(), minY, maxY, mask);
    }

    private record Raw(int originChunkX, int originChunkZ, ChunkMask mask) {
        static final Codec<Raw> CODEC = RecordCodecBuilder.create(i -> i.group(
                        Codec.INT.fieldOf("originChunkX").forGetter(Raw::originChunkX),
                        Codec.INT.fieldOf("originChunkZ").forGetter(Raw::originChunkZ),
                        ChunkMask.CODEC.fieldOf("mask").forGetter(Raw::mask))
                .apply(i, Raw::new));

        static DataResult<Raw> of(AreaShape shape) {
            return DataResult.success(new Raw(shape.originChunkX(), shape.originChunkZ(), shape.mask()));
        }

        DataResult<AreaShape> toShape() {
            String problem = problem(mask);
            return problem == null
                    ? DataResult.success(new AreaShape(originChunkX, originChunkZ, mask))
                    : DataResult.error(() -> problem);
        }
    }

    static @Nullable String problem(ChunkMask mask) {
        if (mask.chunksX() < MIN_CHUNKS
                || mask.chunksZ() < MIN_CHUNKS
                || mask.chunksX() > MAX_CHUNKS
                || mask.chunksZ() > MAX_CHUNKS) {
            return "area size " + mask.chunksX() + " x " + mask.chunksZ() + " chunks outside " + MIN_CHUNKS + ".."
                    + MAX_CHUNKS;
        }
        if (mask.count() <= 0) {
            return "area mask is empty";
        }
        return null;
    }
}
