package dev.strategos.core.sim.victory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;

/**
 * Data-driven durations and counts for non-elimination victory modes ({@code rules/victory.json}, MATCH-10): wonder hold
 * duration, relic hold duration, and relic count on the map.
 */
@CoreApi
public record VictoryRules(int wonderHoldTicks, int relicHoldTicks, int relicCount) {
    /** Default wonder hold duration: 10 minutes (12,000 ticks at 20 TPS). */
    public static final int DEFAULT_WONDER_HOLD_TICKS = 12_000;

    /** Default relic hold duration: 10 minutes (12,000 ticks at 20 TPS, T12). */
    public static final int DEFAULT_RELIC_HOLD_TICKS = 12_000;

    /** Default number of relics placed in a match (T12). */
    public static final int DEFAULT_RELIC_COUNT = 5;

    /** Upper bound on hold durations in ticks (24 hours). */
    public static final int MAX_HOLD_TICKS = 20 * 3600 * 24;

    /** Upper bound on map relic count. */
    public static final int MAX_RELIC_COUNT = 64;

    public static final VictoryRules DEFAULTS =
            new VictoryRules(DEFAULT_WONDER_HOLD_TICKS, DEFAULT_RELIC_HOLD_TICKS, DEFAULT_RELIC_COUNT);

    public static final Codec<VictoryRules> CODEC = RecordCodecBuilder.create(i -> i.group(
                    Codec.intRange(1, MAX_HOLD_TICKS)
                            .optionalFieldOf("wonderHoldTicks", DEFAULT_WONDER_HOLD_TICKS)
                            .forGetter(VictoryRules::wonderHoldTicks),
                    Codec.intRange(1, MAX_HOLD_TICKS)
                            .optionalFieldOf("relicHoldTicks", DEFAULT_RELIC_HOLD_TICKS)
                            .forGetter(VictoryRules::relicHoldTicks),
                    Codec.intRange(1, MAX_RELIC_COUNT)
                            .optionalFieldOf("relicCount", DEFAULT_RELIC_COUNT)
                            .forGetter(VictoryRules::relicCount))
            .apply(i, VictoryRules::new));

    public VictoryRules {
        if (wonderHoldTicks < 1 || wonderHoldTicks > MAX_HOLD_TICKS) {
            throw new IllegalArgumentException("wonderHoldTicks " + wonderHoldTicks + " outside 1.." + MAX_HOLD_TICKS);
        }
        if (relicHoldTicks < 1 || relicHoldTicks > MAX_HOLD_TICKS) {
            throw new IllegalArgumentException("relicHoldTicks " + relicHoldTicks + " outside 1.." + MAX_HOLD_TICKS);
        }
        if (relicCount < 1 || relicCount > MAX_RELIC_COUNT) {
            throw new IllegalArgumentException("relicCount " + relicCount + " outside 1.." + MAX_RELIC_COUNT);
        }
    }

    /** Parses and validates a {@code rules/victory.json} object; throws {@link IllegalArgumentException} on bad fields. */
    public static VictoryRules fromJson(JsonObject json) {
        int wonder = positiveInt(json, "wonderHoldTicks", MAX_HOLD_TICKS);
        int relicHold = positiveInt(json, "relicHoldTicks", MAX_HOLD_TICKS);
        int relics = positiveInt(json, "relicCount", MAX_RELIC_COUNT);
        for (String key : json.keySet()) {
            if (!key.equals("wonderHoldTicks") && !key.equals("relicHoldTicks") && !key.equals("relicCount")) {
                throw new IllegalArgumentException("unknown field '" + key + "'");
            }
        }
        return new VictoryRules(wonder, relicHold, relics);
    }

    private static int positiveInt(JsonObject json, String key, int max) {
        JsonElement el = json.get(key);
        if (el == null) {
            throw new IllegalArgumentException("missing " + key);
        }
        if (!(el instanceof JsonPrimitive prim) || !prim.isNumber()) {
            throw new IllegalArgumentException(key + " must be an integer");
        }
        double raw = prim.getAsDouble();
        if (!Double.isFinite(raw) || raw != Math.rint(raw) || raw < 1 || raw > max) {
            throw new IllegalArgumentException(key + " " + el + " outside 1.." + max);
        }
        return (int) raw;
    }

    /** Folds non-default rules into {@code h}; leaves {@code h} untouched when equal to {@link #DEFAULTS}. */
    public long mix(long h) {
        if (equals(DEFAULTS)) {
            return h;
        }
        h = Hasher.mix(h, 0x5652554C4553L);
        h = Hasher.mix(h, wonderHoldTicks);
        h = Hasher.mix(h, relicHoldTicks);
        h = Hasher.mix(h, relicCount);
        return h;
    }
}
