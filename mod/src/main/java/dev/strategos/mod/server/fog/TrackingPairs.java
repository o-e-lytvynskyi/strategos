package dev.strategos.mod.server.fog;

import it.unimi.dsi.fastutil.ints.IntRBTreeSet;
import java.util.Arrays;

final class TrackingPairs {
    private TrackingPairs() {}

    /** Stable unsigned handle order. The full form also rechecks handles that stayed visible through a view change. */
    static int[] changed(int[] before, int[] after, boolean full) {
        if (!full && Arrays.equals(before, after)) return new int[0];
        var work = new IntRBTreeSet(Integer::compareUnsigned);
        for (int handle : before) work.add(handle);
        for (int handle : after) {
            if (!work.add(handle) && !full) work.remove(handle);
        }
        return work.toIntArray();
    }
}
