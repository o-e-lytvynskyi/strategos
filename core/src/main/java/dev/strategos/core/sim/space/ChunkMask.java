package dev.strategos.core.sim.space;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.shared.Vec2d;
import java.util.Arrays;
import java.util.List;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;

/**
 * The chunks of an open-world area inside its bounding box (MAP-06, M13 §2.1): a bitset over {@code chunksX ×
 * chunksZ} chunks of 16 × 16 columns, match-local, chunk {@code (cx, cz)} at bit {@code cx * chunksZ + cz}. An arena
 * has no mask: its whole box is inside. Immutable.
 */
@CoreApi
public final class ChunkMask {
    /** A chunk's side in blocks, which is also a page's. */
    public static final int CHUNK = 16;

    public static final Codec<ChunkMask> CODEC = Raw.CODEC.flatXmap(Raw::toMask, m -> DataResult.success(Raw.of(m)));

    private final int chunksX;
    private final int chunksZ;
    private final long[] bits;
    private final int count;

    private ChunkMask(int chunksX, int chunksZ, long[] bits) {
        this.chunksX = chunksX;
        this.chunksZ = chunksZ;
        this.bits = bits;
        int c = 0;
        for (long word : bits) {
            c += Long.bitCount(word);
        }
        this.count = c;
    }

    /** Every chunk of a {@code chunksX × chunksZ} box. */
    public static ChunkMask full(int chunksX, int chunksZ) {
        long[] bits = new long[words(chunksX, chunksZ)];
        for (int k = 0; k < chunksX * chunksZ; k++) {
            bits[k >>> 6] |= 1L << (k & 63);
        }
        return new ChunkMask(chunksX, chunksZ, bits);
    }

    /** The chunks for which {@code inside} holds. */
    public static ChunkMask of(int chunksX, int chunksZ, ChunkPredicate inside) {
        String problem = sizeProblem(chunksX, chunksZ);
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
        long[] bits = new long[words(chunksX, chunksZ)];
        for (int cx = 0; cx < chunksX; cx++) {
            for (int cz = 0; cz < chunksZ; cz++) {
                if (inside.test(cx, cz)) {
                    int k = cx * chunksZ + cz;
                    bits[k >>> 6] |= 1L << (k & 63);
                }
            }
        }
        return new ChunkMask(chunksX, chunksZ, bits);
    }

    /** A test of one chunk, match-local. */
    @FunctionalInterface
    public interface ChunkPredicate {
        boolean test(int cx, int cz);
    }

    public int chunksX() {
        return chunksX;
    }

    public int chunksZ() {
        return chunksZ;
    }

    /** The chunks inside. */
    public int count() {
        return count;
    }

    /** Whether every chunk of the box is inside. */
    public boolean isFull() {
        return count == chunksX * chunksZ;
    }

    /** Whether chunk ({@code cx}, {@code cz}) is inside; false outside the box. */
    public boolean contains(int cx, int cz) {
        if (cx < 0 || cz < 0 || cx >= chunksX || cz >= chunksZ) {
            return false;
        }
        int k = cx * chunksZ + cz;
        return (bits[k >>> 6] & (1L << (k & 63))) != 0;
    }

    /** Whether the column at match-local ({@code x}, {@code z}) is in a chunk inside. */
    public boolean containsBlock(double x, double z) {
        return x >= 0 && z >= 0 && contains((int) x >> 4, (int) z >> 4);
    }

    /**
     * {@code p} if its chunk is inside, otherwise the nearest point at least {@code margin} inside the nearest chunk
     * inside (ties by the lower chunk index), so the result is always inside.
     */
    public Vec2d clamp(Vec2d p, double margin) {
        if (containsBlock(p.x(), p.z())) {
            return p;
        }
        double m = Math.min(margin, CHUNK / 2.0);
        Vec2d best = p;
        double bestD = Double.POSITIVE_INFINITY;
        for (int cx = 0; cx < chunksX; cx++) {
            for (int cz = 0; cz < chunksZ; cz++) {
                if (!contains(cx, cz)) continue;
                double x = Math.max(cx * CHUNK + m, Math.min(p.x(), (cx + 1) * CHUNK - m));
                double z = Math.max(cz * CHUNK + m, Math.min(p.z(), (cz + 1) * CHUNK - m));
                double d = (x - p.x()) * (x - p.x()) + (z - p.z()) * (z - p.z());
                if (d < bestD) {
                    bestD = d;
                    best = new Vec2d(x, z);
                }
            }
        }
        return best;
    }

    /** {@code h} with the mask's size and chunks mixed in. */
    public long mix(long h) {
        h = Hasher.mix(h, chunksX);
        h = Hasher.mix(h, chunksZ);
        for (long word : bits) {
            h = Hasher.mix(h, word);
        }
        return h;
    }

    /** The bitset's words, for saving. */
    public long[] words() {
        return bits.clone();
    }

    @Override
    public boolean equals(@Nullable Object o) {
        return o instanceof ChunkMask m && m.chunksX == chunksX && m.chunksZ == chunksZ && Arrays.equals(m.bits, bits);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * chunksX + chunksZ) + Arrays.hashCode(bits);
    }

    @Override
    public String toString() {
        return "ChunkMask[" + chunksX + "x" + chunksZ + ", " + count + " inside]";
    }

    private static int words(int chunksX, int chunksZ) {
        return (chunksX * chunksZ + 63) >>> 6;
    }

    static @Nullable String sizeProblem(int chunksX, int chunksZ) {
        int max = dev.strategos.core.sim.MatchBounds.MAX_SIZE / CHUNK;
        if (chunksX < 1 || chunksZ < 1 || chunksX > max || chunksZ > max) {
            return "mask of " + chunksX + " x " + chunksZ + " chunks outside 1.." + max;
        }
        return null;
    }

    private record Raw(int chunksX, int chunksZ, List<Long> bits) {
        static final Codec<Raw> CODEC = RecordCodecBuilder.create(i -> i.group(
                        Codec.INT.fieldOf("chunksX").forGetter(Raw::chunksX),
                        Codec.INT.fieldOf("chunksZ").forGetter(Raw::chunksZ),
                        Codec.LONG.listOf().fieldOf("bits").forGetter(Raw::bits))
                .apply(i, Raw::new));

        static Raw of(ChunkMask m) {
            return new Raw(m.chunksX, m.chunksZ, LongStream.of(m.bits).boxed().toList());
        }

        DataResult<ChunkMask> toMask() {
            String problem = sizeProblem(chunksX, chunksZ);
            if (problem != null) {
                return DataResult.error(() -> problem);
            }
            if (bits.size() != words(chunksX, chunksZ)) {
                return DataResult.error(() -> "mask of " + chunksX + " x " + chunksZ + " needs "
                        + words(chunksX, chunksZ) + " words, not " + bits.size());
            }
            long[] words = bits.stream().mapToLong(Long::longValue).toArray();
            int used = chunksX * chunksZ;
            if ((used & 63) != 0 && (words[words.length - 1] >>> (used & 63)) != 0) {
                return DataResult.error(() -> "mask bits set beyond its " + used + " chunks");
            }
            ChunkMask m = new ChunkMask(chunksX, chunksZ, words);
            return m.count == 0 ? DataResult.error(() -> "an empty mask") : DataResult.success(m);
        }
    }
}
