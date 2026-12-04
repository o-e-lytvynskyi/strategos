package dev.strategos.core.sim.ai.board;

import dev.strategos.core.shared.Hasher;

/** One base the planner holds: its id, its civic centre's building handle, its anchor and the tick it was founded. */
public record BaseRecord(int id, int centre, int anchorX, int anchorZ, long founded) {
    long mix(long h) {
        h = Hasher.mix(h, id);
        h = Hasher.mix(h, centre);
        h = Hasher.mix(h, anchorX);
        h = Hasher.mix(h, anchorZ);
        return Hasher.mix(h, founded);
    }
}
