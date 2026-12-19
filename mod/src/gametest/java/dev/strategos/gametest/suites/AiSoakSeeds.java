package dev.strategos.gametest.suites;

import dev.strategos.core.sim.ai.Levels;

/** The complete QA-12 seed range, or a bounded deterministic CI shard of that same range. */
public record AiSoakSeeds(int first, int count) {
    public static final int TOTAL = 20;

    public AiSoakSeeds {
        if (first < 1 || count < 1 || (long) first + count > TOTAL + 1L) {
            throw new IllegalArgumentException("AI soak range must stay inside seeds 1..20");
        }
    }

    /** Each shard uses the global position in the same five-level rotation as the full soak. */
    public String levelAt(int index) {
        var levels = Levels.names();
        return levels.get((int) ((seedAt(index) - 1) % levels.size()));
    }

    public long seedAt(int index) {
        if (index < 0 || index >= count) throw new IndexOutOfBoundsException(index);
        return first + (long) index;
    }
}
