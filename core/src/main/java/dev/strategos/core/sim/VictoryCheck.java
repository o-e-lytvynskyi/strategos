package dev.strategos.core.sim;

import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Victory;

/**
 * The first victory rule (MATCH-01, M3 spec §1.6 row 18), each FINAL under {@link Victory#CIVIC_CENTRE}: a
 * faction that holds a finished civic centre (its civilisation's {@code DefeatRule}) is in play; one in play that holds
 * none any more is defeated, as one that resigned is; once someone was defeated, the last faction or locked allied
 * coalition wins; no survivors is a draw. A centre
 * still a foundation or a site counts as none. The same tick its last centre falls, so well within 20 ticks.
 */
final class VictoryCheck {
    private VictoryCheck() {}

    static boolean evaluate(MatchState s) {
        Outcome o = s.outcome();
        if (!s.config().rules().play().victory().hasCivicCentre() || o.ended()) {
            return false;
        }
        int factions = s.config().factions();
        for (int f = 0; f < factions; f++) {
            boolean holds = s.civs().rules(f).defeat().holds(s, f);
            if (holds) {
                o.hold(f);
            }
            if (o.held(f) && !holds && !o.defeated(f)) {
                o.defeat(f);
                s.outputs().add(new FactionDefeated(new FactionSlot(f), FactionDefeated.CENTRE_LOST));
            }
        }
        return true;
    }
}
