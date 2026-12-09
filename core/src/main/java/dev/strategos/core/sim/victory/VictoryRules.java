package dev.strategos.core.sim.victory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import java.util.Objects;

/**
 * Data-driven durations and counts for non-elimination victory modes ({@code rules/victory.json}, MATCH-10): wonder hold
 * duration, relic hold duration, relic count on the map and the sacred sites' hold, count and rules ({@link SiteRules}).
 */
@CoreApi
public record VictoryRules(
        int wonderHoldTicks, int relicHoldTicks, int relicCount, int siteHoldTicks, int siteCount, SiteRules sites) {
    /** Default wonder hold duration: 10 minutes (12,000 ticks at 20 TPS). */
    public static final int DEFAULT_WONDER_HOLD_TICKS = 12_000;

    /** Default relic hold duration: 10 minutes (12,000 ticks at 20 TPS, T12). */
    public static final int DEFAULT_RELIC_HOLD_TICKS = 12_000;

    /** Default number of relics placed in a match (T12). */
    public static final int DEFAULT_RELIC_COUNT = 5;

    /** Default sacred-site hold duration: 5 minutes (6,000 ticks at 20 TPS; spec §1.6 row 9, T13). */
    public static final int DEFAULT_SITE_HOLD_TICKS = 6_000;

    /** Default number of sacred sites a seeded map gets (T13). */
    public static final int DEFAULT_SITE_COUNT = 3;

    /** Upper bound on the sacred sites of a match. */
    public static final int MAX_SITE_COUNT = 16;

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
                            .forGetter(VictoryRules::relicCount),
                    Codec.intRange(1, MAX_HOLD_TICKS)
                            .optionalFieldOf("siteHoldTicks", DEFAULT_SITE_HOLD_TICKS)
                            .forGetter(VictoryRules::siteHoldTicks),
                    Codec.intRange(1, MAX_SITE_COUNT)
                            .optionalFieldOf("siteCount", DEFAULT_SITE_COUNT)
                            .forGetter(VictoryRules::siteCount),
                    SiteRules.CODEC.optionalFieldOf("sites", SiteRules.DEFAULTS).forGetter(VictoryRules::sites))
            .apply(i, VictoryRules::new));

    /** Rules with the default sacred sites, as every match before MATCH-15. */
    public VictoryRules(int wonderHoldTicks, int relicHoldTicks, int relicCount) {
        this(
                wonderHoldTicks,
                relicHoldTicks,
                relicCount,
                DEFAULT_SITE_HOLD_TICKS,
                DEFAULT_SITE_COUNT,
                SiteRules.DEFAULTS);
    }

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
        if (siteHoldTicks < 1 || siteHoldTicks > MAX_HOLD_TICKS) {
            throw new IllegalArgumentException("siteHoldTicks " + siteHoldTicks + " outside 1.." + MAX_HOLD_TICKS);
        }
        if (siteCount < 1 || siteCount > MAX_SITE_COUNT) {
            throw new IllegalArgumentException("siteCount " + siteCount + " outside 1.." + MAX_SITE_COUNT);
        }
        Objects.requireNonNull(sites);
    }

    /** Parses and validates a {@code rules/victory.json} object; throws {@link IllegalArgumentException} on bad fields. */
    public static VictoryRules fromJson(JsonObject json) {
        int wonder = positiveInt(json, "wonderHoldTicks", MAX_HOLD_TICKS);
        int relicHold = positiveInt(json, "relicHoldTicks", MAX_HOLD_TICKS);
        int relics = positiveInt(json, "relicCount", MAX_RELIC_COUNT);
        for (String key : json.keySet()) {
            switch (key) {
                case "wonderHoldTicks", "relicHoldTicks", "relicCount", "siteHoldTicks", "siteCount", "sites" -> {}
                default -> throw new IllegalArgumentException("unknown field '" + key + "'");
            }
        }
        // the sacred-site fields are optional (T13): a data pack of an older build keeps its file
        int siteHold = json.has("siteHoldTicks")
                ? positiveInt(json, "siteHoldTicks", MAX_HOLD_TICKS)
                : DEFAULT_SITE_HOLD_TICKS;
        int siteCount = json.has("siteCount") ? positiveInt(json, "siteCount", MAX_SITE_COUNT) : DEFAULT_SITE_COUNT;
        SiteRules siteRules = SiteRules.DEFAULTS;
        if (json.has("sites")) {
            if (!(json.get("sites") instanceof JsonObject object)) {
                throw new IllegalArgumentException("sites must be an object");
            }
            siteRules = SiteRules.fromJson(object);
        }
        return new VictoryRules(wonder, relicHold, relics, siteHold, siteCount, siteRules);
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
        if (siteHoldTicks != DEFAULT_SITE_HOLD_TICKS
                || siteCount != DEFAULT_SITE_COUNT
                || !sites.equals(SiteRules.DEFAULTS)) {
            h = Hasher.mix(h, 0x5349544552L); // only once a site rule is tuned: older rules hash as before
            h = Hasher.mix(h, siteHoldTicks);
            h = Hasher.mix(h, siteCount);
            h = sites.mix(h);
        }
        return h;
    }
}
