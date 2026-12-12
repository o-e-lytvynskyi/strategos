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
    private boolean visibleDirty;
    private long changeVersion;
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
        int[] o = offsets.offsets(radiusCells);
        int rr = Math.max(0, Math.min(radiusCells, DiscOffsets.MAX_RADIUS));
        if (cellX - rr >= 0 && cellX + rr < cellsX && cellZ - rr >= 0 && cellZ + rr < cellsZ) {
            for (int k = 0; k < o.length; k += 2) {
                int i = (cellZ + o[k + 1]) * cellsX + cellX + o[k];
                counts[i]++;
                explored[i >>> 6] |= 1L << (i & 63);
            }
        } else {
            for (int k = 0; k < o.length; k += 2) {
                int x = cellX + o[k];
                int z = cellZ + o[k + 1];
                if (x >= 0 && x < cellsX && z >= 0 && z < cellsZ) {
                    int i = z * cellsX + x;
                    counts[i]++;
                    explored[i >>> 6] |= 1L << (i & 63);
                }
            }
        }
        visibleDirty = true;
        changeVersion++;
    }

    void exploreDisc(int cellX, int cellZ, int radiusCells) {
        int radiusSquared = radiusCells * radiusCells;
        boolean changed = false;
        for (int z = Math.max(0, cellZ - radiusCells); z <= Math.min(cellsZ - 1, cellZ + radiusCells); z++) {
            for (int x = Math.max(0, cellX - radiusCells); x <= Math.min(cellsX - 1, cellX + radiusCells); x++) {
                int dx = x - cellX;
                int dz = z - cellZ;
                if (dx * dx + dz * dz > radiusSquared) continue;
                int cell = z * cellsX + x;
                long bit = 1L << (cell & 63);
                if ((explored[cell >>> 6] & bit) == 0L) {
                    explored[cell >>> 6] |= bit;
                    changed = true;
                }
            }
        }
        if (changed) changeVersion++;
    }

    public void unstamp(int cellX, int cellZ, int radiusCells) {
        int[] o = offsets.offsets(radiusCells);
        int rr = Math.max(0, Math.min(radiusCells, DiscOffsets.MAX_RADIUS));
        if (cellX - rr >= 0 && cellX + rr < cellsX && cellZ - rr >= 0 && cellZ + rr < cellsZ) {
            for (int k = 0; k < o.length; k += 2) {
                counts[(cellZ + o[k + 1]) * cellsX + cellX + o[k]]--;
            }
        } else {
            for (int k = 0; k < o.length; k += 2) {
                int x = cellX + o[k];
                int z = cellZ + o[k + 1];
                if (x >= 0 && x < cellsX && z >= 0 && z < cellsZ) {
                    counts[z * cellsX + x]--;
                }
            }
        }
        visibleDirty = true;
        changeVersion++;
    }

    /** Cache watermark for readers of this grid's sight and exploration. */
    public long changeVersion() {
        return changeVersion;
    }

    private long[] visibleWords() {
        if (visibleDirty) {
            short[] c = counts;
            long[] v = visible;
            int total = c.length;
            int fullWords = total >>> 6;
            for (int w = 0; w < fullWords; w++) {
                int base = w << 6;
                long word = 0L;
                for (int b = 0; b < 64; b++) {
                    if (c[base + b] > 0) {
                        word |= 1L << b;
                    }
                }
                v[w] = word;
            }
            int tail = total & 63;
            if (tail != 0) {
                int base = fullWords << 6;
                long word = 0L;
                for (int b = 0; b < tail; b++) {
                    if (c[base + b] > 0) {
                        word |= 1L << b;
                    }
                }
                v[fullWords] = word;
            }
            visibleDirty = false;
        }
        return visible;
    }

    /** Reuse the ordinary read API for effective team vision; projected counts are zero or one. */
    void project(VisionGrid[] solo, int viewer, int sources, long[] received, boolean accumulate) {
        visibleWords();
        int allies = sources & ~(1 << viewer);
        long[] viewerVisible = solo[viewer].visibleWords();
        long[] viewerExplored = solo[viewer].explored;
        for (int remaining = allies; remaining != 0; remaining &= remaining - 1) {
            solo[Integer.numberOfTrailingZeros(remaining)].visibleWords();
        }
        for (int word = 0; word < visible.length; word++) {
            long sight = viewerVisible[word];
            long alliedExplored = 0;
            for (int remaining = allies; remaining != 0; remaining &= remaining - 1) {
                VisionGrid source = solo[Integer.numberOfTrailingZeros(remaining)];
                sight |= source.visible[word];
                alliedExplored |= source.explored[word];
            }
            alliedExplored &= validBits(word);
            if (accumulate) received[word] |= alliedExplored;
            explored[word] = viewerExplored[word] | received[word] | alliedExplored;
            long changed = visible[word] ^ sight;
            for (; changed != 0; changed &= changed - 1) {
                int bit = Long.numberOfTrailingZeros(changed);
                counts[(word << 6) + bit] = (short) ((sight >>> bit) & 1);
            }
            visible[word] = sight;
        }
        visibleDirty = false;
        changeVersion++;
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
        changeVersion++;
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
        visibleDirty = false;
        changeVersion++;
    }

    /** Every cell explored, for MATCH-07's explored-at-start option; counts stay as vision stamps them. */
    public void exploreAll() {
        Arrays.fill(explored, -1L);
        changeVersion++;
    }

    public void clearCounts() {
        Arrays.fill(counts, (short) 0);
        Arrays.fill(visible, 0);
        visibleDirty = false;
        changeVersion++;
    }
}
