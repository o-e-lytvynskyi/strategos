package dev.strategos.core.diag;

import dev.strategos.core.port.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * M11 T3's cost of the computer players' thinking: each think's nanoseconds and work units, and each module's within
 * it, read from the core's clock and kept for the last {@link #WINDOW} thinks. Measured only: never saved, hashed or
 * read by a decision (the AI's modules never see it; {@code AiSystem} drives it around them). Until a clock is set the
 * times read 0 and the units still count.
 */
public final class AiTimers {
    /** The thinks kept: more than a 45-minute match's factions think at a 10-tick period. */
    public static final int WINDOW = 16_384;

    /** How many of the most expensive thinks a summary lists. */
    public static final int WORST = 5;

    /** One module's run within a think. */
    public record ModuleRun(String module, long nanos, int units) {}

    /** One think: when, whose, what it cost, and its modules in run order. */
    public record Think(long tick, int faction, long nanos, int units, List<ModuleRun> modules) {}

    /** The median, the 95th percentile and the largest of a series. */
    public record Dist(long p50, long p95, long max) {
        static final Dist NONE = new Dist(0, 0, 0);

        static Dist of(long[] values) {
            if (values.length == 0) {
                return NONE;
            }
            RingHistogram h = new RingHistogram(values.length);
            for (long v : values) {
                h.record(v);
            }
            return new Dist(h.percentile(0.5), h.percentile(0.95), h.max());
        }
    }

    /** One module over the thinks that ran it: its times, and its units in all and at most in one run. */
    public record Module(String name, long thinks, long sumNanos, Dist nanos, long sumUnits, int maxUnits) {}

    /** A summary of thinks: the totals, the modules in run order, the {@link #WORST} by time, and the thinks summed. */
    public record Stats(
            long thinks, Dist nanos, Dist units, List<Module> modules, List<Think> worst, List<Think> recent) {
        public static final Stats EMPTY = new Stats(0, Dist.NONE, Dist.NONE, List.of(), List.of(), List.of());
    }

    private final Think[] ring;
    private int count;
    private int next;
    private Clock clock = () -> 0L;
    private long tick;
    private int faction;
    private long thinkStart;
    private String module = "";
    private long moduleStart;
    private List<ModuleRun> runs = new ArrayList<>();

    public AiTimers() {
        this(WINDOW);
    }

    public AiTimers(int window) {
        if (window < 1) {
            throw new IllegalArgumentException("window " + window + " must be at least 1");
        }
        ring = new Think[window];
    }

    /** The clock the times are read from; until it is set they read 0. */
    public void clock(Clock clock) {
        this.clock = clock;
    }

    /** Faction {@code faction}'s think at {@code tick} begins. */
    public void beginThink(long tick, int faction) {
        this.tick = tick;
        this.faction = faction;
        this.runs = new ArrayList<>();
        this.thinkStart = clock.nanoTime();
    }

    /** The module {@code name} begins. */
    public void beginModule(String name) {
        module = name;
        moduleStart = clock.nanoTime();
    }

    /** The module that began ends, having spent {@code units}. */
    public void endModule(int units) {
        runs.add(new ModuleRun(module, clock.nanoTime() - moduleStart, units));
    }

    /** The think ends, having spent {@code units} in all. */
    public void endThink(int units) {
        ring[next] = new Think(tick, faction, clock.nanoTime() - thinkStart, units, List.copyOf(runs));
        next = next + 1 == ring.length ? 0 : next + 1;
        if (count < ring.length) {
            count++;
        }
    }

    /** The summary of the thinks in the window (the last {@code window}, oldest first in {@code recent}). */
    public Stats stats() {
        List<Think> thinks = new ArrayList<>(count);
        int first = count < ring.length ? 0 : next;
        for (int i = 0; i < count; i++) {
            thinks.add(ring[(first + i) % ring.length]);
        }
        return summarise(thinks);
    }

    /** The summary of {@code thinks}, e.g. pooled from several matches. */
    public static Stats summarise(Collection<Think> thinks) {
        if (thinks.isEmpty()) {
            return Stats.EMPTY;
        }
        long[] nanos = thinks.stream().mapToLong(Think::nanos).toArray();
        long[] units = thinks.stream().mapToLong(Think::units).toArray();
        Map<String, List<ModuleRun>> byModule = new LinkedHashMap<>();
        for (Think t : thinks) {
            for (ModuleRun r : t.modules()) {
                byModule.computeIfAbsent(r.module(), k -> new ArrayList<>()).add(r);
            }
        }
        List<Module> modules = new ArrayList<>();
        byModule.forEach((name, runs) -> {
            long sumNanos = 0;
            long sumUnits = 0;
            int maxUnits = 0;
            for (ModuleRun r : runs) {
                sumNanos += r.nanos();
                sumUnits += r.units();
                maxUnits = Math.max(maxUnits, r.units());
            }
            modules.add(new Module(
                    name,
                    runs.size(),
                    sumNanos,
                    Dist.of(runs.stream().mapToLong(ModuleRun::nanos).toArray()),
                    sumUnits,
                    maxUnits));
        });
        List<Think> worst = thinks.stream()
                .sorted(Comparator.comparingLong(Think::nanos)
                        .reversed()
                        .thenComparingLong(Think::tick)
                        .thenComparingInt(Think::faction))
                .limit(WORST)
                .toList();
        return new Stats(
                thinks.size(), Dist.of(nanos), Dist.of(units), List.copyOf(modules), worst, List.copyOf(thinks));
    }
}
