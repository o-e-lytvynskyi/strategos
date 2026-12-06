package dev.strategos.core.sim.ai.board;

import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.Slots;

/**
 * Whether a computer player's base is under attack (AI-04, 04 §14), a fact the defence publishes and the scouts and the
 * army read through the {@link Blackboard}.
 */
public final class Alerts {
    private Alerts() {}

    /** Ticks a blow counts as an attack going on: 10 seconds, the budget AI-04.2 gives a defence. */
    public static final long ATTACK = 200;

    /** Blocks from the centre inside which an enemy is at the door, and the all clear waits on. */
    public static final double NEAR = 32;

    /** Health under this share of the most sends a soldier home. */
    public static final double WOUNDED = 0.30;

    /** {@link #WOUNDED} in per cent. */
    public static final int WOUNDED_PERCENT = 30;

    /** Whether a defence is going on: a blow or an enemy soldier at home within {@value #ATTACK} ticks. */
    public static boolean defending(AiMemory memory, long tick) {
        long threat = memory.get(Slots.THREAT);
        return threat != 0 && tick - (threat - 1) <= ATTACK;
    }
}
