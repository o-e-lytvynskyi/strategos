package dev.strategos.core.sim;

import dev.strategos.core.shared.CoreApi;

/**
 * Emitted at most once per page per tick in ascending page order when a non-resident page is needed: either a grid
 * publication saw its portal node set change while a summary, or a path request asked for a goal inside it. A {@code
 * follow} want (CORE-09, M13 §2.6) is the next page of a group travelling across summary pages, one of the first {@code
 * followTickets} groups of the tick's ranking; it follows the plain wants of the tick, in ascending page order, and it
 * is the one the adapter places a follow ticket for.
 */
@CoreApi
public record PageWanted(int px, int pz, boolean follow) implements OutputEvent {
    /** A plain want. */
    public PageWanted(int px, int pz) {
        this(px, pz, false);
    }
}
