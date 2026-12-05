package dev.strategos.core.testkit;

import dev.strategos.core.diag.AiTimers;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * PERF-11's gate (M11 §2.10): the computers' cost over a sampled window. The AI phase's p50, p95, p99 and largest a
 * tick, the largest slice (a think runs over its level's slices, one tick each, M11 §2.4; a think without slices is
 * one) and the work units a slice spends; the bounds are the AI phase's p95 at 1 ms and a slice at 5 ms, both scaled by the
 * CI factor like the other budgets.
 */
public final class AiGate {
    /** The AI phase's p95 bound, in nanoseconds. */
    public static final long PHASE_P95_LIMIT = 1_000_000;

    /** The longest slice, in nanoseconds. */
    public static final long SLICE_LIMIT = 5_000_000;

    private AiGate() {}

    /** The window's figures; zeros for a series with no sample. */
    public record Report(
            int ticks,
            long phaseP50,
            long phaseP95,
            long phaseP99,
            long phaseMax,
            int thinks,
            long sliceP50,
            long sliceP95,
            long sliceMax,
            long unitsP50,
            long unitsP95,
            long unitsMax) {}

    /** The thinks that began at {@code fromTick} or later. */
    public static List<AiTimers.Think> window(Collection<AiTimers.Think> thinks, long fromTick) {
        List<AiTimers.Think> out = new ArrayList<>();
        for (AiTimers.Think t : thinks) {
            if (t.tick() >= fromTick) {
                out.add(t);
            }
        }
        return out;
    }

    /** {@code phaseNanos}: the AI phase each sampled tick; {@code thinks}: those of the same window. */
    public static Report measure(long[] phaseNanos, Collection<AiTimers.Think> thinks) {
        long[] nanos = thinks.stream().mapToLong(AiTimers.Think::nanos).toArray();
        long[] units = thinks.stream().mapToLong(AiTimers.Think::units).toArray();
        boolean ticks = phaseNanos.length > 0;
        boolean any = nanos.length > 0;
        return new Report(
                phaseNanos.length,
                ticks ? Percentiles.percentile(phaseNanos, 0.50) : 0,
                ticks ? Percentiles.percentile(phaseNanos, 0.95) : 0,
                ticks ? Percentiles.percentile(phaseNanos, 0.99) : 0,
                ticks ? java.util.Arrays.stream(phaseNanos).max().getAsLong() : 0,
                nanos.length,
                any ? Percentiles.percentile(nanos, 0.50) : 0,
                any ? Percentiles.percentile(nanos, 0.95) : 0,
                any ? java.util.Arrays.stream(nanos).max().getAsLong() : 0,
                any ? Percentiles.percentile(units, 0.50) : 0,
                any ? Percentiles.percentile(units, 0.95) : 0,
                any ? java.util.Arrays.stream(units).max().getAsLong() : 0);
    }

    /** One message per broken bound, scaled by {@code ciFactor}; a window without a think is broken too. */
    public static List<String> violations(Report r, double ciFactor) {
        List<String> out = new ArrayList<>(2);
        long phaseLimit = Math.round(PHASE_P95_LIMIT * ciFactor);
        long sliceLimit = Math.round(SLICE_LIMIT * ciFactor);
        if (r.phaseP95() > phaseLimit) {
            out.add("AI phase: p95 " + r.phaseP95() + " ns above the limit " + phaseLimit);
        }
        if (r.thinks() == 0) {
            out.add("AI slice: no think was measured in the window");
        } else if (r.sliceMax() > sliceLimit) {
            out.add("AI slice: max " + r.sliceMax() + " ns above the limit " + sliceLimit);
        }
        return out;
    }
}
