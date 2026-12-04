package dev.strategos.core.sim.ai.board;

import dev.strategos.core.sim.ai.Slots;

/**
 * The build order's constants (AI-02's {@code reserve}, AI-05): the retry wait and the patience the {@link Treasury}
 * gives a due step.
 */
public final class BuildOrder {
    private BuildOrder() {}

    /** Ticks to wait before trying another site. */
    public static final long RETRY = 100;

    /** The steps whose skips can be recorded: a nibble each in {@link Slots#SKIPPED} (a longer order is refused at parse). */
    public static final int SKIPPABLE = 16;

    /** How long the stock is kept for a due building before soldiers may have it again: a minute (AI-02). */
    public static final long RESERVE_TICKS = 1_200;

    /** As {@link #RESERVE_TICKS} for a due tech, whose cost is several buildings' (AI-05): five minutes. */
    public static final long RESEARCH_RESERVE_TICKS = 6_000;
}
