package dev.strategos.core.sim;

import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.hero.HeroRoster;

/**
 * Regicide (MATCH-10, M14 §2.6), FINAL under {@link Victory.Flag#REGICIDE}: when a faction's regicide hero
 * dies, that faction is defeated through {@link VictoryResolution}.
 */
final class RegicideCheck {
    private RegicideCheck() {}

    static boolean evaluate(MatchState s) {
        Outcome o = s.outcome();
        if (!s.config().rules().play().victory().hasRegicide() || o.ended()) {
            return false;
        }
        HeroRoster heroes = s.play().heroes();
        int factions = s.config().factions();
        for (int f = 0; f < factions; f++) {
            int regHandle = heroes.regicide(f);
            boolean lost = heroes.regicideLost(f);
            if (regHandle != Handle.NONE) {
                o.hold(f);
                if (!s.entities().isAlive(regHandle)) {
                    heroes.clearRegicide(f);
                    lost = true;
                }
            }
            if (lost) {
                o.hold(f);
                heroes.clearRegicideLost(f);
                if (!o.defeated(f)) {
                    o.defeat(f);
                    s.outputs().add(new FactionDefeated(new FactionSlot(f), FactionDefeated.REGICIDE));
                }
            }
        }
        return true;
    }
}
