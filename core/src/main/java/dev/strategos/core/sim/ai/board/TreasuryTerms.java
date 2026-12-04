package dev.strategos.core.sim.ai.board;

import dev.strategos.core.sim.ai.StrategyScript;
import java.util.Arrays;

/**
 * The treasury's vocabulary: the priority of each category (it ranks the due items: {@code dropsite} 800, {@code step},
 * {@code stepHeld} and {@code research} 700, {@code phase} 650, {@code tech} 450, M10's precedence; the other categories
 * name what is asked for and keep nothing for themselves yet) and its patience in ticks (how long a standing request is
 * kept for: {@code dropsite} until placed; {@code step} a minute; {@code stepHeld} the depth block's {@code hold}; {@code
 * research} five minutes; {@code phase} and {@code tech} the depth block's {@code phaseHold} and {@code techHold}, five
 * minutes when 0), and whether the script keeps its stock at all.
 */
@SuppressWarnings("ArrayRecordComponent")
public record TreasuryTerms(int[] priority, long[] patience, boolean reserve) {
    /** The defaults: reserve on, no depth block. */
    public static final TreasuryTerms DEFAULT = of(0, 0, 0, true);

    /** The terms of {@code script}: its {@code reserve} and its depth block's holds. */
    public static TreasuryTerms of(StrategyScript script) {
        return of(
                script.depth().hold(), script.depth().techHold(), script.depth().phaseHold(), script.reserve());
    }

    /** The terms for the depth holds (0: the default). */
    public static TreasuryTerms of(int hold, int techHold, int phaseHold, boolean reserve) {
        int[] priority = {800, 700, 700, 700, 650, 450, 900, 890, 880, 870, 600, 410, 420, 400};
        long[] patience = new long[priority.length];
        Arrays.fill(patience, BuildOrder.RESERVE_TICKS);
        patience[Treasury.DROPSITE] = Long.MAX_VALUE; // until it is placed
        patience[Treasury.STEP_HELD] = hold > 0 ? hold : BuildOrder.RESERVE_TICKS;
        patience[Treasury.RESEARCH] = BuildOrder.RESEARCH_RESERVE_TICKS;
        patience[Treasury.TECH] = techHold > 0 ? techHold : BuildOrder.RESEARCH_RESERVE_TICKS;
        patience[Treasury.PHASE] = phaseHold > 0 ? phaseHold : patience[Treasury.TECH];
        return new TreasuryTerms(priority, patience, reserve);
    }

    /** Whether {@code category} names a technology (its item is a tech id), not a template. */
    static boolean tech(int category) {
        return category == Treasury.RESEARCH || category == Treasury.PHASE || category == Treasury.TECH;
    }

    /** Whether {@code category} is one the stock can be kept for. */
    static boolean due(int category) {
        return category <= Treasury.TECH;
    }
}
