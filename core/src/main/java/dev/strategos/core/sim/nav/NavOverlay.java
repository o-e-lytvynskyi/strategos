package dev.strategos.core.sim.nav;

import dev.strategos.core.shared.CoreApi;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What the core lays over the terrain (04 §9.2): building footprints, which remove the surfaces of the columns they
 * cover, so our own building blocks never become terrain, and walkable tops (BLD-14): up to {@value #TOPS} heights a
 * footprint column offers infantry as surfaces of their own, standing on nothing the voxels hold. Immutable; M1 has no
 * buildings, so matches use {@link #EMPTY} and tests build their own.
 */
@CoreApi
public final class NavOverlay {
    /** The walkable tops a column holds at most: a wall's top and one step of a tower's stair under it. */
    public static final int TOPS = 2;

    public static final NavOverlay EMPTY = new NavOverlay(new LinkedHashMap<>(), new LinkedHashMap<>());

    private final Map<PageCoord, long[]> blocked;
    private final Map<PageCoord, short[]> tops; // per page: TOPS heights a column, upper first, 0 for none

    private NavOverlay(Map<PageCoord, long[]> blocked, Map<PageCoord, short[]> tops) {
        this.blocked = blocked;
        this.tops = tops;
    }

    /** Whether any column carries a walkable top. */
    public boolean hasTops() {
        return !tops.isEmpty();
    }

    /**
     * The match-local height, in blocks, of walkable top {@code slot} (0 the upper) of column {@code x * 16 + z} of the
     * page, or 0 for none.
     */
    public int top(PageCoord page, int column, int slot) {
        short[] page2 = tops.get(page);
        return page2 == null ? 0 : page2[column * TOPS + slot];
    }

    /** Puts {@code y} among a column's tops, the upper first; no-op for one it holds or when it holds {@value #TOPS}. */
    static void insertTop(short[] slots, int column, int y) {
        int at = column * TOPS;
        for (int i = 0; i < TOPS; i++) {
            if (slots[at + i] == y) {
                return;
            }
            if (slots[at + i] < y) { // 0 is below every height: the free slot, or the lower one pushed down
                for (int j = TOPS - 1; j > i; j--) {
                    slots[at + j] = slots[at + j - 1];
                }
                slots[at + i] = (short) y;
                return;
            }
        }
    }

    /** Takes {@code y} out of a column's tops; whether it held it. */
    static boolean removeTop(short[] slots, int column, int y) {
        int at = column * TOPS;
        for (int i = 0; i < TOPS; i++) {
            if (slots[at + i] == y) {
                for (int j = i; j < TOPS - 1; j++) {
                    slots[at + j] = slots[at + j + 1];
                }
                slots[at + TOPS - 1] = 0;
                return true;
            }
        }
        return false;
    }

    /** Whether column {@code x * 16 + z} of the page lies under a footprint. */
    public boolean blocked(PageCoord page, int column) {
        long[] mask = blocked.get(page);
        return mask != null && (mask[column >> 6] & (1L << (column & 63))) != 0;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Collects footprint columns, match-local. */
    public static final class Builder {
        private final Map<PageCoord, long[]> blocked = new LinkedHashMap<>();
        private final Map<PageCoord, short[]> tops = new LinkedHashMap<>();

        public Builder block(int localX, int localZ) {
            long[] mask = blocked.computeIfAbsent(PageCoord.of(localX, localZ), p -> new long[4]);
            int column = SurfacePage.column(localX & 15, localZ & 15);
            mask[column >> 6] |= 1L << (column & 63);
            return this;
        }

        /** Gives footprint column (localX, localZ) a walkable top at match-local height {@code y} blocks (above 0). */
        public Builder top(int localX, int localZ, int y) {
            short[] slots =
                    tops.computeIfAbsent(PageCoord.of(localX, localZ), p -> new short[SurfacePage.COLUMNS * TOPS]);
            insertTop(slots, SurfacePage.column(localX & 15, localZ & 15), y);
            return this;
        }

        public NavOverlay build() {
            Map<PageCoord, long[]> copy = new LinkedHashMap<>();
            blocked.forEach((page, mask) -> copy.put(page, mask.clone()));
            Map<PageCoord, short[]> topCopy = new LinkedHashMap<>();
            tops.forEach((page, slots) -> topCopy.put(page, slots.clone()));
            return new NavOverlay(copy, topCopy);
        }
    }
}
