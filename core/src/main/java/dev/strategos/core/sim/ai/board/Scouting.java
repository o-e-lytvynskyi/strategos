package dev.strategos.core.sim.ai.board;

import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.Slots;

/** The start scout (AI-07): which unit is out looking for the enemy's start, a fact the scout manager publishes. */
public final class Scouting {
    private Scouting() {}

    /** Handle of the unit currently dedicated to start scouting, or 0 when all starts are scouted or none is out. */
    public static int scoutHandle(AiMemory memory) {
        return (int) memory.get(Slots.SCOUT_UNIT);
    }
}
