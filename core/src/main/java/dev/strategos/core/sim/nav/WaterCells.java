package dev.strategos.core.sim.nav;

import dev.strategos.core.shared.CoreApi;

/**
 * What makes a cell water a ship can sail and land a ship can touch (PATH-14, ADR-0035): the one definition {@link
 * PageBuilder}'s water mode and its tests read.
 *
 * <p>A naval cell is a column's run of at least {@value #MIN_DEPTH} water voxels with {@value #CLEAR_ABOVE} clear
 * voxels over its top (no collision, no water, no hazard); its floor is the run's top, the water's surface. A shore
 * cell is a naval cell with a dry standable cell in one of its four orthogonal neighbour columns, whose floor is within
 * one block (16 sixteenths) of the water's surface, above or below it.
 */
@CoreApi
public final class WaterCells {
    /** Voxels of water under the surface for a hull to float. */
    public static final int MIN_DEPTH = 2;

    /** Clear voxels over the surface: a mast's room. */
    public static final int CLEAR_ABOVE = 2;

    /** The land cell's distance from the water's surface, in sixteenths, for a shore. */
    public static final int SHORE_RISE = 16;

    /**
     * The voxel classes of a block of columns: a page's slice, or what a client reads of its loaded blocks. Columns
     * {@code x}, {@code z} and levels {@code y} from 0 to {@code height()} - 1 above the view's floor.
     */
    public interface Voxels {
        int height();

        short get(int x, int y, int z);
    }

    private WaterCells() {}

    /**
     * The level of the top water voxel of the topmost naval run of column ({@code x}, {@code z}): at least {@value
     * #MIN_DEPTH} water voxels with headroom for a ship over them (no footprint is read); -1 for none. One definition
     * for the page builder, the checks and a client's placement ghost.
     */
    public static int navalTop(Voxels v, int x, int z) {
        int height = v.height();
        int y = height - 1;
        while (y >= 0) {
            if (!BlockClass.is(v.get(x, y, z), BlockClass.WATER)) {
                y--;
                continue;
            }
            int top = y;
            while (y >= 0 && BlockClass.is(v.get(x, y, z), BlockClass.WATER)) {
                y--;
            }
            if (top - y < MIN_DEPTH) {
                continue;
            }
            int ceiling = (height + 4) * 16;
            for (int above = top + 1; above < height; above++) {
                if (!overheadClear(v.get(x, above, z))) {
                    ceiling = above * 16;
                    break;
                }
            }
            if (ceiling - (top + 1) * 16 >= MobilityClass.NAVAL.clearance()) {
                return top;
            }
        }
        return -1;
    }

    /** Whether a voxel above the water leaves the space free: it has no collision, no water and is no hazard. */
    public static boolean overheadClear(short c) {
        return BlockClass.is(c, BlockClass.PASSABLE)
                && !BlockClass.is(c, BlockClass.WATER)
                && !BlockClass.is(c, BlockClass.HAZARD);
    }

    /**
     * The floor of the dry standable cell of column ({@code x}, {@code z}) whose floor lies within {@value
     * #SHORE_RISE} of {@code waterFloor}, the highest such; -1 for none. Dry: a standable voxel with a collision top
     * and no hazard whose {@value #CLEAR_ABOVE} voxels above are {@link #overheadClear}.
     */
    public static int landFloor(Voxels slice, int x, int z, int waterFloor) {
        int height = slice.height();
        for (int y = height - 1; y >= 0; y--) {
            short c = slice.get(x, y, z);
            if (!BlockClass.is(c, BlockClass.STANDABLE)
                    || BlockClass.top(c) == 0
                    || BlockClass.is(c, BlockClass.HAZARD)) {
                continue;
            }
            int floor = y * 16 + BlockClass.top(c);
            if (floor < waterFloor - SHORE_RISE) {
                return -1; // every voxel further down is lower still
            }
            if (floor > waterFloor + SHORE_RISE) {
                continue;
            }
            boolean dry = true;
            for (int above = y + 1; above <= y + CLEAR_ABOVE && above < height && dry; above++) {
                dry = overheadClear(slice.get(x, above, z));
            }
            if (dry) {
                return floor;
            }
        }
        return -1;
    }
}
