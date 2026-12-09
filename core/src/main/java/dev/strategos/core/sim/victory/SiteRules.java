package dev.strategos.core.sim.victory;

import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;

/**
 * How sacred sites are taken and what they pay (MATCH-15, M14 T13), the {@code sites} object of {@code
 * rules/victory.json}. A faction's units within {@code radius} blocks of a site, with no unit of another side among
 * them, add {@code capturePerSecond} points a second to its claim; at {@code maxPoints} the site is its. With nobody
 * near, a claim loses {@code decayPerSecond} points a second. An owner is paid {@code income} units of iron every
 * {@code incomeTicks} ticks.
 *
 * <p>Provenance: the design values of the milestone spec §1.6 row 9 (the radius of 6 blocks, 1 iron per 2 s) and
 * M14's own tuning for the rest (a lone squad takes a neutral site in 20 s, a claim fades in twice that) after the
 * shape of AoE IV's sacred sites, whose own numbers are not used (clean-room, ADR-0005).
 */
@CoreApi
public record SiteRules(
        int radius, int capturePerSecond, int maxPoints, int decayPerSecond, int incomeTicks, int income) {
    /** Radius in blocks: no site counts the units farther away than this (spec §1.6 row 9). */
    public static final int DEFAULT_RADIUS = 6;

    /** Points a second a side with units near the site adds. */
    public static final int DEFAULT_CAPTURE_PER_SECOND = 2;

    /** Points that take a site: 20 s of an uncontested squad at the default rate. */
    public static final int DEFAULT_MAX_POINTS = 40;

    /** Points a second a claim loses with nobody near. */
    public static final int DEFAULT_DECAY_PER_SECOND = 1;

    /** Ticks between two payments: 2 s at 20 TPS (spec §1.6 row 9). */
    public static final int DEFAULT_INCOME_TICKS = 40;

    /** Whole units of iron each payment gives (spec §1.6 row 9: 1 iron). */
    public static final int DEFAULT_INCOME = 1;

    public static final int MAX_RADIUS = 64;
    public static final int MAX_POINTS = 100_000;
    public static final int MAX_INCOME = 1_000;
    public static final int MAX_INCOME_TICKS = 20 * 3600;

    public static final SiteRules DEFAULTS = new SiteRules(
            DEFAULT_RADIUS,
            DEFAULT_CAPTURE_PER_SECOND,
            DEFAULT_MAX_POINTS,
            DEFAULT_DECAY_PER_SECOND,
            DEFAULT_INCOME_TICKS,
            DEFAULT_INCOME);

    public static final Codec<SiteRules> CODEC = RecordCodecBuilder.create(i -> i.group(
                    Codec.intRange(1, MAX_RADIUS)
                            .optionalFieldOf("radius", DEFAULT_RADIUS)
                            .forGetter(SiteRules::radius),
                    Codec.intRange(1, MAX_POINTS)
                            .optionalFieldOf("capturePerSecond", DEFAULT_CAPTURE_PER_SECOND)
                            .forGetter(SiteRules::capturePerSecond),
                    Codec.intRange(1, MAX_POINTS)
                            .optionalFieldOf("maxPoints", DEFAULT_MAX_POINTS)
                            .forGetter(SiteRules::maxPoints),
                    Codec.intRange(0, MAX_POINTS)
                            .optionalFieldOf("decayPerSecond", DEFAULT_DECAY_PER_SECOND)
                            .forGetter(SiteRules::decayPerSecond),
                    Codec.intRange(1, MAX_INCOME_TICKS)
                            .optionalFieldOf("incomeTicks", DEFAULT_INCOME_TICKS)
                            .forGetter(SiteRules::incomeTicks),
                    Codec.intRange(0, MAX_INCOME)
                            .optionalFieldOf("income", DEFAULT_INCOME)
                            .forGetter(SiteRules::income))
            .apply(i, SiteRules::new));

    public SiteRules {
        check("radius", radius, 1, MAX_RADIUS);
        check("capturePerSecond", capturePerSecond, 1, MAX_POINTS);
        check("maxPoints", maxPoints, 1, MAX_POINTS);
        check("decayPerSecond", decayPerSecond, 0, MAX_POINTS);
        check("incomeTicks", incomeTicks, 1, MAX_INCOME_TICKS);
        check("income", income, 0, MAX_INCOME);
    }

    private static void check(String name, int value, int min, int max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(name + " " + value + " outside " + min + ".." + max);
        }
    }

    /** Parses a {@code sites} object of {@code rules/victory.json}; a missing field takes its default. */
    public static SiteRules fromJson(JsonObject json) {
        for (String key : json.keySet()) {
            switch (key) {
                case "radius", "capturePerSecond", "maxPoints", "decayPerSecond", "incomeTicks", "income" -> {}
                default -> throw new IllegalArgumentException("unknown field 'sites." + key + "'");
            }
        }
        return new SiteRules(
                field(json, "radius", DEFAULT_RADIUS),
                field(json, "capturePerSecond", DEFAULT_CAPTURE_PER_SECOND),
                field(json, "maxPoints", DEFAULT_MAX_POINTS),
                field(json, "decayPerSecond", DEFAULT_DECAY_PER_SECOND),
                field(json, "incomeTicks", DEFAULT_INCOME_TICKS),
                field(json, "income", DEFAULT_INCOME));
    }

    private static int field(JsonObject json, String key, int fallback) {
        var el = json.get(key);
        if (el == null) {
            return fallback;
        }
        if (!(el instanceof com.google.gson.JsonPrimitive prim) || !prim.isNumber()) {
            throw new IllegalArgumentException("sites." + key + " must be an integer");
        }
        double raw = prim.getAsDouble();
        if (!Double.isFinite(raw) || raw != Math.rint(raw) || Math.abs(raw) > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("sites." + key + " " + el + " is no integer");
        }
        return (int) raw;
    }

    /** Folds the rules into {@code h}. */
    long mix(long h) {
        h = Hasher.mix(h, radius);
        h = Hasher.mix(h, capturePerSecond);
        h = Hasher.mix(h, maxPoints);
        h = Hasher.mix(h, decayPerSecond);
        h = Hasher.mix(h, incomeTicks);
        return Hasher.mix(h, income);
    }
}
