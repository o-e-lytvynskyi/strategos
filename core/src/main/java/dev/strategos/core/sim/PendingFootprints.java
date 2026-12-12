package dev.strategos.core.sim;

import dev.strategos.core.sim.nav.FootprintOverlay;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The changes to the footprint overlay that no paced rebuild has published yet (spec M3 §1.6 row 5): a block, release,
 * raised top or lowered top at match-local column (x, z), in the order made, kept per page until the page is rebuilt
 * from the overlay. Live, the page's surfaces still show the overlay as it was before them; a match restored from a
 * snapshot would build the surfaces from the overlay as it is, and a path planned or smoothed in between would differ.
 * So a snapshot keeps them ({@link #save}), and a restore undoes them on the overlay before the pages are published and
 * makes them again afterwards. Only a few at a time, in the ticks between two rebuilds: never saved otherwise.
 */
final class PendingFootprints {
    static final int BLOCK = 0;
    static final int RELEASE = 1;
    static final int RAISE = 2;
    static final int LOWER = 3;
    private static final int STRIDE = 5; // page, kind, x, z, y

    private int[] log = new int[STRIDE * 4];
    private int size;

    /** Notes a change whose page is not rebuilt yet; a summary page is never rebuilt from it, so it keeps none. */
    void note(MatchState s, int kind, int x, int z, int y) {
        int page = (z >> 4) * ((s.config().bounds().sizeX() + 15) >> 4) + (x >> 4);
        PageResidency residency = s.terrain().residency();
        if (residency == null || !residency.isSummary(page)) {
            add(page, kind, x, z, y);
        }
    }

    private void add(int page, int kind, int x, int z, int y) {
        if (size + STRIDE > log.length) {
            log = Arrays.copyOf(log, log.length * 2);
        }
        log[size] = page;
        log[size + 1] = kind;
        log[size + 2] = x;
        log[size + 3] = z;
        log[size + 4] = y;
        size += STRIDE;
    }

    /** Page {@code page} was rebuilt from the overlay as it stands: its changes are published. */
    void dropPage(int page) {
        int kept = 0;
        for (int i = 0; i < size; i += STRIDE) {
            if (log[i] != page) {
                if (kept != i) {
                    System.arraycopy(log, i, log, kept, STRIDE);
                }
                kept += STRIDE;
            }
        }
        size = kept;
    }

    /** The changes as {kind, x, z, y} quadruples in the order made; empty for none. */
    List<Integer> save() {
        List<Integer> out = new ArrayList<>(size / STRIDE * 4);
        for (int i = 0; i < size; i += STRIDE) {
            for (int k = 1; k < STRIDE; k++) {
                out.add(log[i + k]);
            }
        }
        return out;
    }

    /** Takes {@code ops} (as {@link #save} wrote them) back off {@code overlay}, the last first. */
    static void undo(FootprintOverlay overlay, List<Integer> ops) {
        for (int i = ops.size() - 4; i >= 0; i -= 4) {
            int x = ops.get(i + 1);
            int z = ops.get(i + 2);
            int y = ops.get(i + 3);
            switch (ops.get(i)) {
                case BLOCK -> overlay.release(x, z);
                case RELEASE -> overlay.block(x, z);
                case RAISE -> overlay.lowerTop(x, z, y);
                default -> overlay.raiseTop(x, z, y);
            }
        }
    }
}
