package dev.strategos.core.sim.ai.board;

import dev.strategos.core.shared.Hasher;
import java.util.List;

/** One defence army: its id, the threat it answers (a point and a strength) and its unit handles (at most {@value #MEMBERS}). */
public record ArmyRecord(int id, int threatX, int threatZ, long threat, List<Integer> members) {
    /** The most units an army holds. */
    public static final int MEMBERS = 300;

    public ArmyRecord {
        members = List.copyOf(members);
        if (members.size() > MEMBERS) {
            throw new IllegalArgumentException("an army holds at most " + MEMBERS + " units, not " + members.size());
        }
    }

    long mix(long h) {
        h = Hasher.mix(h, id);
        h = Hasher.mix(h, threatX);
        h = Hasher.mix(h, threatZ);
        h = Hasher.mix(h, threat);
        h = Hasher.mix(h, members.size());
        for (int m : members) {
            h = Hasher.mix(h, m);
        }
        return h;
    }
}
