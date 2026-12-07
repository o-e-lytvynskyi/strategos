package dev.strategos.core.sim.ai.attack;

import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.board.PlanRecord;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * An attack plan as the attack manager reads and writes it: the typed face of the saved {@link PlanRecord}. The record
 * holds numbers (codes, handles); this holds the type and the state.
 *
 * @param since the tick the plan entered its state
 * @param launchStrength the worth times health of its units when it left, in thousandths; 0 before it left
 * @param retreat its type's retreat threshold in thousandths: below that fraction of the enemy's seen strength it
 *     falls back; 0 never
 */
record AttackPlan(
        PlanType type,
        PlanState state,
        int targetX,
        int targetZ,
        int stagingX,
        int stagingZ,
        long since,
        long launchStrength,
        List<Integer> members,
        int retreat) {
    /** The most plans the planner holds at once (and the table's capacity); each type holds at most one. */
    static final int MOST_AT_ONCE = 2;

    /** The plan a saved record holds, null for a record of an unknown type or state. */
    static @Nullable AttackPlan of(PlanRecord r) {
        PlanType type = PlanType.of(r.type());
        PlanState state = PlanState.of(r.state());
        if (type == null || state == null) {
            return null;
        }
        return new AttackPlan(
                type,
                state,
                r.targetX(),
                r.targetZ(),
                r.stagingX(),
                r.stagingZ(),
                r.since(),
                r.launchStrength(),
                r.members(),
                r.retreat());
    }

    /** A threshold as a record stores it: thousandths. */
    static int permille(double threshold) {
        return (int) Math.round(threshold * 1_000);
    }

    PlanRecord record() {
        return new PlanRecord(
                type.id(),
                type.code(),
                state.code(),
                targetX,
                targetZ,
                stagingX,
                stagingZ,
                since,
                launchStrength,
                members,
                retreat);
    }

    /** This plan in {@code next}, which it entered at {@code tick} when that is a change. */
    AttackPlan in(PlanState next, long tick) {
        return next == state
                ? this
                : new AttackPlan(
                        type, next, targetX, targetZ, stagingX, stagingZ, tick, launchStrength, members, retreat);
    }

    AttackPlan staged(int x, int z, List<Integer> units) {
        return new AttackPlan(type, state, targetX, targetZ, x, z, since, launchStrength, units, retreat);
    }

    AttackPlan launched(int x, int z, long strength, List<Integer> units) {
        return new AttackPlan(type, state, x, z, stagingX, stagingZ, since, strength, units, retreat);
    }

    /** This plan holding only {@code units}. */
    AttackPlan holding(List<Integer> units) {
        return new AttackPlan(type, state, targetX, targetZ, stagingX, stagingZ, since, launchStrength, units, retreat);
    }

    /** The plan's units: the handles, as many as a record holds. */
    static List<Integer> members(int[] handles) {
        List<Integer> out = new ArrayList<>(Math.min(handles.length, PlanRecord.MEMBERS));
        for (int i = 0; i < handles.length && i < PlanRecord.MEMBERS; i++) {
            out.add(handles[i]);
        }
        return out;
    }

    /** The worth times health of {@code own}, in thousandths. */
    static long strengthOf(AiView view, List<UnitView> own) {
        double mine = 0;
        for (UnitView u : own) {
            mine += view.worth(u) * view.health(u);
        }
        return Math.round(mine * 1_000);
    }
}
