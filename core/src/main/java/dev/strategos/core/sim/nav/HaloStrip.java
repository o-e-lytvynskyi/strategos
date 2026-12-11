package dev.strategos.core.sim.nav;

import dev.strategos.core.protocol.WireException;
import dev.strategos.core.protocol.WireReader;
import dev.strategos.core.protocol.WireWriter;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;

/**
 * Compact edge-column terrain strip persisted with a {@link PageSummary} (M14 T2, PERF-13): for each of the page's 60
 * edge columns, stores its ground floor and clear headroom in blocks ({@code haloFloor}, {@code haloClear}, 2 bytes a
 * column) when the column is solid ground with clear sky above, or falls back to exact run-length voxel codes for
 * columns with slabs, fences, hazards or overhangs. Lets a resident {@link LargeNavigation} neighbour compute {@link
 * PageBuilder#supportingFloor} identically when this page is evicted.
 */
@CoreApi
public final class HaloStrip {
    static final int EDGE_COLUMNS = PageSummary.EDGE_COLUMNS;
    private static final int COMPLEX_MARKER = 0xFF;

    private static final int CODE_TOP_MASK = BlockClass.TOP_MASK;
    private static final int CODE_STANDABLE = 1 << 5;
    private static final int CODE_CLEAR = 1 << 6;
    private static final int CODE_HAZARD = 1 << 7;
    private static final int CODE_SIMPLE_SOLID = 16 | CODE_STANDABLE;

    private final byte[] haloFloor;
    private final byte[] haloClear;
    private final int @Nullable [] complexStart;
    private final byte @Nullable [] complexRuns;

    private HaloStrip(
            byte[] haloFloor, byte[] haloClear, int @Nullable [] complexStart, byte @Nullable [] complexRuns) {
        this.haloFloor = haloFloor;
        this.haloClear = haloClear;
        this.complexStart = complexStart;
        this.complexRuns = complexRuns;
    }

    /** Captures the 60 edge columns of {@code slice} as needed by {@link PageBuilder#supportingFloor}. */
    public static HaloStrip of(VoxelSlice slice) {
        byte[] haloFloor = new byte[EDGE_COLUMNS];
        byte[] haloClear = new byte[EDGE_COLUMNS];
        int height = slice.height();
        int complexCount = 0;
        int runsLen = 0;
        int[] tmpStarts = null;
        byte[] tmpRuns = null;

        for (int ord = 0; ord < EDGE_COLUMNS; ord++) {
            int col = PageSummary.edgeColumn(ord);
            int x = col >> 4;
            int z = col & 15;
            int g = 0;
            while (g < height && isSimpleSolid(slice.get(x, g, z))) {
                g++;
            }
            int y = g;
            while (y < height && isSimpleClear(slice.get(x, y, z))) {
                y++;
            }
            if (y == height) {
                haloFloor[ord] = (byte) g;
                haloClear[ord] = (byte) (height - g);
                continue;
            }
            if (tmpStarts == null || tmpRuns == null) {
                tmpStarts = new int[EDGE_COLUMNS + 1];
                tmpRuns = new byte[EDGE_COLUMNS * 8];
            }
            haloFloor[ord] = (byte) COMPLEX_MARKER;
            haloClear[ord] = (byte) complexCount;
            tmpStarts[complexCount] = runsLen;
            int vy = 0;
            while (vy < height) {
                byte code = encodeVoxel(slice.get(x, vy, z));
                int len = 1;
                while (vy + len < height && encodeVoxel(slice.get(x, vy + len, z)) == code) {
                    len++;
                }
                if (runsLen + 2 > tmpRuns.length) {
                    tmpRuns = Arrays.copyOf(tmpRuns, tmpRuns.length * 2);
                }
                tmpRuns[runsLen++] = code;
                tmpRuns[runsLen++] = (byte) len;
                vy += len;
            }
            complexCount++;
        }

        if (complexCount == 0 || tmpStarts == null || tmpRuns == null) {
            return new HaloStrip(haloFloor, haloClear, null, null);
        }
        tmpStarts[complexCount] = runsLen;
        return new HaloStrip(
                haloFloor, haloClear, Arrays.copyOf(tmpStarts, complexCount + 1), Arrays.copyOf(tmpRuns, runsLen));
    }

