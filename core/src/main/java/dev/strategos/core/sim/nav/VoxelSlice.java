package dev.strategos.core.sim.nav;

import dev.strategos.core.protocol.WireException;
import dev.strategos.core.protocol.WireReader;
import dev.strategos.core.protocol.WireWriter;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.MatchBounds;
import java.util.Arrays;

/**
 * The block classes of one page's columns over the match's Y band: 16 x 16 columns of {@code height} voxels, stored x
 * then z then y. Immutable. Its canonical form, for the journal and the hash, is run-length per column.
 */
@CoreApi
public final class VoxelSlice implements WaterCells.Voxels {
    public static final int SIDE = 16;
    public static final int MAX_HEIGHT = 128;

    /** The bit of the first varint that says a base follows. */
    private static final int BASED = 0x100;

    private final int height;
    private final int base;
    private final short[] voxels;
    private final SliceMaterials materials;
    // Computed on first use: a rebuilt page decodes its slice and edits it, and neither copy's hash is ever read; the
    // two hashes of every voxel were most of a terrain rebuild's cost, the soaks' slowest ticks (M9 spec §1.6 row 27).
    // Benign race: every thread computes the same value; the volatile flag publishes the field written before it.
    private long hash;
    private volatile boolean hashed;

    /** {@code voxels} is copied; {@code POSITION_DEPENDENT} is cleared from every class. No materials. */
    public VoxelSlice(int height, short[] voxels) {
        this(height, voxels, SliceMaterials.none());
    }

    /** As {@link #VoxelSlice(int, short[])}, with the voxels' materials (ECO-02). */
    public VoxelSlice(int height, short[] voxels, SliceMaterials materials) {
        this(height, 0, voxels, materials);
    }

    /**
     * As {@link #VoxelSlice(int, short[], SliceMaterials)}, the band starting {@code base} whole blocks above the
     * match's bottom (PATH-13): 0 for every arena page, at most {@link MatchBounds#MAX_HEIGHT} - {@code height}.
     */
    public VoxelSlice(int height, int base, short[] voxels, SliceMaterials materials) {
        if (base < 0 || base > MatchBounds.MAX_HEIGHT - Math.min(height, MAX_HEIGHT)) {
            throw new IllegalArgumentException("slice base " + base + " outside the match's band");
        }
        if (height < 1 || height > MAX_HEIGHT) {
            throw new IllegalArgumentException("slice height " + height + " outside 1.." + MAX_HEIGHT);
        }
        if (voxels.length != SIDE * SIDE * height) {
            throw new IllegalArgumentException(voxels.length + " voxels for a slice of height " + height);
        }
        if (!materials.isEmpty() && materials.voxel(materials.size() - 1) >= voxels.length) {
            throw new IllegalArgumentException("a material voxel outside a slice of " + voxels.length);
        }
        this.height = height;
        this.base = base;
        this.voxels = new short[voxels.length];
        for (int i = 0; i < voxels.length; i++) {
            this.voxels[i] = BlockClass.forSlice(voxels[i]);
        }
        this.materials = materials;
    }

    @Override
    public int height() {
        return height;
    }

    /** The band's first level above the match's bottom, in blocks: 0 for an arena page (PATH-13). */
    public int base() {
        return base;
    }

    /** The blocks with a {@code resource_yield} entry (ECO-02); empty for most slices. */
    public SliceMaterials materials() {
        return materials;
    }

    /** The class at column (x, z), 0–15 each, and band level y, 0 to height - 1. */
    @Override
    public short get(int x, int y, int z) {
        return voxels[index(x, y, z, height)];
    }

    /** The voxel at column (x, z), 0–15 each, and band level y: the index {@link TerrainEdits} names. */
    public static int index(int x, int y, int z, int height) {
        return (x * SIDE + z) * height + y;
    }

