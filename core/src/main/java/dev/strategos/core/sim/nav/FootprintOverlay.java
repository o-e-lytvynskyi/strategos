package dev.strategos.core.sim.nav;

import dev.strategos.core.shared.CoreApi;

/**
 * The columns the core blocks itself (04 §9.2, M3 spec §1.6 row 6): a building's footprint from its commit to its
 * removal, so units never stand inside it. Mutable, per page of the match, a count per column (a gate inside a
 * footprint, or two footprints, need one release each); {@link #of} gives the immutable
 * {@link NavOverlay} one page's rebuild reads.
 */
@CoreApi
public final class FootprintOverlay {
    private final int pagesX;
    private final short[][] counts; // per page, per column: how many blockers stand on it
    private final int[] blockedCounts; // per page: how many columns are blocked
    private final short[][] tops; // per page, per column, NavOverlay.TOPS walkable-top heights; made with the first top
    private final int[] topCounts; // per page: how many tops it holds
    private int activePages;

    public FootprintOverlay(int pagesX, int pagesZ) {
        this.pagesX = pagesX;
        this.counts = new short[pagesX * pagesZ][]; // a page's counts are made when its first column is blocked
        this.blockedCounts = new int[pagesX * pagesZ];
        this.tops = new short[pagesX * pagesZ][];
        this.topCounts = new int[pagesX * pagesZ];
    }

    /** An independent copy of the columns blocked now. */
    public FootprintOverlay copy() {
        FootprintOverlay copy = new FootprintOverlay(pagesX, counts.length / pagesX);
        for (int page = 0; page < counts.length; page++) {
            if (blockedCounts[page] > 0) {
                copy.counts[page] = counts[page].clone();
                copy.blockedCounts[page] = blockedCounts[page];
            }
            if (topCounts[page] > 0) {
                copy.tops[page] = tops[page].clone();
                copy.topCounts[page] = topCounts[page];
            }
        }
        copy.activePages = activePages;
        return copy;
    }

    /** The page index of match-local column (x, z). */
    public int pageOf(int x, int z) {
        return (z >> 4) * pagesX + (x >> 4);
    }

    /** Blocks match-local column (x, z); counted, so two blockers on one column need two releases. */
    public void block(int x, int z) {
        int page = pageOf(x, z);
        int column = SurfacePage.column(x & 15, z & 15);
        if (counts[page] == null) counts[page] = new short[256];
        if (counts[page][column]++ == 0 && blockedCounts[page]++ == 0) activePages++;
    }

    /** Releases match-local column (x, z) once. */
    public void release(int x, int z) {
        int page = pageOf(x, z);
        int column = SurfacePage.column(x & 15, z & 15);
        if (counts[page] == null || counts[page][column] == 0) {
            return;
        }
        if (--counts[page][column] == 0 && --blockedCounts[page] == 0) {
            activePages--;
        }
    }

    /** Whether match-local column (x, z) is blocked. */
    public boolean blocked(int x, int z) {
        short[] page = counts[pageOf(x, z)];
        return page != null && page[SurfacePage.column(x & 15, z & 15)] > 0;
    }

    /**
     * Gives footprint column (x, z) a walkable top at match-local height {@code y} blocks (BLD-14): a surface for
     * infantry above the blocked ground. A column holds {@value NavOverlay#TOPS}; a height it holds is not added twice.
     */
    public void raiseTop(int x, int z, int y) {
        int page = pageOf(x, z);
        if (tops[page] == null) tops[page] = new short[SurfacePage.COLUMNS * NavOverlay.TOPS];
        int column = SurfacePage.column(x & 15, z & 15);
        NavOverlay.insertTop(tops[page], column, y);
        recount(page);
    }

    /** Takes walkable top {@code y} of column (x, z) away, if it holds it; true when one was removed. */
    public boolean lowerTop(int x, int z, int y) {
        int page = pageOf(x, z);
        if (tops[page] != null && NavOverlay.removeTop(tops[page], SurfacePage.column(x & 15, z & 15), y)) {
            recount(page);
            return true;
        }
        return false;
    }

    /** The lowest of column (x, z)'s tops when it holds {@value NavOverlay#TOPS}, the one a raise above it evicts; else 0. */
    public int fullColumnLowest(int x, int z) {
        short[] page = tops[pageOf(x, z)];
        int at = SurfacePage.column(x & 15, z & 15) * NavOverlay.TOPS;
        return page != null && page[at + NavOverlay.TOPS - 1] != 0 ? page[at + NavOverlay.TOPS - 1] : 0;
    }

    private void recount(int page) {
        int n = 0;
        for (short y : tops[page]) {
            if (y != 0) n++;
        }
        topCounts[page] = n;
    }

    /** Whether footprint column (x, z) has a walkable top at floor {@code floor}, in 1/16 block above the match's floor. */
    public boolean topAt(int x, int z, int floor) {
        short[] page = tops[pageOf(x, z)];
        if (page == null) return false;
        int column = SurfacePage.column(x & 15, z & 15) * NavOverlay.TOPS;
        for (int i = 0; i < NavOverlay.TOPS; i++) {
            if (page[column + i] != 0 && page[column + i] * 16 == floor) return true;
        }
        return false;
    }

    /** Whether any footprint is present, including restored columns. */
    public boolean any() {
        return activePages > 0;
    }

    /** Whether page {@code page} has a blocked column. */
    public boolean any(int page) {
        return blockedCounts[page] > 0;
    }

    /** Page {@code coord}'s blocked columns as the page builder reads them. */
    public NavOverlay of(PageCoord coord) {
        int page = coord.z() * pagesX + coord.x();
        if (blockedCounts[page] == 0) {
            return NavOverlay.EMPTY;
        }
        short[] count = counts[page];
        NavOverlay.Builder b = NavOverlay.builder();
        for (int column = 0; column < 256; column++) {
            if (count[column] > 0) {
                int x = coord.x() * 16 + column / 16; // column = x * 16 + z
                int z = coord.z() * 16 + column % 16;
                b.block(x, z);
                for (int slot = 0; topCounts[page] > 0 && slot < NavOverlay.TOPS; slot++) {
                    int y = tops[page][column * NavOverlay.TOPS + slot];
                    if (y != 0) b.top(x, z, y);
                }
            }
        }
        return b.build();
    }
}