    /** Equivalent to {@link PageBuilder#supportingFloor(VoxelSlice, int, int, int, int)} on an edge column. */
    public int supportingFloor(int localX, int localZ, int floor, int clearance) {
        int ord = PageSummary.edgeOrdinal(SurfacePage.column(localX, localZ));
        if (ord < 0) {
            throw new IndexOutOfBoundsException("column (" + localX + ", " + localZ + ") is not an edge column");
        }
        int marker = haloFloor[ord] & 0xFF;
        if (marker != COMPLEX_MARKER) {
            int y0 = floor / 16;
            if (y0 >= marker) {
                return floor;
            }
            if (y0 == marker - 1) {
                return marker * 16;
            }
            return -1;
        }
        return supportingFloorComplex(haloClear[ord] & 0xFF, floor, clearance);
    }

    private int supportingFloorComplex(int complexIndex, int floor, int clearance) {
        if (complexStart == null || complexRuns == null) {
            throw new IllegalStateException("missing complex runs");
        }
        int start = complexStart[complexIndex];
        int end = complexStart[complexIndex + 1];
        int raised = floor;
        int yStart = floor / 16;
        int y = 0;
        for (int p = start; p < end; p += 2) {
            int code = complexRuns[p] & 0xFF;
            int len = complexRuns[p + 1] & 0xFF;
            int yEnd = y + len;
            if (yEnd <= yStart) {
                y = yEnd;
                continue;
            }
            int firstY = Math.max(y, yStart);
            if (firstY * 16 >= raised + clearance) {
                break;
            }
            if ((code & CODE_HAZARD) != 0) {
                return -1;
            }
            if ((code & CODE_CLEAR) == 0) {
                for (int yy = firstY; yy < yEnd && yy * 16 < raised + clearance; yy++) {
                    int top = yy * 16 + (code & CODE_TOP_MASK);
                    if (top > raised) {
                        if ((code & CODE_STANDABLE) == 0 || top > floor + MobilityClass.LARGE.step()) {
                            return -1;
                        }
                        raised = top;
                    }
                }
            }
            y = yEnd;
        }
        return raised;
    }

