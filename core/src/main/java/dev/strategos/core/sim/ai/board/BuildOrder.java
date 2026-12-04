package dev.strategos.core.sim.ai.board;

import dev.strategos.core.content.TechDef;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.Slots;
import dev.strategos.core.sim.ai.StrategyScript;
import org.jspecify.annotations.Nullable;

/**
 * What the build order keeps the stock for (AI-02's {@code reserve}, AI-05): the pure computation the economy, the
 * production, the building and the research read through the {@link Blackboard}, from the script and the memory as they
 * stand when asked.
 */
public final class BuildOrder {
    private BuildOrder() {}

    /** Ticks to wait before trying another site. */
    public static final long RETRY = 100;

    /** The steps whose skips can be recorded: a nibble each in {@link Slots#SKIPPED} (a longer order is refused at parse). */
    public static final int SKIPPABLE = 16;

    /** How long the stock is kept for a due building before soldiers may have it again: a minute (AI-02). */
    public static final long RESERVE_TICKS = 1_200;

    /** Whether a research step (Town) comes before step {@code step} of the build order: its building is a later one. */
    private static boolean researchBefore(StrategyScript script, int step) {
        for (int k = 0; k < step; k++) {
            if (script.build().get(k).researches()) {
                return true;
            }
        }
        return false;
    }

    /** As {@link #RESERVE_TICKS} for a due tech, whose cost is several buildings' (AI-05): five minutes. */
    public static final long RESEARCH_RESERVE_TICKS = 6_000;

    /** What the stock is kept for: a building, or a tech; {@code tree}: one the priority list saves for (AI-09). */
    public record Due(TemplateId building, @Nullable TechDef tech, boolean tree) {
        public Due(TemplateId building, @Nullable TechDef tech) {
            this(building, tech, false);
        }

        /** Its cost in {@code resource}, thousandths. */
        public long cost(AiView view, String resource) {
            return tech == null ? view.cost(building, resource) : view.cost(tech, resource);
        }
    }

    /**
     * What the stock is kept for (AI-02's {@code reserve}; null without it or with nothing due): a dropsite by a far
     * node the stock did not cover, until it is placed, or else the build order's next step ({@link #stepDue}), or else
     * the technology the priority list saves for ({@link TechOrder#due}).
     */
    public static @Nullable Due due(AiView view, StrategyScript script, AiMemory memory) {
        if (script.reserve() && memory.get(Slots.EXPAND_SINCE) != 0) {
            return new Due(
                    new TemplateId(script.dropsite()), null); // with its resource running out, nothing else pays more
        }
        Due step = stepDue(view, script, memory);
        return step != null ? step : TechOrder.due(view, script, memory); // AI-09: then the tree's first
    }

    /**
     * The build order's part of {@link #due}: its next step, due and not yet done, a building for {@value
     * #RESERVE_TICKS} ticks, a research for {@value #RESEARCH_RESERVE_TICKS}.
     */
    public static @Nullable Due stepDue(AiView view, StrategyScript script, AiMemory memory) {
        int step = (int) memory.get(Slots.STEP);
        long since = memory.get(Slots.DUE_SINCE);
        if (!script.reserve() || step >= script.build().size() || since == 0) {
            return null;
        }
        StrategyScript.Step s = script.build().get(step);
        if (s.researches()) {
            TechDef tech = view.templates().tech(new TechId(s.research()));
            return tech == null || view.tick() - (since - 1) > RESEARCH_RESERVE_TICKS
                    ? null
                    : new Due(s.building(), tech);
        }
        boolean late = view.tick() >= 20L * script.depth().techs().from(); // the late game's holds come with its minute
        long hold = late && script.depth().hold() > 0 && researchBefore(script, step)
                ? script.depth().hold()
                : RESERVE_TICKS;
        return view.tick() - (since - 1) > hold ? null : new Due(s.building(), null);
    }
}
