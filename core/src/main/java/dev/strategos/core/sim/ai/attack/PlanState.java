package dev.strategos.core.sim.ai.attack;

import dev.strategos.core.sim.ai.board.PlanRecord;
import org.jspecify.annotations.Nullable;

/**
 * Where an attack plan stands, in the order it goes through them. The code is what a saved plan stores. Which of
 * them the {@link PlanType#ATTACK} plan visits is in {@link AttackManager}'s documentation.
 */
public enum PlanState {
    /** The units are being chosen. */
    FORMING(0),
    /** The units walk to the staging point. */
    STAGING(PlanRecord.STAGING),
    /** The plan is announced to the other players and the warning runs. */
    ANNOUNCED(2),
    /** The units are out toward the target. */
    MARCHING(3),
    /** The units fight at the target. */
    ENGAGED(4),
    /** The units fall back. */
    RETREATING(5),
    /** The plan is over: its record is removed. */
    DONE(6);

    private final int code;

    PlanState(int code) {
        this.code = code;
    }

    /** The number a saved plan stores for its state. */
    public int code() {
        return code;
    }

    /** The state saved as {@code code}, null for a number no state has. */
    public static @Nullable PlanState of(int code) {
        for (PlanState s : values()) {
            if (s.code == code) {
                return s;
            }
        }
        return null;
    }
}
