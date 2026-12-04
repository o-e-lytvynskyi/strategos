package dev.strategos.core.sim.ai.board;

import dev.strategos.core.shared.Hasher;
import java.util.List;

/**
 * One attack plan: its id, type and state (ordinals the attack manager defines), its target and staging point, the
 * tick it entered its state, the strength it launched with and the unit handles it holds (at most {@value #MEMBERS}).
 */
public record PlanRecord(
        int id,
        int type,
        int state,
        int targetX,
        int targetZ,
        int stagingX,
        int stagingZ,
        long since,
        long launchStrength,
        List<Integer> members) {
    /** The most units a plan holds. */
    public static final int MEMBERS = 300;

    public PlanRecord {
        members = List.copyOf(members);
        if (members.size() > MEMBERS) {
            throw new IllegalArgumentException("a plan holds at most " + MEMBERS + " units, not " + members.size());
        }
    }

    long mix(long h) {
        h = Hasher.mix(h, id);
        h = Hasher.mix(h, type);
        h = Hasher.mix(h, state);
        h = Hasher.mix(h, targetX);
        h = Hasher.mix(h, targetZ);
        h = Hasher.mix(h, stagingX);
        h = Hasher.mix(h, stagingZ);
        h = Hasher.mix(h, since);
        h = Hasher.mix(h, launchStrength);
        h = Hasher.mix(h, members.size());
        for (int m : members) {
            h = Hasher.mix(h, m);
        }
        return h;
    }
}