    /** Whether the edge in direction {@code (dx, dz)} matches {@code slice}'s edge columns identically. */
    public boolean matchesEdge(VoxelSlice slice, int dx, int dz) {
        int minX = dx < 0 ? 0 : dx > 0 ? VoxelSlice.SIDE - 1 : 0;
        int maxX = dx == 0 ? VoxelSlice.SIDE - 1 : minX;
        int minZ = dz < 0 ? 0 : dz > 0 ? VoxelSlice.SIDE - 1 : 0;
        int maxZ = dz == 0 ? VoxelSlice.SIDE - 1 : minZ;
        int sliceHeight = slice.height();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                int ord = PageSummary.edgeOrdinal(SurfacePage.column(x, z));
                if (!columnMatches(ord, slice, x, z, sliceHeight)) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean columnMatches(int ord, VoxelSlice slice, int x, int z, int sliceHeight) {
        int marker = haloFloor[ord] & 0xFF;
        if (marker != COMPLEX_MARKER) {
            int clear = haloClear[ord] & 0xFF;
            if (marker + clear != sliceHeight) {
                return false;
            }
            for (int y = 0; y < marker; y++) {
                if (!isSimpleSolid(slice.get(x, y, z))) {
                    return false;
                }
            }
            for (int y = marker; y < sliceHeight; y++) {
                if (!isSimpleClear(slice.get(x, y, z))) {
                    return false;
                }
            }
            return true;
        }
        if (complexStart == null || complexRuns == null) {
            return false;
        }
        int k = haloClear[ord] & 0xFF;
        int start = complexStart[k];
        int end = complexStart[k + 1];
        int y = 0;
        for (int p = start; p < end; p += 2) {
            byte code = complexRuns[p];
            int len = complexRuns[p + 1] & 0xFF;
            if (y + len > sliceHeight) {
                return false;
            }
            for (int i = 0; i < len; i++, y++) {
                if (encodeVoxel(slice.get(x, y, z)) != code) {
                    return false;
                }
            }
        }
        return y == sliceHeight;
    }

    /** Memory of this strip's arrays, in bytes. */
    public int bytes() {
        return haloFloor.length
                + haloClear.length
                + (complexStart == null ? 0 : 4 * complexStart.length)
                + (complexRuns == null ? 0 : complexRuns.length);
    }

    /** Mixes this strip's canonical contents into {@code h} so restore checks strip integrity. */
    public long mixInto(long h) {
        h = Hasher.mix(h, 0x48414C4F53545250L);
        for (byte b : haloFloor) {
            h = Hasher.mix(h, b & 0xFFL);
        }
        for (byte b : haloClear) {
            h = Hasher.mix(h, b & 0xFFL);
        }
        if (complexStart != null && complexRuns != null) {
            for (int s : complexStart) {
                h = Hasher.mix(h, s);
            }
            for (byte b : complexRuns) {
                h = Hasher.mix(h, b & 0xFFL);
            }
        } else {
            h = Hasher.mix(h, -1L);
        }
        return h;
    }

    void write(WireWriter out) {
        out.writeRaw(haloFloor);
        out.writeRaw(haloClear);
        if (complexStart != null && complexRuns != null) {
            int complexCount = complexStart.length - 1;
            for (int k = 0; k < complexCount; k++) {
                int start = complexStart[k];
                int end = complexStart[k + 1];
                out.writeVarInt((end - start) / 2);
                for (int p = start; p < end; p += 2) {
                    out.writeByte(complexRuns[p] & 0xFF);
                    out.writeVarInt(complexRuns[p + 1] & 0xFF);
                }
            }
        }
    }

    static HaloStrip read(WireReader in) {
        byte[] haloFloor = in.readRaw(EDGE_COLUMNS);
        byte[] haloClear = in.readRaw(EDGE_COLUMNS);
        int expectedHeight = -1;
        int complexCount = 0;
        for (int ord = 0; ord < EDGE_COLUMNS; ord++) {
            int f = haloFloor[ord] & 0xFF;
            int c = haloClear[ord] & 0xFF;
            if (f == COMPLEX_MARKER) {
                if (c != complexCount) {
                    throw new WireException("non-canonical complex column index " + c + ", expected " + complexCount);
                }
                complexCount++;
            } else {
                if (f > VoxelSlice.MAX_HEIGHT || c > VoxelSlice.MAX_HEIGHT) {
                    throw new WireException("halo floor " + f + " or clear " + c + " out of range");
                }
                int h = f + c;
                if (h < 1 || h > VoxelSlice.MAX_HEIGHT) {
                    throw new WireException("halo column height " + h + " outside 1.." + VoxelSlice.MAX_HEIGHT);
                }
                if (expectedHeight < 0) {
                    expectedHeight = h;
                } else if (h != expectedHeight) {
                    throw new WireException("inconsistent halo column height " + h + " vs " + expectedHeight);
                }
            }
        }

        if (complexCount == 0) {
            return new HaloStrip(haloFloor, haloClear, null, null);
        }

        int[] complexStart = new int[complexCount + 1];
        byte[] tmpRuns = new byte[complexCount * 8];
        int runsLen = 0;
        for (int k = 0; k < complexCount; k++) {
            complexStart[k] = runsLen;
            int runCount = in.readVarInt(VoxelSlice.MAX_HEIGHT);
            if (runCount < 1) {
                throw new WireException("complex halo column with zero runs");
            }
            int colHeight = 0;
            int prevCode = -1;
            int firstCode = -1;
            int secondCode = -1;
            for (int j = 0; j < runCount; j++) {
                int code = in.readUnsignedByte();
                if (!isValidCode(code)) {
                    throw new WireException("invalid halo voxel code 0x" + Integer.toHexString(code));
                }
                if (j > 0 && code == prevCode) {
                    throw new WireException("adjacent halo runs share code " + code);
                }
                prevCode = code;
                if (j == 0) {
                    firstCode = code;
                } else if (j == 1) {
                    secondCode = code;
                }
                int len = in.readVarInt(VoxelSlice.MAX_HEIGHT);
                if (len < 1) {
                    throw new WireException("halo run length " + len + " < 1");
                }
                colHeight += len;
                if (colHeight > VoxelSlice.MAX_HEIGHT) {
                    throw new WireException("complex halo column height exceeds " + VoxelSlice.MAX_HEIGHT);
                }
                if (runsLen + 2 > tmpRuns.length) {
                    tmpRuns = Arrays.copyOf(tmpRuns, tmpRuns.length * 2);
                }
                tmpRuns[runsLen++] = (byte) code;
                tmpRuns[runsLen++] = (byte) len;
            }
            if (expectedHeight < 0) {
                expectedHeight = colHeight;
            } else if (colHeight != expectedHeight) {
                throw new WireException(
                        "inconsistent complex halo column height " + colHeight + " vs " + expectedHeight);
            }
            boolean simpleRuns = (runCount == 1 && (firstCode == CODE_CLEAR || firstCode == CODE_SIMPLE_SOLID))
                    || (runCount == 2 && firstCode == CODE_SIMPLE_SOLID && secondCode == CODE_CLEAR);
            if (simpleRuns) {
                throw new WireException("simple halo column encoded as complex");
            }
        }
        complexStart[complexCount] = runsLen;
        return new HaloStrip(haloFloor, haloClear, complexStart, Arrays.copyOf(tmpRuns, runsLen));
    }

    private static boolean isSimpleSolid(short block) {
        return !BlockClass.is(block, BlockClass.HAZARD)
                && !BlockClass.clear(block)
                && BlockClass.is(block, BlockClass.STANDABLE)
                && BlockClass.top(block) == 16;
    }

    private static boolean isSimpleClear(short block) {
        return !BlockClass.is(block, BlockClass.HAZARD) && BlockClass.clear(block);
    }

    private static byte encodeVoxel(short block) {
        if (BlockClass.is(block, BlockClass.HAZARD)) {
            return (byte) CODE_HAZARD;
        }
        if (BlockClass.clear(block)) {
            return (byte) CODE_CLEAR;
        }
        int code = BlockClass.top(block);
        if (BlockClass.is(block, BlockClass.STANDABLE)) {
            code |= CODE_STANDABLE;
        }
        return (byte) code;
    }

    private static boolean isValidCode(int code) {
        return code == CODE_HAZARD
                || code == CODE_CLEAR
                || (code >= 0 && code <= 24)
                || (code >= CODE_STANDABLE && code <= (CODE_STANDABLE | 24));
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof HaloStrip other
                && Arrays.equals(haloFloor, other.haloFloor)
                && Arrays.equals(haloClear, other.haloClear)
                && Arrays.equals(complexStart, other.complexStart)
                && Arrays.equals(complexRuns, other.complexRuns);
    }

    @Override
    public int hashCode() {
        int h = Arrays.hashCode(haloFloor);
        h = 31 * h + Arrays.hashCode(haloClear);
        h = 31 * h + Arrays.hashCode(complexStart);
        h = 31 * h + Arrays.hashCode(complexRuns);
        return h;
    }
}
