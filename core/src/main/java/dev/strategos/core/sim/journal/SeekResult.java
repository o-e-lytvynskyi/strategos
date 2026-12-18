package dev.strategos.core.sim.journal;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchSnapshot;

/** The restored replay state and the checkpoint verification for the traversed portion. */
@CoreApi
public record SeekResult(
        MatchCore core,
        MatchSnapshot snapshot,
        long tick,
        long stateHash,
        int segmentIndex,
        int stepsReplayed,
        boolean checkpointsMatched,
        long firstDivergentCheckpoint,
        long expectedHash,
        long actualHash) {}
