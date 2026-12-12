package dev.strategos.core.sim.vision;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.MatchState;

/**
 * When allies share sight (MATCH-11, spec §2.11). In a match with the shared-vision option {@code start} (the default)
 * allies always do; with {@code technology} a pair does once either side has researched {@link #CARTOGRAPHY} (one
 * researcher shares both ways, as a team's cartography does in the genre).
 */
@CoreApi
public final class SharedSight {
    /** The technology a {@code technology} match waits for, researched at the market. */
    public static final TechId CARTOGRAPHY = new TechId("strategos:cartography");

    private SharedSight() {}

    /** The factions that have researched {@link #CARTOGRAPHY}, as a bit set; all of them when sight needs no tech. */
    public static int researchers(MatchState state, int factions) {
        if (!state.config().rules().play().techVision()) {
            return -1;
        }
        int mask = 0;
        var progress = state.progress();
        for (int f = 0; f < factions; f++) {
            if (progress.researched(f, CARTOGRAPHY)) {
                mask |= 1 << f;
            }
        }
        return mask;
    }

    /** Whether allied factions {@code a} and {@code b} share sight now. */
    public static boolean shares(MatchState state, int a, int b) {
        if (!state.config().rules().play().techVision()) {
            return true;
        }
        var progress = state.progress();
        return progress.researched(a, CARTOGRAPHY) || progress.researched(b, CARTOGRAPHY);
    }

    /** As {@link #shares(MatchState, int, int)}, for a reader that holds only the queries (the replication layer). */
    public static boolean shares(MatchQueries queries, int a, int b) {
        if (!queries.config().rules().play().techVision()) {
            return true;
        }
        return queries.researched(new FactionSlot(a)).contains(CARTOGRAPHY)
                || queries.researched(new FactionSlot(b)).contains(CARTOGRAPHY);
    }
}
