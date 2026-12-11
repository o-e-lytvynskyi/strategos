package dev.strategos.core.sim.unitai;

import dev.strategos.core.sim.DeployPhase;
import dev.strategos.core.sim.DeployView;
import dev.strategos.core.sim.MatchState;

/** The arm of a deploy unit as the unit AI's states put it (CMB-15), for views and for the change event. */
public final class DeployPose {
    private DeployPose() {}

    /** The phase of a deploy unit in the leaf state {@code code}: the arm is up while it fires (ATTACKING). */
    static DeployPhase phaseOf(int code) {
        if (code == UnitAi.UNPACKING.code()) {
            return DeployPhase.UNPACKING;
        }
        if (code == UnitAi.PACKING.code()) {
            return DeployPhase.PACKING;
        }
        return code == UnitAi.UNPACKED.code() || code == UnitAi.ATTACKING.code()
                ? DeployPhase.UNPACKED
                : DeployPhase.PACKED;
    }

    /** The arm of unit index {@code i} now: {@link DeployView#NONE} for a unit with no {@code Deploy}. */
    public static DeployView of(MatchState s, int i) {
        if (!CatapultRules.hasDeploy(s, i)) {
            return DeployView.NONE;
        }
        DeployPhase phase = phaseOf(s.ai().code(i));
        return switch (phase) {
            case UNPACKING -> moving(s, i, s.stats().deploy().unpackTicks(i), true);
            case PACKING -> moving(s, i, s.stats().deploy().packTicks(i), false);
            case UNPACKED -> new DeployView(phase, 1000, 0);
            default -> new DeployView(phase, 0, 0);
        };
    }

    /** An arm part-way: the state's data word is the tick the move ends; {@code ticks} is its whole length. */
    private static DeployView moving(MatchState s, int i, int ticks, boolean rising) {
        int left = Math.max(0, Math.min(ticks, s.ai().data0(i) - (int) s.tick()));
        int done = ticks <= 0 ? 1000 : (ticks - left) * 1000 / ticks;
        return new DeployView(rising ? DeployPhase.UNPACKING : DeployPhase.PACKING, rising ? done : 1000 - done, ticks);
    }
}
