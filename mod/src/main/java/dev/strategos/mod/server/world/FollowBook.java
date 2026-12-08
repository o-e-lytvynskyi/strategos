package dev.strategos.mod.server.world;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.BitSet;

/**
 * The bookkeeping of a match's follow tickets (CORE-09, M13 §2.6), apart from the level it places them in: which pages
 * hold tickets and since which tick, and how many held pages need each chunk. The core wants the pages of its first
 * {@code followTickets} groups at every tick; a page is placed when first wanted, placed again every {@value
 * #REPLACE_EVERY} ticks while it is still wanted (the ticket's lifespan is {@value FollowTickets#LIFESPAN}, so a want
 * that stands never lapses), and released the tick it is no longer wanted. Never more than {@code cap} pages are held: a
 * want beyond it waits until a page is released.
 *
 * <p>The 3 x 3 chunks of neighbouring pages overlap, and the distance manager keeps one ticket for each (type, level,
 * key) (DistanceManager.java:152-157), so the book counts the held pages that need each chunk: a chunk's ticket is
 * placed when its count goes from 0 to 1 and removed when it goes back to 0, and releasing one page leaves the chunks
 * another still needs. Server thread only; nothing is allocated in a steady state.
 */
final class FollowBook {
    /** Ticks between the placings of a page that stays wanted. */
    static final int REPLACE_EVERY = 40;

    /** The chunks a page needs: their keys into {@code out}, returning how many. */
    interface Chunks {
        int of(int page, long[] out);
    }

    /** What the book does to the world. */
    interface Sink {
        /** A ticket for chunk {@code chunk}, new or again (a ticket placed again starts its lifespan over). */
        void placeChunk(long chunk);

        void removeChunk(long chunk);

        /**
         * Page {@code page} is held and needs capturing, being newly held or evicted by the core: its chunk may be
         * loaded already, and then no load event will come to capture it. True once it was asked for (its chunk is
         * loaded); false when the chunk is not accessible yet, and the book asks again at the end of every tick: a chunk
         * a lapsed ticket left in memory comes back without a load event too.
         */
        boolean held(int page);
    }

    private static final int MAX_CHUNKS = 9;

    private final Chunks chunks;
    private final BitSet held = new BitSet();
    private final BitSet wanted = new BitSet();
    private final BitSet awaiting = new BitSet();
    private final long[] since;
    private final Long2IntOpenHashMap needed = new Long2IntOpenHashMap();
    private final long[] scratch = new long[MAX_CHUNKS];
    private int heldCount;

    /** A book of a space of {@code pages} pages. */
    FollowBook(int pages, Chunks chunks) {
        this.chunks = chunks;
        this.since = new long[pages];
    }

    /** Page {@code page} is wanted this tick. */
    void want(int page) {
        wanted.set(page);
    }

    /** The core dropped page {@code page} to a summary; one held is captured again. */
    void evicted(int page) {
        if (held.get(page)) {
            awaiting.set(page);
        }
    }

    /** The pages held now. */
    int held() {
        return heldCount;
    }

    boolean holds(int page) {
        return held.get(page);
    }

    /** The chunks that hold a ticket now. */
    int chunksHeld() {
        return needed.size();
    }

    /**
     * Ends tick {@code tick}: releases the held pages that were not wanted in it, then places the wanted ones that are
     * new, up to {@code cap} held in all, and those whose ticket is due again. The wants are cleared.
     */
    void reconcile(long tick, int cap, Sink sink) {
        for (int page = held.nextSetBit(0); page >= 0; page = held.nextSetBit(page + 1)) {
            if (!wanted.get(page)) {
                release(page, sink);
            }
        }
        for (int page = wanted.nextSetBit(0); page >= 0; page = wanted.nextSetBit(page + 1)) {
            if (!held.get(page)) {
                if (heldCount < cap) {
                    acquire(page, tick, sink);
                    awaiting.set(page);
                }
            } else if (tick - since[page] >= REPLACE_EVERY) {
                int n = chunks.of(page, scratch);
                for (int k = 0; k < n; k++) {
                    sink.placeChunk(scratch[k]);
                }
                since[page] = tick;
            }
        }
        for (int page = awaiting.nextSetBit(0); page >= 0; page = awaiting.nextSetBit(page + 1)) {
            if (!held.get(page) || sink.held(page)) {
                awaiting.clear(page);
            }
        }
        wanted.clear();
    }

    /** Releases every page held (the match paused, ended, faulted or was disposed). */
    void clear(Sink sink) {
        for (int page = held.nextSetBit(0); page >= 0; page = held.nextSetBit(page + 1)) {
            release(page, sink);
        }
        awaiting.clear();
        wanted.clear();
    }

    private void acquire(int page, long tick, Sink sink) {
        int n = chunks.of(page, scratch);
        for (int k = 0; k < n; k++) {
            if (needed.addTo(scratch[k], 1) == 0) {
                sink.placeChunk(scratch[k]);
            }
        }
        held.set(page);
        since[page] = tick;
        heldCount++;
    }

    private void release(int page, Sink sink) {
        int n = chunks.of(page, scratch);
        for (int k = 0; k < n; k++) {
            if (needed.addTo(scratch[k], -1) == 1) {
                needed.remove(scratch[k]);
                sink.removeChunk(scratch[k]);
            }
        }
        held.clear(page);
        heldCount--;
    }
}
