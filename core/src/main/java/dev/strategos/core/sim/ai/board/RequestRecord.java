package dev.strategos.core.sim.ai.board;

import dev.strategos.core.shared.Hasher;

/**
 * One request waiting at the treasury: who asked, its category and priority, the template or technology id wanted
 * (at most {@value #ITEM} characters), its base, the tick it was first asked, what is reserved for it and the tick it
 * was last asked.
 */
public record RequestRecord(
        int requester, int category, int priority, String item, int base, long since, long reserved, long lastAsked) {
    /** The longest item id. */
    public static final int ITEM = 64;

    public RequestRecord {
        if (item.length() > ITEM) {
            throw new IllegalArgumentException(
                    "a request's item is at most " + ITEM + " characters, not " + item.length());
        }
    }

    long mix(long h) {
        h = Hasher.mix(h, requester);
        h = Hasher.mix(h, category);
        h = Hasher.mix(h, priority);
        h = Hasher.mix(h, item.hashCode());
        h = Hasher.mix(h, base);
        h = Hasher.mix(h, since);
        h = Hasher.mix(h, reserved);
        return Hasher.mix(h, lastAsked);
    }
}
