package dev.strategos.core.sim.trade;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.MarketRules;

/**
 * What a trader's trip earns (ECO-13, M14 T17, spec §1.6 row 11): {@code round(g · d² / 1000)} whole units, {@code d}
 * the straight-line distance on the plane between the two markets' centres in blocks and {@code g} the market data's
 * {@code tradeGain} (the set's first market's, {@link MarketRules#of}), times {@code (1000 + alliedBonus) / 1000} between
 * two allied factions' markets. The footprint centres are whole or half blocks, so the squared distance is worked in
 * integers on doubled coordinates, and the gain rounds once, half up, at the end: no floating point.
 */
public final class Gains {
    /** The least straight-line distance between a trader's two markets, in blocks. */
    public static final int MIN_DISTANCE = 32;

    /** The most a trip may earn, in whole units: the bound that keeps odd data from overflowing the arithmetic. */
    public static final long MAX_GAIN = 1_000_000_000_000L;

    private Gains() {}

    /** Four times the squared distance between the two footprints' centres: the doubled coordinates' squares. */
    public static long distanceSquared4(Footprint a, Footprint b) {
        long dx = (2L * a.anchorX() + a.spanX()) - (2L * b.anchorX() + b.spanX());
        long dz = (2L * a.anchorZ() + a.spanZ()) - (2L * b.anchorZ() + b.spanZ());
        return dx * dx + dz * dz;
    }

    /** Whether the two footprints' centres are at least {@link #MIN_DISTANCE} blocks apart. */
    public static boolean farEnough(Footprint a, Footprint b) {
        return distanceSquared4(a, b) >= 4L * MIN_DISTANCE * MIN_DISTANCE;
    }

    /**
     * One trip's gain in whole units between markets at {@code a} and {@code b}, {@code allied} when their owners are
     * two allied factions; 0 for data with no {@code tradeGain}.
     */
    public static long gain(MarketRules rules, Footprint a, Footprint b, boolean allied) {
        long bonus = allied ? rules.alliedBonus() : 0;
        long denominator =
                4_000_000L; // 4 for the doubled coordinates, 1,000 for g's thousandths, 1,000 for the bonus's
        try {
            long numerator = Math.multiplyExact(
                    Math.multiplyExact((long) rules.tradeGain(), distanceSquared4(a, b)), 1_000 + bonus);
            return Math.min(MAX_GAIN, Math.addExact(Math.multiplyExact(2, numerator), denominator) / (2 * denominator));
        } catch (ArithmeticException overflow) {
            return MAX_GAIN;
        }
    }
}
