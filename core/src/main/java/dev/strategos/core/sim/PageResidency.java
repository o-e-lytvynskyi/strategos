package dev.strategos.core.sim;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.nav.HaloStrip;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageSummary;
import dev.strategos.core.sim.space.ChunkMask;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Per-page residency state for an open-world (masked) match (M13 §2.3): every page in the bounding box is
 * {@link #OUTSIDE} (no chunk in the mask), {@link #UNPUBLISHED} (in-mask, never captured yet), {@link #RESIDENT} (a
 * published {@code SurfacePage} in the grid), or {@link #SUMMARY} (evicted to its {@link PageSummary} in both grids),
 * with the tick it was last occupied by a live unit. Only {@code RESIDENT} pages count against {@link
 * MatchRules#residentPages()} and can be evicted, at most {@value #EVICT_PER_TICK} per tick. Absent for arenas.
 */
public final class PageResidency {
    static final byte OUTSIDE = 0;
    static final byte RESIDENT = 1;
    static final byte SUMMARY = 2;
    static final byte UNPUBLISHED = 3;

    /** Maximum pages evicted per tick: spreads {@code PageSummary.of} cost across ticks. */
    static final int EVICT_PER_TICK = 16;

    private final int pagesX;
    private final int pagesZ;
    private final int total;
    private final byte[] state;
    private final long[] lastOccupied;
    private final @Nullable PageSummary[] infantrySummaries;
    private final @Nullable PageSummary[] largeSummaries;
    private final int[] candidates;
    private int residentCount;

    PageResidency(MatchBounds bounds) {
        ChunkMask mask = Objects.requireNonNull(bounds.mask(), "PageResidency requires a masked space");
        this.pagesX = bounds.sizeX() >> 4;
        this.pagesZ = bounds.sizeZ() >> 4;
        this.total = pagesX * pagesZ;
        this.state = new byte[total];
        this.lastOccupied = new long[total];
        this.infantrySummaries = new PageSummary[total];
        this.largeSummaries = new PageSummary[total];
        this.candidates = new int[total];
        for (int pz = 0; pz < pagesZ; pz++) {
            for (int px = 0; px < pagesX; px++) {
                int p = pz * pagesX + px;
                state[p] = mask.contains(px, pz) ? UNPUBLISHED : OUTSIDE;
            }
        }
        this.residentCount = 0;
    }

    int pagesX() {
        return pagesX;
    }

    int pagesZ() {
        return pagesZ;
    }

    int totalPages() {
        return total;
    }

    int residentCount() {
        return residentCount;
    }

    boolean isOutside(int page) {
        return state[page] == OUTSIDE;
    }

    boolean isResident(int page) {
        return state[page] == RESIDENT;
    }

    boolean isSummary(int page) {
        return state[page] == SUMMARY;
    }

    MatchQueries.PageState queryState(int page) {
        return switch (state[page]) {
            case RESIDENT -> MatchQueries.PageState.RESIDENT;
            case SUMMARY -> MatchQueries.PageState.SUMMARY;
            case UNPUBLISHED -> MatchQueries.PageState.UNPUBLISHED;
            default -> MatchQueries.PageState.OUTSIDE;
        };
    }

    long lastOccupied(int page) {
        return lastOccupied[page];
    }

    @Nullable PageSummary infantrySummary(int page) {
        return infantrySummaries[page];
    }

    @Nullable PageSummary largeSummary(int page) {
        return largeSummaries[page];
    }

    void touchOccupied(int page, long tick) {
        if (state[page] != OUTSIDE) {
            lastOccupied[page] = tick;
        }
    }

    void makeResident(int page, long tick) {
        if (state[page] == UNPUBLISHED || state[page] == SUMMARY) {
            state[page] = RESIDENT;
            lastOccupied[page] = tick;
            infantrySummaries[page] = null;
            largeSummaries[page] = null;
            residentCount++;
        }
    }

    void restoreResident(int page) {
        if (state[page] == UNPUBLISHED) {
            state[page] = RESIDENT;
            residentCount++;
        }
    }

    /**
     * Picks up to {@code min(residentCount - cap, EVICT_PER_TICK)} non-excluded {@link #RESIDENT} pages with the lowest
     * {@code lastOccupied} tick, breaking ties by lowest page index, and returns them in ascending page index order.
     */
    int[] pickVictims(int cap, BitSet excluded) {
        int excess = residentCount - cap;
        if (excess <= 0) {
            return new int[0];
        }
        int limit = Math.min(excess, EVICT_PER_TICK);
        int count = 0;
        for (int p = 0; p < total; p++) {
            if (state[p] == RESIDENT && !excluded.get(p)) {
                candidates[count++] = p;
            }
        }
        if (count == 0) {
            return new int[0];
        }
        int take = Math.min(limit, count);
        for (int i = count / 2 - 1; i >= 0; i--) {
            siftDown(i, count);
        }
        int[] victims = new int[take];
        int heapSize = count;
        for (int k = 0; k < take; k++) {
            victims[k] = candidates[0];
            candidates[0] = candidates[--heapSize];
            siftDown(0, heapSize);
        }
        Arrays.sort(victims);
        return victims;
    }

    private void siftDown(int index, int size) {
        int value = candidates[index];
        int half = size >>> 1;
        while (index < half) {
            int child = (index << 1) + 1;
            int c = candidates[child];
            int right = child + 1;
            if (right < size && less(candidates[right], c)) {
                child = right;
                c = candidates[right];
            }
            if (!less(c, value)) {
                break;
            }
            candidates[index] = c;
            index = child;
        }
        candidates[index] = value;
    }

    private boolean less(int a, int b) {
        long ta = lastOccupied[a];
        long tb = lastOccupied[b];
        return ta != tb ? ta < tb : a < b;
    }

    void markEvicted(int[] victims, PageSummary[] infantry, PageSummary[] large) {
        for (int k = 0; k < victims.length; k++) {
            int p = victims[k];
            state[p] = SUMMARY;
            infantrySummaries[p] = infantry[k];
            largeSummaries[p] = large[k];
            residentCount--;
        }
    }

    long mix(long h) {
        h = Hasher.mix(h, 0x5245534944454E54L);
        h = Hasher.mix(h, total);
        for (int p = 0; p < total; p++) {
            h = Hasher.mix(h, state[p]);
            h = Hasher.mix(h, lastOccupied[p]);
        }
        return h;
    }

    /**
     * Saved residency metadata of a masked match (M13 §2.3): summary bitset, last-occupied ticks, and each summary
     * page's infantry and large {@link PageSummary#hash()} in ascending page order.
     */
    @CoreApi
    public record Saved(
            List<Long> summaryBits,
            List<Long> lastOccupied,
            List<Long> infantryHashes,
            List<Long> largeHashes,
            @Nullable Nav nav) {
        public Saved {
            summaryBits = List.copyOf(summaryBits);
            lastOccupied = List.copyOf(lastOccupied);
            infantryHashes = List.copyOf(infantryHashes);
            largeHashes = List.copyOf(largeHashes);
        }

        public Saved(
                List<Long> summaryBits, List<Long> lastOccupied, List<Long> infantryHashes, List<Long> largeHashes) {
            this(summaryBits, lastOccupied, infantryHashes, largeHashes, null);
        }

        /** The same residency with {@code navigation} left waiting (absent when nothing waits). */
        Saved with(@Nullable Nav navigation) {
            return new Saved(summaryBits, lastOccupied, infantryHashes, largeHashes, navigation);
        }
    }

    /**
     * What the paced rebuilding of the navigation grids still has to do when the match is saved (M13 T16b, T16c): for
     * the infantry grid, the pages whose portals wait, those among them that changed themselves and the dirty
     * clusters; the same three for the large grid; and the ticks running that published pages. Written only while
     * something waits, so a match without a backlog saves and hashes as before.
     */
    @CoreApi
    public record Nav(
            List<Integer> pending,
            List<Integer> fresh,
            List<Integer> dirty,
            List<Integer> largePending,
            List<Integer> largeFresh,
            List<Integer> largeDirty,
            int busy) {
        public Nav {
            pending = List.copyOf(pending);
            fresh = List.copyOf(fresh);
            dirty = List.copyOf(dirty);
            largePending = List.copyOf(largePending);
            largeFresh = List.copyOf(largeFresh);
            largeDirty = List.copyOf(largeDirty);
        }
    }

    Saved save() {
        long[] words = new long[(total + 63) >>> 6];
        List<Long> inf = new ArrayList<>();
        List<Long> lrg = new ArrayList<>();
        List<Long> ticks = new ArrayList<>(total);
        for (int p = 0; p < total; p++) {
            ticks.add(lastOccupied[p]);
            if (state[p] == SUMMARY) {
                words[p >>> 6] |= 1L << (p & 63);
                inf.add(Objects.requireNonNull(infantrySummaries[p]).hash());
                lrg.add(summaryHash(Objects.requireNonNull(largeSummaries[p])));
            }
        }
        List<Long> bits = new ArrayList<>(words.length);
        for (long w : words) {
            bits.add(w);
        }
        return new Saved(bits, ticks, inf, lrg);
    }

    /**
     * Restores residency from {@code saved} and {@code summaries}; returns the count of summary pages whose summaries
     * were missing or mismatched (those pages fall back to {@link #UNPUBLISHED}).
     */
    int restore(Saved saved, SummarySource summaries) {
        Arrays.fill(infantrySummaries, null);
        Arrays.fill(largeSummaries, null);
        int summaryIndex = 0;
        int missing = 0;
        for (int p = 0; p < total; p++) {
            lastOccupied[p] = saved.lastOccupied().get(p);
            if (state[p] == OUTSIDE) {
                continue;
            }
            boolean isSummary = (saved.summaryBits().get(p >>> 6) & (1L << (p & 63))) != 0;
            if (isSummary) {
                long expectedInfHash = saved.infantryHashes().get(summaryIndex);
                long expectedLrgHash = saved.largeHashes().get(summaryIndex);
                summaryIndex++;
                PageSummary inf = summaries.summary(p, MobilityClass.INFANTRY);
                PageSummary lrg = summaries.summary(p, MobilityClass.LARGE);
                int px = p % pagesX;
                int pz = p / pagesX;
                if (inf != null
                        && lrg != null
                        && inf.coord().x() == px
                        && inf.coord().z() == pz
                        && lrg.coord().x() == px
                        && lrg.coord().z() == pz
                        && inf.hash() == expectedInfHash
                        && summaryHash(lrg) == expectedLrgHash) {
                    state[p] = SUMMARY;
                    infantrySummaries[p] = inf;
                    largeSummaries[p] = lrg;
                } else {
                    state[p] = UNPUBLISHED;
                    missing++;
                }
            } else {
                state[p] = UNPUBLISHED;
            }
        }
        residentCount = 0;
        return missing;
    }

    private static long summaryHash(PageSummary summary) {
        HaloStrip halo = summary.halo();
        return halo == null ? summary.hash() : halo.mixInto(summary.hash());
    }

    /** Validates {@code saved} against {@code bounds} and {@code tick}; returns an error message or null. */
    public static @Nullable String savedProblem(MatchBounds bounds, long tick, Saved saved) {
        ChunkMask mask = bounds.mask();
        if (mask == null) {
            return "arena snapshot cannot carry residency";
        }
        int pagesX = bounds.sizeX() >> 4;
        int pagesZ = bounds.sizeZ() >> 4;
        int total = pagesX * pagesZ;
        int expectedWords = (total + 63) >>> 6;
        if (saved.summaryBits().size() != expectedWords) {
            return "residency summary bitset has " + saved.summaryBits().size() + " words, expected " + expectedWords;
        }
        if ((total & 63) != 0 && (saved.summaryBits().get(expectedWords - 1) >>> (total & 63)) != 0) {
            return "residency summary bitset has padding bits set";
        }
        if (saved.lastOccupied().size() != total) {
            return "residency lastOccupied has " + saved.lastOccupied().size() + " entries, expected " + total;
        }
        int summaryCount = 0;
        for (int p = 0; p < total; p++) {
            long t = saved.lastOccupied().get(p);
            if (t < 0 || t > tick) {
                return "residency lastOccupied[" + p + "]=" + t + " outside 0.." + tick;
            }
            int px = p % pagesX;
            int pz = p / pagesX;
            boolean inside = mask.contains(px, pz);
            if (!inside && t != 0) {
                return "residency sets lastOccupied[" + p + "]=" + t + " on outside page (" + px + ", " + pz + ")";
            }
            boolean isSummary = (saved.summaryBits().get(p >>> 6) & (1L << (p & 63))) != 0;
            if (isSummary) {
                if (!inside) {
                    return "residency marks outside page (" + px + ", " + pz + ") as summary";
                }
                summaryCount++;
            }
        }
        if (saved.infantryHashes().size() != summaryCount || saved.largeHashes().size() != summaryCount) {
            return "residency summary hash count mismatch: bits=" + summaryCount
                    + ", infantry=" + saved.infantryHashes().size()
                    + ", large=" + saved.largeHashes().size();
        }
        return null;
    }
}
