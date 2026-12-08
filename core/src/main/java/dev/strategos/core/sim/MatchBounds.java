package dev.strategos.core.sim;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.space.ChunkMask;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * A match's space: match-local X in [0, sizeX) and Z in [0, sizeZ), absolute Y in [minY, maxY]. {@code flatFloorY} is
 * M0's stand-in for terrain, the Y every unit stands on; M1 removes it with a snapshot migration. An open-world area
 * (MAP-06, M13 §2.1) adds its {@code mask}: only the chunks it holds are inside, and the box is chunk-aligned. An arena
 * has none, and its whole box is inside.
 */
@CoreApi
public record MatchBounds(
        int sizeX,
        int sizeZ,
        int minY,
        int maxY,
        double flatFloorY,
        @Nullable ChunkMask mask) {
    public static final int MAX_SIZE = 2048;
    public static final int MAX_HEIGHT = 512;

    /** Decoding reports a bad value as an error, never by throwing. */
    public static final Codec<MatchBounds> CODEC = Raw.CODEC.flatXmap(Raw::toBounds, Raw::of);

    public MatchBounds {
        String problem = problem(sizeX, sizeZ, minY, maxY, flatFloorY, mask);
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
    }

    /** An arena's bounds: the whole box. */
    public MatchBounds(int sizeX, int sizeZ, int minY, int maxY, double flatFloorY) {
        this(sizeX, sizeZ, minY, maxY, flatFloorY, null);
    }

    /** Whether ({@code x}, {@code z}) is inside: in the box and, for an area, in a chunk of its mask. */
    public boolean contains(double x, double z) {
        return x >= 0 && x < sizeX && z >= 0 && z < sizeZ && (mask == null || mask.containsBlock(x, z));
    }

    /** {@code p} moved inside the bounds, at least {@code margin} from every edge (of its chunk, in an area). */
    public Vec2d clamp(Vec2d p, double margin) {
        Vec2d boxed = new Vec2d(clamp(p.x(), margin, sizeX - margin), clamp(p.z(), margin, sizeZ - margin));
        return mask == null ? boxed : mask.clamp(boxed, margin);
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static @Nullable String problem(
            int sizeX, int sizeZ, int minY, int maxY, double flatFloorY, @Nullable ChunkMask mask) {
        if (sizeX < 1 || sizeX > MAX_SIZE || sizeZ < 1 || sizeZ > MAX_SIZE) {
            return "match size " + sizeX + " x " + sizeZ + " outside 1.." + MAX_SIZE;
        }
        if (maxY <= minY || maxY - minY > MAX_HEIGHT) {
            return "match height " + minY + ".." + maxY + " must be 1 to " + MAX_HEIGHT + " blocks";
        }
        if (!(flatFloorY >= minY && flatFloorY <= maxY)) {
            return "floor " + flatFloorY + " outside " + minY + ".." + maxY;
        }
        if (mask != null
                && (sizeX % ChunkMask.CHUNK != 0
                        || sizeZ % ChunkMask.CHUNK != 0
                        || mask.chunksX() != sizeX / ChunkMask.CHUNK
                        || mask.chunksZ() != sizeZ / ChunkMask.CHUNK)) {
            return "a mask of " + mask.chunksX() + " x " + mask.chunksZ() + " chunks does not tile " + sizeX + " x "
                    + sizeZ;
        }
        return null;
    }

    private record Raw(int sizeX, int sizeZ, int minY, int maxY, double flatFloorY, Optional<ChunkMask> mask) {
        static final Codec<Raw> CODEC = RecordCodecBuilder.create(i -> i.group(
                        Codec.INT.fieldOf("sizeX").forGetter(Raw::sizeX),
                        Codec.INT.fieldOf("sizeZ").forGetter(Raw::sizeZ),
                        Codec.INT.fieldOf("minY").forGetter(Raw::minY),
                        Codec.INT.fieldOf("maxY").forGetter(Raw::maxY),
                        Codec.DOUBLE.fieldOf("flatFloorY").forGetter(Raw::flatFloorY),
                        // written only for an area, so an arena's config encodes as before (M13 §0.3)
                        ChunkMask.CODEC.optionalFieldOf("mask").forGetter(Raw::mask))
                .apply(i, Raw::new));

        static DataResult<Raw> of(MatchBounds b) {
            return DataResult.success(
                    new Raw(b.sizeX(), b.sizeZ(), b.minY(), b.maxY(), b.flatFloorY(), Optional.ofNullable(b.mask())));
        }

        DataResult<MatchBounds> toBounds() {
            ChunkMask m = mask.orElse(null);
            String problem = problem(sizeX, sizeZ, minY, maxY, flatFloorY, m);
            return problem == null
                    ? DataResult.success(new MatchBounds(sizeX, sizeZ, minY, maxY, flatFloorY, m))
                    : DataResult.error(() -> problem);
        }
    }
}
