package dev.strategos.core.diag;

import dev.strategos.core.port.Clock;

/**
 * PERF-16's times of the territory, garrison and capture systems: what the territory system's {@code run} costs the
 * tick thread, how long of that it waits to join a recompute's job, and the garrison and capture systems' runs, and
 * PERF-17's of the formation system, the ability system and the wild animals' thinking (fauna), read from the core's
 * clock for the soaks' reports, and PERF-18's of the splash resolution, the naval grid's builds and updates, and trade's
 * per-tick work. Measured only: never saved, hashed or read by the simulation.
 */
public final class SystemTimes {
    private Clock clock = () -> 0L;
    private long territoryNanos;
    private long joinNanos;
    private long garrisonNanos;
    private long captureNanos;
    private long formationNanos;
    private long abilityNanos;
    private long faunaNanos;
    private long visionNanos;
    private long decayNanos; // TERR-04: kept apart from the territory system's own run
    private long splashNanos; // PERF-18
    private long navalNanos;
    private long tradeNanos;

    /**
     * The nanoseconds so far: the territory system's whole run, its job joins, the garrison and capture systems, the
     * formation system, the ability system (cooldowns, buffs and autocast), the wild animals' thinking, the vision
     * system (PERF-15), the territory decay (TERR-04), and PERF-18's splash, naval grid and trade times.
     */
    public record Stats(
            long territoryNanos,
            long joinNanos,
            long garrisonNanos,
            long captureNanos,
            long formationNanos,
            long abilityNanos,
            long faunaNanos,
            long visionNanos,
            long decayNanos,
            long splashNanos,
            long navalNanos,
            long tradeNanos) {
        public Stats(
                long territoryNanos,
                long joinNanos,
                long garrisonNanos,
                long captureNanos,
                long formationNanos,
                long abilityNanos,
                long faunaNanos,
                long visionNanos,
                long decayNanos) {
            this(
                    territoryNanos,
                    joinNanos,
                    garrisonNanos,
                    captureNanos,
                    formationNanos,
                    abilityNanos,
                    faunaNanos,
                    visionNanos,
                    decayNanos,
                    0,
                    0,
                    0);
        }

        public Stats(
                long territoryNanos,
                long joinNanos,
                long garrisonNanos,
                long captureNanos,
                long formationNanos,
                long abilityNanos,
                long faunaNanos,
                long visionNanos) {
            this(
                    territoryNanos,
                    joinNanos,
                    garrisonNanos,
                    captureNanos,
                    formationNanos,
                    abilityNanos,
                    faunaNanos,
                    visionNanos,
                    0);
        }

        public Stats(
                long territoryNanos,
                long joinNanos,
                long garrisonNanos,
                long captureNanos,
                long formationNanos,
                long abilityNanos,
                long faunaNanos) {
            this(territoryNanos, joinNanos, garrisonNanos, captureNanos, formationNanos, abilityNanos, faunaNanos, 0);
        }
    }

    /** The clock the times are read from; until it is set they read 0. */
    public void clock(Clock clock) {
        this.clock = clock;
    }

    public long start() {
        return clock.nanoTime();
    }

    /** The territory system, run from {@code start}. */
    public void territory(long start) {
        territoryNanos += clock.nanoTime() - start;
    }

    /** A recompute's job joined, waited on from {@code start}. */
    public void joined(long start) {
        joinNanos += clock.nanoTime() - start;
    }

    /** The garrison system, run from {@code start}. */
    public void garrison(long start) {
        garrisonNanos += clock.nanoTime() - start;
    }

    /** The capture system, run from {@code start}. */
    public void capture(long start) {
        captureNanos += clock.nanoTime() - start;
    }

    /** The formation system, run from {@code start}. */
    public void formation(long start) {
        formationNanos += clock.nanoTime() - start;
    }

    /** The ability system, run from {@code start}. */
    public void ability(long start) {
        abilityNanos += clock.nanoTime() - start;
    }

    /** One wild animal's turn to think, from {@code start}. */
    public void fauna(long start) {
        faunaNanos += clock.nanoTime() - start;
    }

    /** The vision system, run from {@code start} (PERF-15). */
    public void vision(long start) {
        visionNanos += clock.nanoTime() - start;
    }

    /** The territory decay, run from {@code start} (TERR-04). */
    public void decay(long start) {
        decayNanos += clock.nanoTime() - start;
    }

    /** The splash of a shot resolved, from {@code start} (PERF-18). */
    public void splash(long start) {
        splashNanos += clock.nanoTime() - start;
    }

    /** The naval grid built or updated, from {@code start} (PERF-18). */
    public void naval(long start) {
        navalNanos += clock.nanoTime() - start;
    }

    /** Trade's work for a tick (a trader's turn or the market's healing), from {@code start} (PERF-18). */
    public void trade(long start) {
        tradeNanos += clock.nanoTime() - start;
    }

    public Stats stats() {
        return new Stats(
                territoryNanos,
                joinNanos,
                garrisonNanos,
                captureNanos,
                formationNanos,
                abilityNanos,
                faunaNanos,
                visionNanos,
                decayNanos,
                splashNanos,
                navalNanos,
                tradeNanos);
    }
}
