package dev.strategos.core.sim.ai.board;

import dev.strategos.core.shared.Hasher;

/** Where one long search stands between thinks: its kind, its cursor, the tick it began and its last result. */
public record JobCursor(int kind, long cursor, long since, long result) {
    long mix(long h) {
        h = Hasher.mix(h, kind);
        h = Hasher.mix(h, cursor);
        h = Hasher.mix(h, since);
        return Hasher.mix(h, result);
    }
}
