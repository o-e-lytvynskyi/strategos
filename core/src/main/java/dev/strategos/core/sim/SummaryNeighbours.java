package dev.strategos.core.sim;

import java.util.BitSet;

/** The pages round a summary page that a footprint change on its edge reaches (the large grid's halos). */
final class SummaryNeighbours {
    private SummaryNeighbours() {}

    /** Sets in {@code out} the neighbours of page {@code page} in the directions {@code dirs} marks, inside the grid. */
    static void collect(int page, byte dirs, int pagesX, int pagesZ, BitSet out) {
        int px = page % pagesX;
        int pz = page / pagesX;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if ((dx == 0 && dz == 0) || (dirs & (1 << LargeNavigation.direction(dx, dz))) == 0) {
                    continue;
                }
                int nx = px + dx;
                int nz = pz + dz;
                if (nx >= 0 && nz >= 0 && nx < pagesX && nz < pagesZ) {
                    out.set(nz * pagesX + nx);
                }
            }
        }
    }
}
