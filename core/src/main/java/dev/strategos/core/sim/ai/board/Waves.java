package dev.strategos.core.sim.ai.board;

import dev.strategos.core.sim.ai.StrategyScript;

/** When the script's waves muster (AI-03): the schedule the army and the player's projections share. */
public final class Waves {
    private Waves() {}

    /** The tick wave {@code wave} is due to muster, by the script's schedule. */
    public static long nominalMuster(StrategyScript.Attack attack, long wave) {
        return 20L * (attack.first() + wave * attack.every());
    }
}
