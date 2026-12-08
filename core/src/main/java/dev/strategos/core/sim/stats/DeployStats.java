package dev.strategos.core.sim.stats;

import dev.strategos.core.content.CorePaths;

/** The deploy and minimum-range stats of siege units (CMB-15), read through the {@link StatService} that owns them. */
public final class DeployStats {
    private final StatService stats;
    private int minRange = -1;
    private int packTicks = -1;
    private int unpackTicks = -1;

    DeployStats(StatService stats) {
        this.stats = stats;
    }

    /** Looks the value paths up again, after the stat service has built from a template set. */
    void bind() {
        minRange = stats.path(CorePaths.RANGED_MIN_RANGE);
        packTicks = stats.path(CorePaths.DEPLOY_PACK_TICKS);
        unpackTicks = stats.path(CorePaths.DEPLOY_UNPACK_TICKS);
    }

    /** Minimum ranged distance in blocks; 0 when unset. */
    public double minRange(int index) {
        return read(index, minRange);
    }

    /** Whether unit {@code index}'s template declares a {@code Deploy} component (pack/unpack ticks). */
    public boolean has(int index) {
        return (packTicks >= 0 && !Double.isNaN(stats.read(index, packTicks)))
                || (unpackTicks >= 0 && !Double.isNaN(stats.read(index, unpackTicks)));
    }

    /** Ticks required to pack before moving; 0 when unset. */
    public int packTicks(int index) {
        return (int) Math.max(0, Math.round(read(index, packTicks)));
    }

    /** Ticks required to unpack before firing; 0 when unset. */
    public int unpackTicks(int index) {
        return (int) Math.max(0, Math.round(read(index, unpackTicks)));
    }

    private double read(int index, int path) {
        if (path < 0) return 0;
        double value = stats.read(index, path);
        return Double.isNaN(value) ? 0 : value;
    }
}
