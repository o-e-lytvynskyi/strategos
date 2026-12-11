package dev.strategos.core.sim;

import dev.strategos.core.shared.CoreApi;

/**
 * Who is a friend (M9 spec §2.1): the one relation question M9's systems ask — capture, garrisons, gates, territory
 * colours — instead of comparing faction numbers. {@link MatchState#allies()} answers from MATCH-06's teams ({@code
 * DiplomacyState.alliedFactions}); Gaia (the faction after the players') is allied with nobody, itself included. A
 * relation change calls {@code gates().touch()}: {@code GateLinks.Pass} caches per faction with these answers baked in.
 */
@CoreApi
@FunctionalInterface
public interface Allies {
    /** True when {@code a} and {@code b} are the same player faction: one team per faction. */
    static Allies sameFaction(int players) {
        return (a, b) -> a == b && a >= 0 && a < players;
    }

    /** Whether two factions are allied; symmetric; false whenever either is Gaia or outside the match. */
    boolean allied(int a, int b);

    /**
     * Whether {@code a} and {@code b} fight (MATCH-11): "not allied" unless the match has neutral relations, where a
     * neutral pair is neither allied nor hostile. Symmetric; true when either is Gaia or outside the match.
     */
    default boolean hostile(int a, int b) {
        return !allied(a, b);
    }

    /** Two player factions at war. */
    default boolean enemies(int a, int b, int players) {
        return a >= 0 && a < players && b >= 0 && b < players && hostile(a, b);
    }
}
