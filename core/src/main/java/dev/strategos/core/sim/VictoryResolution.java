package dev.strategos.core.sim;

import dev.strategos.core.shared.Victory;
import dev.strategos.core.shared.Winners;
import java.util.List;

/**
 * Evaluates every active defeat rule in FINAL before resolving victory once, so mutual eliminations and simultaneous
 * non-allied hold completions cannot emit a transient winner and yield a draw.
 */
final class VictoryResolution {
    private VictoryResolution() {}

    static void evaluate(MatchState state) {
        Outcome outcome = state.outcome();
        if (outcome.ended()) {
            return;
        }
        Victory victory = state.config().rules().play().victory();
        if (victory.isNone()) {
            VictoryCountdownCheck.cancelAll(state);
            return;
        }
        boolean checked = VictoryCheck.evaluate(state);
        checked |= ConquestCount.evaluate(state);
        checked |= RegicideCheck.evaluate(state);

        VictoryCountdownCheck.cancelBroken(state);

        if (checked) {
            int factions = state.config().factions();
            boolean anyDefeated = false;
            for (int f = 0; f < factions; f++) {
                anyDefeated |= outcome.defeated(f);
            }
            // Under regicide every undefeated faction stays in play, so the last one standing wins; with the centre
            // rule on, who is in play stays that rule's (a finished centre), so no faction is defeated for lacking one.
            if (anyDefeated && victory.hasRegicide() && !victory.hasCivicCentre()) {
                for (int f = 0; f < factions; f++) {
                    if (!outcome.defeated(f)) {
                        outcome.hold(f);
                    }
                }
            }
            int standing = 0;
            for (int f = 0; f < factions; f++) {
                if (outcome.held(f) && !outcome.defeated(f)) {
                    standing |= 1 << f;
                }
            }
            finish(state, anyDefeated, standing);
        } else if (!victory.hasCivicCentre() && !victory.hasConquest() && !victory.hasRegicide()) {
            VictoryCountdownCheck.resolveResignations(state);
        }

        if (!outcome.ended()) {
            VictoryCountdownCheck.resolveAndStart(state);
        }
    }

    static void finish(MatchState state, boolean anyDefeated, int standing) {
        if (!anyDefeated || state.outcome().ended()) return;
        if (Integer.bitCount(standing) > 1) {
            if (!state.diplomacy().teamPlay()) return;
            if (!state.diplomacy().pairwiseAllied(standing)) return; // one coalition, or the match goes on
        }
        end(state, Winners.fromMask(standing));
    }

    static void end(MatchState state, List<Integer> winners) {
        if (state.outcome().ended()) return;
        state.outcome().end(winners, state.tick());
        state.outputs().add(new MatchEnded(winners, state.tick()));
    }

    /**
     * Resolves hold-to-win countdown completions at {@code state.tick()}: a single holder or allied coalition (locked teams, or mutual allies in an open match)
     * wins with all undefeated locked allies; two or more non-allied holders finishing together end the match in a draw.
     */
    static void resolveHolders(MatchState state, int holderMask) {
        Outcome outcome = state.outcome();
        if (outcome.ended() || holderMask == 0) {
            return;
        }
        int first = Winners.first(holderMask);
        if (Integer.bitCount(holderMask) > 1) {
            if (!state.diplomacy().teamPlay()) {
                endDraw(state);
                return;
            }
            if (!state.diplomacy().pairwiseAllied(holderMask)) {
                endDraw(state);
                return;
            }
        }
        winByHold(state, first);
    }

    /** Ends the match for {@code holder} and any locked surviving allies when a hold-to-win countdown completes. */
    static void winByHold(MatchState state, int holder) {
        Outcome outcome = state.outcome();
        if (outcome.ended() || holder < 0 || holder >= state.config().factions() || outcome.defeated(holder)) {
            return;
        }
        int mask = 1 << holder;
        outcome.hold(holder);
        if (state.diplomacy().teamPlay()) {
            int standing = 0;
            for (int f = 0; f < state.config().factions(); f++) {
                if (f != holder && !outcome.defeated(f)) standing |= 1 << f;
            }
            // the largest set of standing allies that are allied to each other too (lowest indices on a tie)
            int allies = state.diplomacy().largestCoalition(holder, standing);
            for (int f = 0; f < state.config().factions(); f++) {
                if ((allies & (1 << f)) != 0) {
                    outcome.hold(f);
                    mask |= 1 << f;
                }
            }
        }
        var winners = Winners.fromMask(mask);
        outcome.end(winners, state.tick());
        state.outputs().add(new MatchEnded(winners, state.tick()));
    }

    private static void endDraw(MatchState state) {
        var draw = Winners.fromMask(0);
        state.outcome().end(draw, state.tick());
        state.outputs().add(new MatchEnded(draw, state.tick()));
    }
}
