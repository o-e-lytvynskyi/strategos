package dev.strategos.core.sim;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.territory.TerritoryRules;
import dev.strategos.core.sim.victory.VictoryRules;
import java.util.Objects;

/**
 * How a match is won and what its players see (MATCH-01, MATCH-07, MATCH-10): the victory flag set; whether the map
 * is revealed; whether every cell starts explored; whether AI players see through fog; whether the match has day and
 * night (MATCH-16: vision shrinks at night, lights keep their radius); whether each faction starts with a commander
 * hero (CMB-14); the victory durations/counts ({@link VictoryRules}); and the territory decay rates ({@link
 * TerritoryRules}, TERR-04); and whether allies share sight only once one of them has researched cartography ({@code
 * techVision}, MATCH-11; off: from the start, as before). Copied into the match's rules at creation and changed only by a journaled {@code
 * RuleChange}.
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
        boolean commanderHero,
        VictoryRules victoryRules,
        TerritoryRules territoryRules,
        boolean techVision) {
    public PlayRules {
        Objects.requireNonNull(victory);
        Objects.requireNonNull(victoryRules);
        Objects.requireNonNull(territoryRules);
    }

    /** Rules whose allies share sight from the start, as every match played before MATCH-11's technology option. */
    public PlayRules(
            Victory victory,
            boolean revealMap,
            boolean explored,
            boolean aiVision,
            boolean dayNight,
            boolean commanderHero,
            VictoryRules victoryRules,
            TerritoryRules territoryRules) {
        this(victory, revealMap, explored, aiVision, dayNight, commanderHero, victoryRules, territoryRules, false);
    }

    /** Rules with the default territory decay, as every match played before TERR-04. */
    public PlayRules(
            Victory victory,
            boolean revealMap,
            boolean explored,
            boolean aiVision,
            boolean dayNight,
            boolean commanderHero,
            VictoryRules victoryRules) {
        this(victory, revealMap, explored, aiVision, dayNight, commanderHero, victoryRules, TerritoryRules.DEFAULTS);
    }

    /** Rules without day and night, commander hero or custom victory rules, as every match played before MATCH-16. */
    public PlayRules(Victory victory, boolean revealMap, boolean explored, boolean aiVision) {
        this(victory, revealMap, explored, aiVision, false, false, VictoryRules.DEFAULTS);
    }

    /** Rules without commander hero or custom victory rules, as every match played before CMB-14. */
    public PlayRules(Victory victory, boolean revealMap, boolean explored, boolean aiVision, boolean dayNight) {
        this(victory, revealMap, explored, aiVision, dayNight, false, VictoryRules.DEFAULTS);
    }

    /** Rules with default {@link VictoryRules#DEFAULTS}, as every match played before MATCH-10. */
    public PlayRules(
            Victory victory,
            boolean revealMap,
            boolean explored,
            boolean aiVision,
            boolean dayNight,
            boolean commanderHero) {
        this(victory, revealMap, explored, aiVision, dayNight, commanderHero, VictoryRules.DEFAULTS);
    }

    public static final PlayRules DEFAULTS = new PlayRules(Victory.NONE, false, false, false);

    /** These rules with day and night {@code on} or off. */
    public PlayRules withDayNight(boolean on) {
        return new PlayRules(
                victory, revealMap, explored, aiVision, on, commanderHero, victoryRules, territoryRules, techVision);
    }

    /** These rules with commander hero {@code on} or off (CMB-14). */
    public PlayRules withCommanderHero(boolean on) {
        return new PlayRules(
                victory, revealMap, explored, aiVision, dayNight, on, victoryRules, territoryRules, techVision);
    }

    /** These rules with data-driven victory rules {@code rules} (MATCH-10). */
    public PlayRules withVictoryRules(VictoryRules rules) {
        return new PlayRules(
                victory, revealMap, explored, aiVision, dayNight, commanderHero, rules, territoryRules, techVision);
    }

    /** These rules with territory decay rates {@code rules} (TERR-04). */
    public PlayRules withTerritoryRules(TerritoryRules rules) {
        return new PlayRules(
                victory, revealMap, explored, aiVision, dayNight, commanderHero, victoryRules, rules, techVision);
    }

    /** These rules with shared vision by technology {@code on} (MATCH-11): allies see each other only after cartography. */
    public PlayRules withTechVision(boolean on) {
        return new PlayRules(
                victory, revealMap, explored, aiVision, dayNight, commanderHero, victoryRules, territoryRules, on);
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
                    Codec.BOOL.optionalFieldOf("commanderHero", false).forGetter(PlayRules::commanderHero),
                    VictoryRules.CODEC
                            .optionalFieldOf("victoryRules", VictoryRules.DEFAULTS)
                            .forGetter(PlayRules::victoryRules),
                    TerritoryRules.CODEC
                            .optionalFieldOf("territoryRules", TerritoryRules.DEFAULTS)
                            .forGetter(PlayRules::territoryRules),
                    Codec.BOOL.optionalFieldOf("techVision", false).forGetter(PlayRules::techVision))
            .apply(i, PlayRules::new));
}
