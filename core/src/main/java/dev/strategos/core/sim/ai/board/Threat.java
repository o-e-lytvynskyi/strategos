package dev.strategos.core.sim.ai.board;

import java.util.List;

/**
 * A cluster of seen enemy units at a base's door or in an ally's land (M11 AI-13, the defence's {@code ThreatJob}).
 *
 * @param x the members' centroid, rounded
 * @param z the members' centroid, rounded
 * @param strength the worth times health of the members, in thousandths
 * @param soldiers how many of the members fight (a role other than none)
 * @param members the members' handles, ascending
 * @param ally whether the threat stands in an ally's land and not in ours (or at our buildings)
 */
public record Threat(int x, int z, long strength, int soldiers, List<Integer> members, boolean ally) {
    public Threat {
        members = List.copyOf(members);
    }
}
