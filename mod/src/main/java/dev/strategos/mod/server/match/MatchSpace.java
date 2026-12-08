package dev.strategos.mod.server.match;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.space.ChunkMask;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

/**
 * Where a match lives in one level: {@code sizeX} x {@code sizeZ} blocks from {@code origin} and the block band
 * {@code minY..maxY}, both ends included; the origin's Y is the band's bottom. Match-local X and Z are offsets from the
 * origin; Y stays absolute, as in {@link MatchBounds}. Open-world area matches carry a chunk-aligned {@code mask};
 * arena and region spaces leave {@code mask} null.
 */
public record MatchSpace(
        ResourceKey<Level> level,
        BlockPos origin,
        int sizeX,
        int sizeZ,
        int minY,
        int maxY,
        @Nullable ChunkMask mask) {
    /** Decoding reports a bad value as an error, never by throwing. */
    public static final Codec<MatchSpace> CODEC = Raw.CODEC.flatXmap(Raw::toSpace, Raw::of);

    public MatchSpace {
        String problem = problem(origin, sizeX, sizeZ, minY, maxY, mask);
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
    }

    /** An unmasked box space (arena, region, or GameTest). */
    public MatchSpace(ResourceKey<Level> level, BlockPos origin, int sizeX, int sizeZ, int minY, int maxY) {
        this(level, origin, sizeX, sizeZ, minY, maxY, null);
    }

    /** A GameTest's bounds, the whole structure: the box's lower corner is the origin, its blocks the band. */
    public static MatchSpace fromBounds(ResourceKey<Level> level, AABB bounds) {
        int x0 = floor(bounds.minX);
        int z0 = floor(bounds.minZ);
        return fromBounds(level, bounds, 0, 0, ceil(bounds.maxX) - x0, ceil(bounds.maxZ) - z0);
    }

    /** A {@code sizeX} x {@code sizeZ} part of a GameTest's bounds, {@code offsetX}, {@code offsetZ} from its corner. */
    public static MatchSpace fromBounds(
            ResourceKey<Level> level, AABB bounds, int offsetX, int offsetZ, int sizeX, int sizeZ) {
        int x0 = floor(bounds.minX);
        int z0 = floor(bounds.minZ);
        if (offsetX < 0
                || offsetZ < 0
                || offsetX + sizeX > ceil(bounds.maxX) - x0
                || offsetZ + sizeZ > ceil(bounds.maxZ) - z0) {
            throw new IllegalArgumentException("a " + sizeX + " x " + sizeZ + " space at offset (" + offsetX + ", "
                    + offsetZ + ") does not fit in " + bounds);
        }
        int minY = floor(bounds.minY);
        return new MatchSpace(
                level, new BlockPos(x0 + offsetX, minY, z0 + offsetZ), sizeX, sizeZ, minY, ceil(bounds.maxY) - 1);
    }

    /** {@code sizeX} x {@code sizeZ} around {@code centre}, from {@code below} blocks under it to {@code above} over. */
    public static MatchSpace centredOn(
            ResourceKey<Level> level, BlockPos centre, int sizeX, int sizeZ, int below, int above) {
        int minY = centre.getY() - below;
        return new MatchSpace(
                level,
                new BlockPos(centre.getX() - sizeX / 2, minY, centre.getZ() - sizeZ / 2),
                sizeX,
                sizeZ,
                minY,
                centre.getY() + above);
    }

    public double worldX(double localX) {
        return origin.getX() + localX;
    }

    public double worldZ(double localZ) {
        return origin.getZ() + localZ;
    }

    public double localX(double worldX) {
        return worldX - origin.getX();
    }

    public double localZ(double worldZ) {
        return worldZ - origin.getZ();
    }

    /** Whether the block is inside (and in the mask, for an area); the level is the caller's to check. */
    public boolean contains(BlockPos pos) {
        int lx = pos.getX() - origin.getX();
        int lz = pos.getZ() - origin.getZ();
        return lx >= 0
                && lx < sizeX
                && lz >= 0
                && lz < sizeZ
                && pos.getY() >= minY
                && pos.getY() <= maxY
                && (mask == null || mask.containsBlock(lx, lz));
    }

    /** In the same level and closer than {@code margin} blocks on every axis: a gap of {@code margin} is apart. */
    public boolean overlaps(MatchSpace other, int margin) {
        boolean boxOverlap = level.equals(other.level)
                && near(
                        origin.getX(),
                        origin.getX() + sizeX,
                        other.origin.getX(),
                        other.origin.getX() + other.sizeX,
                        margin)
                && near(
                        origin.getZ(),
                        origin.getZ() + sizeZ,
                        other.origin.getZ(),
                        other.origin.getZ() + other.sizeZ,
                        margin)
                && near(minY, maxY + 1, other.minY, other.maxY + 1, margin);
        if (!boxOverlap) {
            return false;
        }
        if (mask == null && other.mask == null) {
            return true;
        }
        return masksOverlap(this, other, margin);
    }

    private static boolean masksOverlap(MatchSpace a, MatchSpace b, int margin) {
        int aMinCx = a.origin.getX() >> 4;
        int aMinCz = a.origin.getZ() >> 4;
        int aChunksX = ((a.origin.getX() + a.sizeX - 1) >> 4) - aMinCx + 1;
        int aChunksZ = ((a.origin.getZ() + a.sizeZ - 1) >> 4) - aMinCz + 1;
        for (int i = 0; i < aChunksX; i++) {
            int cx = aMinCx + i;
            for (int j = 0; j < aChunksZ; j++) {
                if (a.mask != null && !a.mask.contains(i, j)) {
                    continue;
                }
                int cz = aMinCz + j;
                int ax0 = Math.max(a.origin.getX(), cx << 4);
                int ax1 = Math.min(a.origin.getX() + a.sizeX, (cx + 1) << 4);
                int az0 = Math.max(a.origin.getZ(), cz << 4);
                int az1 = Math.min(a.origin.getZ() + a.sizeZ, (cz + 1) << 4);
                if (b.intersectsBox(ax0, ax1, az0, az1, margin)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean intersectsBox(int x0, int x1, int z0, int z1, int margin) {
        if (!near(origin.getX(), origin.getX() + sizeX, x0, x1, margin)
                || !near(origin.getZ(), origin.getZ() + sizeZ, z0, z1, margin)) {
            return false;
        }
        if (mask == null) {
            return true;
        }
        int minCx = Math.max(0, ((x0 - margin) - origin.getX()) >> 4);
        int maxCx = Math.min(mask.chunksX() - 1, ((x1 - 1 + margin) - origin.getX()) >> 4);
        int minCz = Math.max(0, ((z0 - margin) - origin.getZ()) >> 4);
        int maxCz = Math.min(mask.chunksZ() - 1, ((z1 - 1 + margin) - origin.getZ()) >> 4);
        for (int cx = minCx; cx <= maxCx; cx++) {
            int bx0 = origin.getX() + (cx << 4);
            int bx1 = bx0 + ChunkMask.CHUNK;
            if (!near(bx0, bx1, x0, x1, margin)) {
                continue;
            }
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (!mask.contains(cx, cz)) {
                    continue;
                }
                int bz0 = origin.getZ() + (cz << 4);
                int bz1 = bz0 + ChunkMask.CHUNK;
                if (near(bz0, bz1, z0, z1, margin)) {
                    return true;
                }
            }
        }
        return false;
    }

    public ChunkPos minChunk() {
        return new ChunkPos(origin.getX() >> 4, origin.getZ() >> 4);
    }

    public ChunkPos maxChunk() {
        return new ChunkPos((origin.getX() + sizeX - 1) >> 4, (origin.getZ() + sizeZ - 1) >> 4);
    }

    /** The core's view of this space, with units standing at {@code flatFloorY}. */
    public MatchBounds toBounds(double flatFloorY) {
        return new MatchBounds(sizeX, sizeZ, minY, maxY, flatFloorY, mask);
    }

    /** Half-open intervals [a0, a1) and [b0, b1) whose gap is under {@code margin}. */
    private static boolean near(int a0, int a1, int b0, int b1, int margin) {
        return b0 - a1 < margin && a0 - b1 < margin;
    }

    private static int floor(double v) {
        return (int) Math.floor(v);
    }

    private static int ceil(double v) {
        return (int) Math.ceil(v);
    }

    private static @Nullable String problem(
            BlockPos origin, int sizeX, int sizeZ, int minY, int maxY, @Nullable ChunkMask mask) {
        if (sizeX < 1 || sizeZ < 1) {
            return "match space " + sizeX + " x " + sizeZ + " must be at least 1 x 1";
        }
        if (maxY < minY) {
            return "match space Y band " + minY + ".." + maxY + " is empty";
        }
        if (mask != null) {
            if ((origin.getX() & 15) != 0 || (origin.getZ() & 15) != 0) {
                return "masked match space origin " + origin.toShortString() + " must be chunk-aligned";
            }
            if (sizeX % ChunkMask.CHUNK != 0
                    || sizeZ % ChunkMask.CHUNK != 0
                    || mask.chunksX() != sizeX / ChunkMask.CHUNK
                    || mask.chunksZ() != sizeZ / ChunkMask.CHUNK) {
                return "mask " + mask.chunksX() + " x " + mask.chunksZ() + " chunks does not tile " + sizeX + " x "
                        + sizeZ;
            }
        }
        return null;
    }

    private record Raw(
            ResourceKey<Level> level,
            BlockPos origin,
            int sizeX,
            int sizeZ,
            int minY,
            int maxY,
            Optional<ChunkMask> mask) {
        static final Codec<Raw> CODEC = RecordCodecBuilder.create(i -> i.group(
                        ResourceKey.codec(Registries.DIMENSION).fieldOf("level").forGetter(Raw::level),
                        BlockPos.CODEC.fieldOf("origin").forGetter(Raw::origin),
                        Codec.INT.fieldOf("sizeX").forGetter(Raw::sizeX),
                        Codec.INT.fieldOf("sizeZ").forGetter(Raw::sizeZ),
                        Codec.INT.fieldOf("minY").forGetter(Raw::minY),
                        Codec.INT.fieldOf("maxY").forGetter(Raw::maxY),
                        ChunkMask.CODEC.optionalFieldOf("mask").forGetter(Raw::mask))
                .apply(i, Raw::new));

        static DataResult<Raw> of(MatchSpace s) {
            return DataResult.success(new Raw(
                    s.level(), s.origin(), s.sizeX(), s.sizeZ(), s.minY(), s.maxY(), Optional.ofNullable(s.mask())));
        }

        DataResult<MatchSpace> toSpace() {
            ChunkMask m = mask.orElse(null);
            String problem = problem(origin, sizeX, sizeZ, minY, maxY, m);
            return problem == null
                    ? DataResult.success(new MatchSpace(level, origin, sizeX, sizeZ, minY, maxY, m))
                    : DataResult.error(() -> problem);
        }
    }
}
