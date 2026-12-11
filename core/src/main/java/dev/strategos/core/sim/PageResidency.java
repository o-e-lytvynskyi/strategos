package dev.strategos.core.sim;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.nav.HaloStrip;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageSummary;
import dev.strategos.core.sim.space.ChunkMask;
import it.unimi.dsi.fastutil.ints.IntList;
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
    /** PATH-14: kept only for pages evicted while the water grid existed, or restored from a store that had them. */
    private @Nullable PageSummary @Nullable [] waterSummaries; // allocated by the first one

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

    @Nullable PageSummary waterSummary(int page) {
        return waterSummaries == null ? null : waterSummaries[page];
    }

    /** The water summaries of every page that has one, for a water grid built after those pages were evicted. */
    List<PageSummary> waterSummaries() {
        List<PageSummary> out = new ArrayList<>();
        if (waterSummaries == null) {
            return out;
        }
        for (int p = 0; p < total; p++) {
            PageSummary summary = waterSummaries[p];
            if (summary != null && state[p] == SUMMARY) {
                out.add(summary);
            }
        }
        return out;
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
            if (waterSummaries != null) {
                waterSummaries[page] = null;
            }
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

    /** {@code water} holds a summary for each victim the water grid had, else null. */
    void markEvicted(int[] victims, PageSummary[] infantry, PageSummary[] large, @Nullable PageSummary[] water) {
        for (int k = 0; k < victims.length; k++) {
            int p = victims[k];
            state[p] = SUMMARY;
            infantrySummaries[p] = infantry[k];
            largeSummaries[p] = large[k];
            setWater(p, water[k]);
            residentCount--;
        }
    }

    private void setWater(int page, @Nullable PageSummary summary) {
        if (summary == null && waterSummaries == null) {
            return;
        }
        if (waterSummaries == null) {
            waterSummaries = new PageSummary[total];
        }
        waterSummaries[page] = summary;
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
     * page's infantry and large {@link PageSummary#hash()} in ascending page order. {@code waterHashes} (PATH-14) is
     * empty unless the match has naval content, then holds each summary page's water hash, 0 for none.
     */
    @CoreApi
    public record Saved(
            List<Long> summaryBits,
            List<Long> lastOccupied,
            List<Long> infantryHashes,
            List<Long> largeHashes,
            @Nullable Nav nav,
            List<Long> waterHashes) {
        public Saved {
            summaryBits = List.copyOf(summaryBits);
            lastOccupied = List.copyOf(lastOccupied);
            infantryHashes = List.copyOf(infantryHashes);
            largeHashes = List.copyOf(largeHashes);
            waterHashes = List.copyOf(waterHashes);
        }

        public Saved(
                List<Long> summaryBits,
                List<Long> lastOccupied,
                List<Long> infantryHashes,
                List<Long> largeHashes,
                @Nullable Nav nav) {
            this(summaryBits, lastOccupied, infantryHashes, largeHashes, nav, List.of());
        }

        public Saved(
                List<Long> summaryBits, List<Long> lastOccupied, List<Long> infantryHashes, List<Long> largeHashes) {
            this(summaryBits, lastOccupied, infantryHashes, largeHashes, null);
        }

        /** The same residency with {@code navigation} left waiting (absent when nothing waits). */
        Saved with(@Nullable Nav navigation) {
            return new Saved(summaryBits, lastOccupied, infantryHashes, largeHashes, navigation, waterHashes);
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

    Saved save(boolean naval) {
        long[] words = new long[(total + 63) >>> 6];
        List<Long> inf = new ArrayList<>();
        List<Long> lrg = new ArrayList<>();
        List<Long> wtr = new ArrayList<>();
        List<Long> ticks = new ArrayList<>(total);
        for (int p = 0; p < total; p++) {
            ticks.add(lastOccupied[p]);
            if (state[p] == SUMMARY) {
                words[p >>> 6] |= 1L << (p & 63);
                inf.add(Objects.requireNonNull(infantrySummaries[p]).hash());
                lrg.add(summaryHash(Objects.requireNonNull(largeSummaries[p])));
                if (naval) {
                    PageSummary water = waterSummary(p);
                    wtr.add(water == null ? 0L : water.hash());
                }
            }
        }
        List<Long> bits = new ArrayList<>(words.length);
        for (long w : words) {
            bits.add(w);
        }
        return new Saved(bits, ticks, inf, lrg, null, wtr);
    }

    /**
     * Restores residency from {@code saved} and {@code summaries}; returns the count of summary pages whose summaries
     * were missing or mismatched (those pages fall back to {@link #UNPUBLISHED}). With {@code naval} content a page's
     * water summary must be the saved one too (or absent when none was saved), so none is planned over a stale slot.
     * An empty water list on a naval-content match is a save from before water summaries (PATH-14): its land summaries
     * restore as ever and its pages have no water summary, computed again when a page next becomes resident and is
     * evicted.
     */
    int restore(Saved saved, SummarySource summaries, boolean naval) {
        Arrays.fill(infantrySummaries, null);
        Arrays.fill(largeSummaries, null);
        waterSummaries = null;
        int summaryIndex = 0;
        int missing = 0;
        boolean predatesWater = naval && saved.waterHashes().isEmpty();
        for (int p = 0; p < total; p++) {
            lastOccupied[p] = saved.lastOccupied().get(p);
            if (state[p] == OUTSIDE) {
                continue;
            }
            boolean isSummary = (saved.summaryBits().get(p >>> 6) & (1L << (p & 63))) != 0;
            if (isSummary) {
                long expectedInfHash = saved.infantryHashes().get(summaryIndex);
                long expectedLrgHash = saved.largeHashes().get(summaryIndex);
                long expectedWtrHash =
                        naval && summaryIndex < saved.waterHashes().size()
                                ? saved.waterHashes().get(summaryIndex)
                                : -1L; // -1: not saved, never matches a real summary
                summaryIndex++;
                PageSummary inf = summaries.summary(p, MobilityClass.INFANTRY);
                PageSummary lrg = summaries.summary(p, MobilityClass.LARGE);
                int px = p % pagesX;
                int pz = p / pagesX;
                PageSummary wtr = summaries.summary(p, MobilityClass.NAVAL);
                if (wtr != null && (wtr.coord().x() != px || wtr.coord().z() != pz)) {
                    wtr = null;
                }
                boolean waterOk = !naval
                        || predatesWater
                        || (wtr == null ? expectedWtrHash == 0L : wtr.hash() == expectedWtrHash);
                if (waterOk
                        && inf != null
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
                    setWater(p, predatesWater ? null : wtr);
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

    static List<Integer> indices(IntList queue) {
        List<Integer> out = new ArrayList<>(queue.size());
        for (int k = 0; k < queue.size(); k++) {
            out.add(queue.getInt(k));
        }
        return out;
    }

    static List<Integer> indices(BitSet set) {
        List<Integer> out = new ArrayList<>(set.cardinality());
        for (int i = set.nextSetBit(0); i >= 0; i = set.nextSetBit(i + 1)) {
            out.add(i);
        }
        return out;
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
        if (!saved.waterHashes().isEmpty() && saved.waterHashes().size() != summaryCount) {
            return "residency water hash count " + saved.waterHashes().size() + ", expected " + summaryCount;
        }
        if (saved.infantryHashes().size() != summaryCount || saved.largeHashes().size() != summaryCount) {
            return "residency summary hash count mismatch: bits=" + summaryCount
                    + ", infantry=" + saved.infantryHashes().size()
                    + ", large=" + saved.largeHashes().size();
        }
        return null;
    }
}
