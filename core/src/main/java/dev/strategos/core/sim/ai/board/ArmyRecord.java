package dev.strategos.core.sim.ai.board;

import dev.strategos.core.shared.Hasher;
import java.util.List;

/**
 * One defence army: its id, the threat it answers (a point and a strength in thousandths), its unit handles (at most
 * {@value #MEMBERS}), the tick it was raised ({@code since}), the tick its threat was last matched ({@code seen}) and the
 * handles of the threat's units as last seen ({@code foes}, what a counter-attack weighs once the threat is gone).
 */
public record ArmyRecord(
        int id,
        int threatX,
        int threatZ,
        long threat,
        List<Integer> members,
        long since,
        long seen,
        List<Integer> foes) {
    /** The most units an army holds. */
    public static final int MEMBERS = 300;

    /** An army with no age: raised and seen at tick 0, with no foes remembered. */
    public ArmyRecord(int id, int threatX, int threatZ, long threat, List<Integer> members) {
        this(id, threatX, threatZ, threat, members, 0, 0, List.of());
    }

    public ArmyRecord {
        members = List.copyOf(members);
        foes = List.copyOf(foes);
        if (members.size() > MEMBERS) {
            throw new IllegalArgumentException("an army holds at most " + MEMBERS + " units, not " + members.size());
        }
        if (foes.size() > MEMBERS) {
            throw new IllegalArgumentException("an army remembers at most " + MEMBERS + " foes, not " + foes.size());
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
        if (since != 0 || seen != 0 || !foes.isEmpty()) { // folded only when set: an army without them hashes as it did
            h = Hasher.mix(h, since);
            h = Hasher.mix(h, seen);
            h = Hasher.mix(h, foes.size());
            for (int f : foes) {
                h = Hasher.mix(h, f);
            }
        }
        return h;
    }
}
