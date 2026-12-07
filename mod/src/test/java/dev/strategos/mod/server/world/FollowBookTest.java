package dev.strategos.mod.server.world;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * M13 T11: the follow tickets' bookkeeping (CORE-09): placing, placing again, releasing, the cap, and the chunks that
 * neighbouring pages share. A page's chunks here are its own and the one each side, as a row of a page's 3 x 3.
 */
class FollowBookTest {
    private static final FollowBook.Chunks ROW = (page, out) -> {
        out[0] = page - 1L;
        out[1] = page;
        out[2] = page + 1L;
        return 3;
    };

    /** What the book did, in order: {@code +c} a chunk's ticket placed, {@code ~c} again, {@code -c} removed. */
    private static final class Log implements FollowBook.Sink {
        final List<String> events = new ArrayList<>();
        final TreeSet<Long> live = new TreeSet<>();
        final List<Integer> heldPages = new ArrayList<>();
        boolean loaded = true;

        @Override
        public void placeChunk(long chunk) {
            events.add((live.add(chunk) ? "+" : "~") + chunk);
        }

        @Override
        public void removeChunk(long chunk) {
            events.add("-" + chunk);
            live.remove(chunk);
        }

        @Override
        public boolean held(int page) {
            heldPages.add(page);
            return loaded;
        }
    }

    private static FollowBook book() {
        return new FollowBook(100, ROW);
    }

    @Test
    void aWantedPageIsPlacedOnceAndPlacedAgainEveryFortyTicks() {
        FollowBook book = book();
        Log log = new Log();
        for (long tick = 1; tick <= 130; tick++) {
            book.want(7);
            book.reconcile(tick, 8, log);
        }
        assertThat(log.events).containsExactly("+6", "+7", "+8", "~6", "~7", "~8", "~6", "~7", "~8", "~6", "~7", "~8");
        assertThat(book.held()).isEqualTo(1);
        assertThat(log.heldPages).containsExactly(7);
    }

    @Test
    void aHeldPageTheCoreEvictedIsCapturedAgainOnceNoMatterHowLongItIsHeld() {
        FollowBook book = book();
        Log log = new Log();
        for (long tick = 1; tick <= 5; tick++) {
            book.want(7);
            book.reconcile(tick, 8, log);
        }
        assertThat(log.heldPages).containsExactly(7);
        book.evicted(7); // the core dropped the page to a summary while its chunks stay loaded: no load event will come
        book.evicted(9); // a page nobody holds is none of the book's business
        book.want(7);
        book.reconcile(6, 8, log);
        assertThat(log.heldPages).containsExactly(7, 7);
        book.want(7);
        book.reconcile(7, 8, log);
        assertThat(log.heldPages).as("once per eviction").containsExactly(7, 7);
    }

    @Test
    void aHeldPageWhoseChunkIsNotAccessibleYetIsAskedForEveryTickUntilItIs() {
        // a chunk that is still in memory but no longer accessible (a ticket lapsed) comes back to FULL with no load
        // event, so the capture it needs cannot wait for one
        FollowBook book = book();
        Log log = new Log();
        log.loaded = false;
        for (long tick = 1; tick <= 3; tick++) {
            book.want(7);
            book.reconcile(tick, 8, log);
        }
        assertThat(log.heldPages).as("once a tick from holding").containsExactly(7, 7, 7);
        log.loaded = true;
        book.want(7);
        book.reconcile(4, 8, log);
        book.want(7);
        book.reconcile(5, 8, log);
        assertThat(log.heldPages).as("answered, then left alone").hasSize(4);
        book.want(8);
        book.reconcile(6, 8, log); // page 7 is no longer wanted and goes
        log.loaded = false;
        book.want(9);
        book.reconcile(7, 8, log);
        book.reconcile(8, 8, log); // nothing wanted: both released, nothing is asked for
        int asked = log.heldPages.size();
        book.reconcile(9, 8, log);
        assertThat(log.heldPages).hasSize(asked);
    }

    @Test
    void aPageNoLongerWantedIsReleasedThatTick() {
        FollowBook book = book();
        Log log = new Log();
        book.want(30);
        book.want(50);
        book.reconcile(1, 8, log);
        book.want(50);
        book.reconcile(2, 8, log);
        assertThat(log.live).containsExactly(49L, 50L, 51L);
        assertThat(book.holds(30)).isFalse();
        assertThat(book.holds(50)).isTrue();
    }

    @Test
    void releasingOnePageKeepsTheChunksANeighbouringPageStillNeeds() {
        FollowBook book = book();
        Log log = new Log();
        book.want(10);
        book.want(11); // chunks 9..11 and 10..12: 10 and 11 are shared
        book.reconcile(1, 8, log);
        assertThat(log.live).containsExactly(9L, 10L, 11L, 12L);
        assertThat(log.events).containsOnly("+9", "+10", "+11", "+12"); // a shared chunk's ticket is placed once

        book.want(11); // page 10's want ends
        book.reconcile(2, 8, log);
        assertThat(log.live).as("only page 10's own chunk goes").containsExactly(10L, 11L, 12L);

        book.reconcile(3, 8, log); // page 11's want ends too
        assertThat(log.live).isEmpty();
        assertThat(book.chunksHeld()).isZero();
    }

    @Test
    void neverMoreThanTheCapAreHeldAndAFreedSlotGoesToTheLowestWaiting() {
        FollowBook book = book();
        Log log = new Log();
        for (int page = 10; page < 15; page++) {
            book.want(page * 4);
        }
        book.reconcile(1, 2, log);
        assertThat(book.held()).isEqualTo(2);
        assertThat(log.heldPages).containsExactly(40, 44);

        for (int page = 11; page < 15; page++) { // page 40 is not wanted any more: its slot is freed first
            book.want(page * 4);
        }
        book.reconcile(2, 2, log);
        assertThat(book.held()).isEqualTo(2);
        assertThat(log.heldPages).containsExactly(40, 44, 48);
    }

    @Test
    void aShiftingSetOfWantsNeverHoldsMoreThanTheCapAtAnyTick() {
        FollowBook book = book();
        Log log = new Log();
        int peak = 0;
        for (long tick = 1; tick <= 200; tick++) {
            for (int k = 0; k < 8; k++) {
                book.want((int) (tick / 3 % 4) * 20 + k * 2 % 20); // a different set every three ticks
            }
            book.reconcile(tick, 4, log);
            assertThat(book.held()).isLessThanOrEqualTo(4);
            peak = Math.max(peak, book.held());
        }
        assertThat(peak).isEqualTo(4);
    }

    @Test
    void clearReleasesEverythingHeldAndForgetsTheWants() {
        FollowBook book = book();
        Log log = new Log();
        book.want(10);
        book.want(20);
        book.reconcile(1, 8, log);
        book.want(50);
        book.clear(log);
        assertThat(log.live).isEmpty();
        assertThat(book.held()).isZero();
        book.reconcile(2, 8, log); // the want made before clear is gone
        assertThat(book.held()).isZero();
    }
}
