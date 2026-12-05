package dev.strategos.core.sim.ai.board;

import dev.strategos.core.shared.Hasher;
import java.util.List;

/**
 * One attack plan: its id, type and state (ordinals the attack manager defines), its target and staging point, the
 * tick it entered its state, the strength it launched with and the unit handles it holds (at most {@value #MEMBERS}).
 * {@code retreat} is the plan type's retreat threshold in thousandths: it falls back when its strength drops below
 * that fraction of the enemy's seen near it (0: it never does).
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
        List<Integer> members,
        int retreat) {
    /** The most units a plan holds. */
    public static final int MEMBERS = 300;

    /** The state code of a plan whose units stand at its staging point while its telegraph runs. */
    public static final int STAGING = 1;

    /** A plan with no retreat threshold. */
    public PlanRecord(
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
        this(id, type, state, targetX, targetZ, stagingX, stagingZ, since, launchStrength, members, 0);
    }

    public PlanRecord {
        if (retreat < 0 || retreat > 1_000) {
            throw new IllegalArgumentException("a plan's retreat threshold is 0 to 1000 thousandths, not " + retreat);
        }
        members = List.copyOf(members);
        if (members.size() > MEMBERS) {
            throw new IllegalArgumentException("a plan holds at most " + MEMBERS + " units, not " + members.size());
        }
    }

    /** Whether its units stand at the staging point while its telegraph runs. */
    public boolean staging() {
        return state == STAGING;
    }

    /** Whether the plan has not left home: forming, staging or announced (states 0 to 2 of the attack manager's {@code PlanState}). */
    public boolean atHome() {
        return state <= 2;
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
        return retreat == 0 ? h : Hasher.mix(h, retreat); // folded only when set: a plan with none hashes as it did
    }
}
