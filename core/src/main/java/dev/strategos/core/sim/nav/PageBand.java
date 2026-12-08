package dev.strategos.core.sim.nav;

import dev.strategos.core.shared.CoreApi;

/**
 * Where a page's Y band starts (PATH-13, M13 spec §1.6 row 5, S8's per-page rule): a page of an open world holds its
 * 128 blocks of voxels from just below its lowest ground, not from the match's bottom. Pure; the adapter reads the
 * heights.
 */
@CoreApi
public final class PageBand {
    /** The blocks kept below the page's lowest ground, so a pit or a cave mouth at its foot is still in the band. */
    public static final int MARGIN = 16;

    private PageBand() {}

    /**
     * The band's base for a page, in whole blocks above {@code matchMinY}: the lowest column's height, less the margin,
     * clamped so the band of {@code height} blocks stays inside the match, {@code matchMinY .. matchMaxY}.
     *
     * @param heights the page's 256 columns' {@code MOTION_BLOCKING_NO_LEAVES} heights: the absolute Y of each column's
     *     first free block, as Minecraft reports it
     */
    public static int base(int[] heights, int matchMinY, int matchMaxY, int height) {
        if (heights.length != SurfacePage.COLUMNS) {
            throw new IllegalArgumentException(heights.length + " heights for a page of " + SurfacePage.COLUMNS);
        }
        int lowest = Integer.MAX_VALUE;
        for (int h : heights) {
            lowest = Math.min(lowest, h);
        }
        int most = Math.max(0, matchMaxY - matchMinY + 1 - height);
        return Math.max(0, Math.min(most, lowest - MARGIN - matchMinY));
    }
}
