package dev.strategos.core.sim.territory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;

/**
 * Territory decay rates ({@code rules/territory.json}, TERR-04; M14 spec §2.8): the share of its points a cut-off
 * building loses a second (in thousandths), how much each garrisoned unit slows that, and the most that slowing takes.
 *
 * <p>These are the rules' defaults: a template that sets {@code Capturable/decayRate} or {@code
 * Capturable/garrisonSlow} replaces the matching value for its own buildings ({@link Decay}).
 */
@CoreApi
public record TerritoryRules(int decayRate, int garrisonSlow, int maxSlow) {
    /** Default decay: 1 % of a building's points a second (M14 spec §1.6 row 10), in thousandths. */
    public static final int DEFAULT_DECAY_RATE = 10;

    /** Default slowing: each garrisoned unit halves it (M14 spec §1.6 row 10), in thousandths. */
    public static final int DEFAULT_GARRISON_SLOW = 500;

    /** The slowing caps at nine tenths of the rate (M14 spec §1.6 row 10), in thousandths. */
    public static final int DEFAULT_MAX_SLOW = 900;

    /** All of it: no slow of any kind, every point a second. The bound of all three fields. */
    public static final int MAX_SLOW = 1_000;

    /** A whole point's worth of points a second, the highest rate there is. */
    public static final int MAX_RATE = 1_000;

    public static final TerritoryRules DEFAULTS =
            new TerritoryRules(DEFAULT_DECAY_RATE, DEFAULT_GARRISON_SLOW, DEFAULT_MAX_SLOW);

    public static final Codec<TerritoryRules> CODEC = RecordCodecBuilder.create(i -> i.group(
                    Codec.intRange(0, MAX_RATE)
                            .optionalFieldOf("decayRate", DEFAULT_DECAY_RATE)
                            .forGetter(TerritoryRules::decayRate),
                    Codec.intRange(0, MAX_SLOW)
                            .optionalFieldOf("garrisonSlow", DEFAULT_GARRISON_SLOW)
                            .forGetter(TerritoryRules::garrisonSlow),
                    Codec.intRange(0, MAX_SLOW)
                            .optionalFieldOf("maxSlow", DEFAULT_MAX_SLOW)
                            .forGetter(TerritoryRules::maxSlow))
            .apply(i, TerritoryRules::new));

    public TerritoryRules {
        check("decayRate", decayRate, MAX_RATE);
        check("garrisonSlow", garrisonSlow, MAX_SLOW);
        check("maxSlow", maxSlow, MAX_SLOW);
    }

    private static void check(String name, int value, int max) {
        if (value < 0 || value > max) {
            throw new IllegalArgumentException(name + " " + value + " outside 0.." + max);
        }
    }

    /** Parses a {@code rules/territory.json} object; throws {@link IllegalArgumentException} on a bad field. */
    public static TerritoryRules fromJson(JsonObject json) {
        for (String key : json.keySet()) {
            switch (key) {
                case "decayRate", "garrisonSlow", "maxSlow" -> {}
                default -> throw new IllegalArgumentException("unknown field '" + key + "'");
            }
        }
        return new TerritoryRules(
                field(json, "decayRate", DEFAULT_DECAY_RATE, MAX_RATE),
                field(json, "garrisonSlow", DEFAULT_GARRISON_SLOW, MAX_SLOW),
                field(json, "maxSlow", DEFAULT_MAX_SLOW, MAX_SLOW));
    }

    private static int field(JsonObject json, String key, int fallback, int max) {
        JsonElement el = json.get(key);
        if (el == null) {
            return fallback;
        }
        if (!(el instanceof JsonPrimitive prim) || !prim.isNumber()) {
            throw new IllegalArgumentException(key + " must be an integer");
        }
        double raw = prim.getAsDouble();
        if (!Double.isFinite(raw) || raw != Math.rint(raw) || raw < 0 || raw > max) {
            throw new IllegalArgumentException(key + " " + el + " outside 0.." + max);
        }
        return (int) raw;
    }

    /** Folds non-default rules into {@code h}; leaves {@code h} untouched when equal to {@link #DEFAULTS}. */
    public long mix(long h) {
        if (equals(DEFAULTS)) {
            return h;
        }
        h = Hasher.mix(h, 0x5445525244454359L);
        h = Hasher.mix(h, decayRate);
        h = Hasher.mix(h, garrisonSlow);
        return Hasher.mix(h, maxSlow);
    }
}
