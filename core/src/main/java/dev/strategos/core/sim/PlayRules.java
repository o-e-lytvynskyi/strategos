package dev.strategos.core.sim;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import java.util.Locale;

/**
 * How a match is won and what its players see (MATCH-01, MATCH-07): the victory rule; whether the map is revealed;
 * whether every cell starts explored; whether AI players see through fog; and whether the match has day and night
 * (MATCH-16: vision shrinks at night, lights keep their radius). Copied into the match's rules at creation
 * and changed only by a journaled {@code RuleChange}.
 *
 * <p>Setup visibility options: Fog (default: neither flag), Explored ({@code explored}), Revealed ({@code revealMap}).
 */
@CoreApi
public record PlayRules(
        Victory victory,
        boolean revealMap,
        boolean explored,
        boolean aiVision,
        boolean dayNight,
        boolean commanderHero) {
    /** How a match ends. */
    @CoreApi
    public enum Victory {
        /** It never ends by itself: tests and sandboxes. */
        NONE,
        /** A faction whose last civic centre falls, or who resigns, loses; the last one standing wins (§1.6 row 18). */
        CIVIC_CENTRE,
        /** A faction with no unit and no building but fields and decorations left loses (M6 §2.3). */
        CONQUEST;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Victory of(String id) {
            for (Victory v : values()) {
                if (v.id().equals(id)) {
                    return v;
                }
            }
            throw new IllegalArgumentException("no victory rule '" + id + "'");
        }
    }

    /** Rules without day and night or commander hero, as every match played before MATCH-16. */
    public PlayRules(Victory victory, boolean revealMap, boolean explored, boolean aiVision) {
        this(victory, revealMap, explored, aiVision, false, false);
    }

    /** Rules without commander hero, as every match played before CMB-14. */
    public PlayRules(Victory victory, boolean revealMap, boolean explored, boolean aiVision, boolean dayNight) {
        this(victory, revealMap, explored, aiVision, dayNight, false);
    }

    public static final PlayRules DEFAULTS = new PlayRules(Victory.NONE, false, false, false);

    /** These rules with day and night {@code on} or off. */
    public PlayRules withDayNight(boolean on) {
        return new PlayRules(victory, revealMap, explored, aiVision, on, commanderHero);
    }

    /** These rules with commander hero {@code on} or off (CMB-14). */
    public PlayRules withCommanderHero(boolean on) {
        return new PlayRules(victory, revealMap, explored, aiVision, dayNight, on);
    }

    public static final Codec<PlayRules> CODEC = RecordCodecBuilder.create(i -> i.group(
                    Codec.STRING
                            .xmap(Victory::of, Victory::id)
                            .optionalFieldOf("victory", Victory.NONE)
                            .forGetter(PlayRules::victory),
                    Codec.BOOL.optionalFieldOf("revealMap", false).forGetter(PlayRules::revealMap),
                    Codec.BOOL.optionalFieldOf("explored", false).forGetter(PlayRules::explored),
                    Codec.BOOL.optionalFieldOf("aiVision", false).forGetter(PlayRules::aiVision),
                    Codec.BOOL.optionalFieldOf("dayNight", false).forGetter(PlayRules::dayNight),
                    Codec.BOOL.optionalFieldOf("commanderHero", false).forGetter(PlayRules::commanderHero))
            .apply(i, PlayRules::new));
}
