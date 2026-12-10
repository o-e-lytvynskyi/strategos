package dev.strategos.core.client.build;

import dev.strategos.core.content.PlacementRules;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import java.util.BitSet;

/**
 * The server's shore rule (PATH-14, {@code Placing.shoreFloor} and {@code roomyWater}) read from what a client has: its
 * loaded blocks as nav classes ({@link ClientPlacement.Columns}) and the footprints of the buildings it knows. A naval
 * cell and the land beside it are the server's own {@code WaterCells} functions over those classes (called through {@link ClientPlacement.Columns}, since this package may not reach the sim), and a column under
 * a known building is blocked as the server's overlay blocks it, so the verdicts agree wherever the client sees what
 * the server does. What can still differ: a building the client does not know (fogged, or not yet in its {@code
 * building_state}), a block it has not loaded, and a nav class the server overrides by data map that the client lacks.
 * A one-deep shallow is no naval cell on either side ({@code NO_LAND}), and the server's word stands.
 *
 * <p>One view lives for one recompute of the ghost: it caches each column's naval level, so the flood for room and the
 * neighbours of a footprint cell read each column's blocks once.
 */
final class ShoreView {
    private static final int UNKNOWN = Integer.MIN_VALUE;
    private final ClientPlacement.Columns columns;
    private final BitSet taken;
    private final int sizeX;
    private final int sizeZ;
    private final Int2IntOpenHashMap tops = new Int2IntOpenHashMap();

    ShoreView(ClientPlacement.Columns columns, BitSet taken, int sizeX, int sizeZ) {
        this.columns = columns;
        this.taken = taken;
        this.sizeX = sizeX;
        this.sizeZ = sizeZ;
        tops.defaultReturnValue(UNKNOWN);
    }

    private boolean inside(int x, int z) {
        return x >= 0 && z >= 0 && x < sizeX && z < sizeZ;
    }

    /** The level of column ({@code x}, {@code z})'s naval top, -1 for none, a building's column and outside the match. */
    private int top(int x, int z) {
        if (!inside(x, z) || taken.get(x * sizeZ + z)) {
            return -1;
        }
        int key = x * sizeZ + z;
        int top = tops.get(key);
        if (top == UNKNOWN) {
            top = columns.navalTop(x, z);
            tops.put(key, top);
        }
        return top;
    }

    /**
     * The height of the water's surface at the column when it is a naval cell with a dry standable column beside it
     * (the four orthogonal ones) within a block of that surface, else {@link PlacementRules#NO_LAND}.
     */
    double shoreFloor(int x, int z) {
        int top = top(x, z);
        if (top < 0) {
            return PlacementRules.NO_LAND;
        }
        int floor = (top + 1) * 16;
        for (int dir = 0; dir < 4; dir++) {
            int nx = x + (dir == 0 ? -1 : dir == 1 ? 1 : 0);
            int nz = z + (dir == 2 ? -1 : dir == 3 ? 1 : 0);
            if (inside(nx, nz) && !taken.get(nx * sizeZ + nz) && columns.landFloor(nx, nz, floor) >= 0) {
                return columns.minY() + floor / 16.0;
            }
        }
        return PlacementRules.NO_LAND;
    }

    /**
     * Whether the column is a naval cell in a body of at least {@link PlacementRules#MIN_WATER_ROOM} cells of one
     * surface height, found by a flood that stops at that many.
     */
    boolean roomyWater(int x, int z) {
        int level = top(x, z);
        if (level < 0) {
            return false;
        }
        int limit = PlacementRules.MIN_WATER_ROOM;
        int[] seen = new int[limit];
        int found = 0;
        seen[found++] = x * sizeZ + z;
        for (int head = 0; head < found && found < limit; head++) {
            int cx = seen[head] / sizeZ;
            int cz = seen[head] % sizeZ;
            for (int dir = 0; dir < 4 && found < limit; dir++) {
                int nx = cx + (dir == 0 ? -1 : dir == 1 ? 1 : 0);
                int nz = cz + (dir == 2 ? -1 : dir == 3 ? 1 : 0);
                if (!inside(nx, nz) || top(nx, nz) != level) {
                    continue;
                }
                int key = nx * sizeZ + nz;
                boolean known = false;
                for (int k = 0; k < found && !known; k++) {
                    known = seen[k] == key;
                }
                if (!known) {
                    seen[found++] = key;
                }
            }
        }
        return found >= limit;
    }
}
