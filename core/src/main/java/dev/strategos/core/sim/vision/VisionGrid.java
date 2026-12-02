package dev.strategos.core.sim.vision;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * One faction's vision: per 4-block cell the number of its viewers that see it, and the cells it ever saw. A stamp sets
 * the explored bit of every cell it covers, so the explored set never needs a pass over the grid; a bit never clears.
 */
@CoreApi
public final class VisionGrid {
    private final int cellsX;
    private final int cellsZ;
    private final short[] counts;
    private final long[] explored;
    private final long[] visible;
    private final DiscOffsets offsets = new DiscOffsets();

    public VisionGrid(int sizeXBlocks, int sizeZBlocks) {
        this.cellsX = (sizeXBlocks + DiscOffsets.CELL - 1) / DiscOffsets.CELL;
        this.cellsZ = (sizeZBlocks + DiscOffsets.CELL - 1) / DiscOffsets.CELL;
        this.counts = new short[cellsX * cellsZ];
        this.explored = new long[(counts.length + 63) / 64];
        this.visible = new long[explored.length];
    }

    /** The cell of a match-local coordinate. */
    public static int cellOf(double worldCoord) {
        return (int) Math.floor(worldCoord / DiscOffsets.CELL);
    }

    public int cellsX() {
        return cellsX;
    }

    public int cellsZ() {
        return cellsZ;
    }

    public void stamp(int cellX, int cellZ, int radiusCells) {
        add(cellX, cellZ, radiusCells, 1);
    }

    public void unstamp(int cellX, int cellZ, int radiusCells) {
        add(cellX, cellZ, radiusCells, -1);
    }

    private void add(int cx, int cz, int r, int delta) {
        int[] o = offsets.offsets(r);
        int rr = Math.min(r, DiscOffsets.MAX_RADIUS);
        if (cx - rr >= 0 && cx + rr < cellsX && cz - rr >= 0 && cz + rr < cellsZ) {
            for (int k = 0; k < o.length; k += 2) {
                int i = (cz + o[k + 1]) * cellsX + cx + o[k];
                change(i, delta);
            }
            return;
        }
        for (int k = 0; k < o.length; k += 2) {
            int x = cx + o[k];
            int z = cz + o[k + 1];
            if (x >= 0 && x < cellsX && z >= 0 && z < cellsZ) {
                int i = z * cellsX + x;
                change(i, delta);
            }
        }
    }

    private void change(int cell, int delta) {
        int word = cell >>> 6;
        long bit = 1L << (cell & 63);
        boolean wasVisible = counts[cell] > 0;
        counts[cell] += (short) delta;
        if (delta > 0) explored[word] |= bit;
        if (wasVisible != (counts[cell] > 0)) visible[word] ^= bit;
    }

    /** Reuse the ordinary read API for effective team vision; projected counts are zero or one. */
    void project(VisionGrid[] solo, int viewer, int sources, long[] received, boolean accumulate) {
        int allies = sources & ~(1 << viewer);
        for (int word = 0; word < visible.length; word++) {
            long sight = solo[viewer].visible[word];
            long alliedExplored = 0;
            for (int remaining = allies; remaining != 0; remaining &= remaining - 1) {
                VisionGrid source = solo[Integer.numberOfTrailingZeros(remaining)];
                sight |= source.visible[word];
                alliedExplored |= source.explored[word];
            }
            alliedExplored &= validBits(word);
            if (accumulate) received[word] |= alliedExplored;
            explored[word] = solo[viewer].explored[word] | received[word] | alliedExplored;
            long changed = visible[word] ^ sight;
            for (; changed != 0; changed &= changed - 1) {
                int bit = Long.numberOfTrailingZeros(changed);
                counts[(word << 6) + bit] = (short) ((sight >>> bit) & 1);
            }
            visible[word] = sight;
        }
    }

    long validBits(int word) {
        int remaining = counts.length - (word << 6);
        return remaining >= 64 ? -1L : (1L << remaining) - 1;
    }

    public int count(int cellX, int cellZ) {
        if (cellX < 0 || cellX >= cellsX || cellZ < 0 || cellZ >= cellsZ) {
            return 0;
        }
        return counts[cellZ * cellsX + cellX];
    }

    public boolean isExplored(int cellX, int cellZ) {
        if (cellX < 0 || cellX >= cellsX || cellZ < 0 || cellZ >= cellsZ) {
            return false;
        }
        int i = cellZ * cellsX + cellX;
        return (explored[i >> 6] & (1L << (i & 63))) != 0;
    }

    /** The raw explored word at index {@code w}; for the delta tracker. */
    long exploredWord(int w) {
        return explored[w];
    }

    int exploredWords() {
        return explored.length;
    }

    /** Whether no cell was ever explored. */
    public boolean pristine() {
        for (long w : explored) {
            if (w != 0) {
                return false;
            }
        }
        return true;
    }

    public List<Long> saveExplored() {
        List<Long> out = new ArrayList<>(explored.length);
        for (long w : explored) {
            out.add(w);
        }
        return out;
    }

    public void restoreExplored(List<Long> data) {
        if (data.size() != explored.length) {
            throw new IllegalArgumentException(
                    "a saved explored set of " + data.size() + " words for a grid of " + explored.length);
        }
        for (int i = 0; i < explored.length; i++) {
            explored[i] = data.get(i);
        }
    }

    public long mixExplored(long h) {
        for (long w : explored) {
            h = Hasher.mix(h, w);
        }
        return h;
    }

    /** Every cell seen and explored, for a match that reveals its map. */
    public void revealAll() {
        Arrays.fill(counts, (short) 1);
        for (int word = 0; word < visible.length; word++) {
            visible[word] = validBits(word);
            explored[word] |= visible[word];
        }
    }

    /** Every cell explored, for MATCH-07's explored-at-start option; counts stay as vision stamps them. */
    public void exploreAll() {
        Arrays.fill(explored, -1L);
    }

    public void clearCounts() {
        Arrays.fill(counts, (short) 0);
        Arrays.fill(visible, 0);
    }
}
