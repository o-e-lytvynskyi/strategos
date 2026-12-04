package dev.strategos.core.sim.ai.board;

import dev.strategos.core.content.TechDef;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.Depth;
import dev.strategos.core.sim.ai.Slots;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.board.BuildOrder.Due;
import org.jspecify.annotations.Nullable;

/**
 * What the stock is kept for once the build order's step is not due (AI-09, M10 §2.12): the technology the priority
 * list saves for, read through the {@link Blackboard}.
 */
public final class TechOrder {
    private TechOrder() {}

    /** How long the stock is kept for the list's first technology: five minutes, as a research step's. */
    public static final long RESERVE_TICKS = BuildOrder.RESEARCH_RESERVE_TICKS;

    public static long hold(StrategyScript script, TechDef tech) {
        Depth d = script.depth();
        if (d.phaseHold() > 0 && tech.classes().contains(TechDef.PHASE_CLASS)) {
            return d.phaseHold();
        }
        return d.techHold() > 0 ? d.techHold() : RESERVE_TICKS;
    }

    /** Whether {@code due} is a phase the priority list saves for. */
    public static boolean savingPhase(@Nullable Due due) {
        return due != null && due.tree() && due.tech() != null && due.tech().isPhase();
    }

    /** What the stock is kept for, once the build order's step is not due (see {@link BuildOrder#due}); null for none. */
    public static @Nullable Due due(AiView view, StrategyScript script, AiMemory memory) {
        long due = memory.get(Slots.TECH_DUE);
        if (!script.reserve() || due == 0) {
            return null;
        }
        TechDef tech = view.templates().techByIndex((int) (due & 0xFFFF) - 1);
        if (tech != null && view.tick() - ((due >> 16) - 1) > hold(script, tech)) {
            return null;
        }
        return tech == null ? null : new Due(StrategyScript.Step.NONE, tech, true);
    }
}
