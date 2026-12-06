package dev.strategos.core.sim.ai.board;

import dev.strategos.core.shared.Hasher;

/** One worker's owner (M11 T9): the unit's handle and the id of the base it works for. */
public record WorkerRecord(int unit, int base) {
    long mix(long h) {
        h = Hasher.mix(h, unit);
        return Hasher.mix(h, base);
    }
}