    /** This slice with voxel {@code indices[k]} set to {@code classes[k]}, in order, so a later one wins. */
    public VoxelSlice edited(int[] indices, short[] classes) {
        short[] copy = voxels.clone();
        for (int k = 0; k < indices.length; k++) {
            copy[indices[k]] = classes[k];
        }
        return new VoxelSlice(height, base, copy, materials); // the core's nodes know which materials it removed
    }

    /**
     * Per column: the number of runs, then each run's class and length, as varints; then, only when there are any, the
     * materials ({@link SliceMaterials}). A page with a base starts with {@code height | 0x100} and the base; a base of
     * 0 leaves the bytes as they always were.
     */
    public byte[] encode() {
        WireWriter out = new WireWriter(1_024);
        if (base == 0) {
            out.writeVarInt(height);
        } else {
            out.writeVarInt(height | BASED);
            out.writeVarInt(base);
        }
        for (int column = 0; column < SIDE * SIDE; column++) {
            int base = column * height;
            int runs = 1;
            for (int y = 1; y < height; y++) {
                if (voxels[base + y] != voxels[base + y - 1]) {
                    runs++;
                }
            }
            out.writeVarInt(runs);
            int y = 0;
            while (y < height) {
                short c = voxels[base + y];
                int length = 1;
                while (y + length < height && voxels[base + y + length] == c) {
                    length++;
                }
                out.writeVarInt(c & 0xFFFF);
                out.writeVarInt(length);
                y += length;
            }
        }
        if (!materials.isEmpty()) {
            materials.write(out);
        }
        return out.toByteArray();
    }

    /** The base of an encoded slice, without decoding its voxels; anything malformed throws {@link WireException}. */
    public static int baseOf(byte[] bytes) {
        WireReader in = new WireReader(bytes);
        int first = in.readVarInt(0x1FF);
        return (first & BASED) == 0 ? 0 : in.readVarInt(MatchBounds.MAX_HEIGHT);
    }

    /** Reads {@link #encode()}'s form; anything malformed throws {@link WireException}. */
    public static VoxelSlice decode(byte[] bytes) {
        WireReader in = new WireReader(bytes);
        int first = in.readVarInt(0x1FF);
        int height = first & ~BASED;
        if (height < 1 || height > MAX_HEIGHT) {
            throw new WireException("slice height " + height);
        }
        int base = 0;
        if ((first & BASED) != 0) {
            base = in.readVarInt(MatchBounds.MAX_HEIGHT - height);
            if (base == 0) {
                throw new WireException("a zero base written as one");
            }
        }
        short[] voxels = new short[SIDE * SIDE * height];
        for (int column = 0; column < SIDE * SIDE; column++) {
            int runs = in.readVarInt(height);
            int y = 0;
            for (int r = 0; r < runs; r++) {
                int c = in.readVarInt(0xFFFF);
                int length = in.readVarInt(height - y);
                if (length < 1) {
                    throw new WireException("an empty run in column " + column);
                }
                Arrays.fill(voxels, column * height + y, column * height + y + length, (short) c);
                y += length;
            }
            if (y != height) {
                throw new WireException("column " + column + " holds " + y + " of " + height + " voxels");
            }
        }
        SliceMaterials materials = in.remaining() > 0 ? SliceMaterials.read(in, voxels.length) : SliceMaterials.none();
        in.expectEnd();
        return new VoxelSlice(height, base, voxels, materials);
    }

    /** Equal slices have equal hashes. */
    public long hash() {
        if (!hashed) {
            hash = computeHash();
            hashed = true;
        }
        return hash;
    }

    private long computeHash() {
        long h = Hasher.start(0x5_1ACE);
        h = Hasher.mix(h, height);
        if (base != 0) {
            h = Hasher.mix(h, base);
        }
        for (short v : voxels) {
            h = Hasher.mix(h, v);
        }
        if (!materials.isEmpty()) {
            h = materials.mix(h);
        }
        return Hasher.finish(h);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof VoxelSlice other
                && other.height == height
                && other.base == base
                && Arrays.equals(other.voxels, voxels)
                && other.materials.equals(materials);
    }

    @Override
    public int hashCode() {
        return Long.hashCode(hash());
    }
}
