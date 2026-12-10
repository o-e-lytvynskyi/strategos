package dev.strategos.core.sim.command;

import dev.strategos.core.protocol.CommandKind;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.Resign;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.FactionDefeated;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.econ.EconomyRules;
import org.jspecify.annotations.Nullable;

/**
 * The match's own commands (MATCH-01): a faction resigns, and an admin changes a rule. Resigning defeats the faction at
 * once, its end checked in FINAL as a fallen centre's is; a match whose rules name no victory, or one already over,
 * refuses it. A rule change takes effect from the next step, the command journaled as every command is.
 */
final class MatchRulesRules {
    private MatchRulesRules() {}

    static final class ResignRule implements CommandRule<Resign> {
        @Override
        public CommandKind<Resign> kind() {
            return CommandKinds.RESIGN;
        }

        @Override
        public CommandResult apply(CommandEnvelope envelope, Resign resign, MatchState state) {
            int faction = resign.faction().value();
            if (!envelope.issuer().isAdmin() && state.diplomacy().primaryFaction(envelope.issuer()) != faction) {
                return Tally.rejectAll(envelope, kind(), 0, RejectReason.NOT_PERMITTED);
            }
            if (faction >= state.config().factions()) {
                return Tally.rejectAll(envelope, kind(), 0, RejectReason.INVALID_ARGUMENT);
            }
            if (state.config().rules().play().victory().isNone()
                    || state.outcome().ended()
                    || state.outcome().defeated(faction)) {
                return Tally.rejectAll(envelope, kind(), 0, RejectReason.UNSUPPORTED);
            }
            state.outcome().defeat(faction);
            state.outputs().add(new FactionDefeated(new FactionSlot(faction), FactionDefeated.RESIGNED));
            return Tally.acceptAll(envelope, kind(), 0);
        }
    }

    static final class RuleChangeRule implements CommandRule<RuleChange> {
        @Override
        public CommandKind<RuleChange> kind() {
            return CommandKinds.RULE_CHANGE;
        }

        @Override
        public CommandResult apply(CommandEnvelope envelope, RuleChange change, MatchState state) {
            if (!envelope.issuer().isAdmin()) {
                return Tally.rejectAll(envelope, kind(), 0, RejectReason.NOT_PERMITTED);
            }
            if ((change.key().equals("residentPages") || change.key().equals("followTickets"))
                    && state.config().bounds().mask() == null) {
                return Tally.rejectAll(envelope, kind(), 0, RejectReason.UNSUPPORTED);
            }
            MatchRules next = changed(state.config().rules(), change.key(), change.value());
            if (next == null) {
                return Tally.rejectAll(envelope, kind(), 0, RejectReason.INVALID_ARGUMENT);
            }
            if (envelope.receivedTick() > 0
                    && next.play().victory().hasRelics()
                    && !state.config().rules().play().victory().hasRelics()
                    && state.play().relics().empty()) {
                // a running match with no relics: nothing would place them, so the rule could never be won (MATCH-10);
                // a startup command (received at tick 0) is followed by the start's own SpawnRelics, which may place
                // none
                return Tally.rejectAll(envelope, kind(), 0, RejectReason.UNSUPPORTED);
            }
            if (envelope.receivedTick() > 0
                    && next.play().victory().hasSites()
                    && !state.config().rules().play().victory().hasSites()
                    && state.play().sites().empty()) {
                // likewise for sacred sites (MATCH-15): the start's own SpawnSites may place none, a running match's
                // would never
                return Tally.rejectAll(envelope, kind(), 0, RejectReason.UNSUPPORTED);
            }
            state.setRules(next);
            if (next.play().victory().hasRegicide()) {
                for (int f = 0; f < state.config().factions(); f++) {
                    if (!state.outcome().defeated(f)
                            && state.play().heroes().hasAlive(f)
                            && !state.play().heroes().hasRegicide(f)) {
                        state.play()
                                .heroes()
                                .markRegicide(f, state.play().heroes().alive(f));
                    }
                }
            } else {
                for (int f = 0; f < state.config().factions(); f++) {
                    state.play().heroes().clearRegicide(f);
                    state.play().heroes().clearRegicideLost(f);
                }
            }
            return Tally.acceptAll(envelope, kind(), 0);
        }
    }

    /** {@code rules} with {@code key} set to {@code value}, or null for an unknown key or a value out of range. */
    static @Nullable MatchRules changed(MatchRules rules, String key, String value) {
        PlayRules play = rules.play();
        return switch (key) {
            case "populationMax" -> {
                int max;
                try {
                    max = Integer.parseInt(value);
                } catch (NumberFormatException e) {
                    yield null;
                }
                yield max < 1 || max > 1_000
                        ? null
                        : rules.withEconomy(new EconomyRules(rules.economy().resources(), max));
            }
            case "victory" -> {
                try {
                    Victory parsed = Victory.of(value);
                    yield rules.withPlay(new PlayRules(
                            parsed,
                            play.revealMap(),
                            play.explored(),
                            play.aiVision(),
                            play.dayNight(),
                            play.commanderHero(),
                            play.victoryRules(),
                            play.territoryRules(),
                            play.techVision()));
                } catch (IllegalArgumentException e) {
                    yield null;
                }
            }
            case "revealMap", "explored", "aiVision", "dayNight", "commanderHero" -> {
                if (!value.equals("true") && !value.equals("false")) {
                    yield null;
                }
                boolean on = value.equals("true");
                yield rules.withPlay(
                        switch (key) {
                            case "revealMap" ->
                                new PlayRules(
                                        play.victory(),
                                        on,
                                        play.explored(),
                                        play.aiVision(),
                                        play.dayNight(),
                                        play.commanderHero(),
                                        play.victoryRules(),
                                        play.territoryRules(),
                                        play.techVision());
                            case "explored" ->
                                new PlayRules(
                                        play.victory(),
                                        play.revealMap(),
                                        on,
                                        play.aiVision(),
                                        play.dayNight(),
                                        play.commanderHero(),
                                        play.victoryRules(),
                                        play.territoryRules(),
                                        play.techVision());
                            case "dayNight" -> play.withDayNight(on);
                            case "commanderHero" -> play.withCommanderHero(on);
                            default ->
                                new PlayRules(
                                        play.victory(),
                                        play.revealMap(),
                                        play.explored(),
                                        on,
                                        play.dayNight(),
                                        play.commanderHero(),
                                        play.victoryRules(),
                                        play.territoryRules(),
                                        play.techVision());
                        });
            }
            case "residentPages" -> {
                int cap;
                try {
                    cap = Integer.parseInt(value);
                } catch (NumberFormatException e) {
                    yield null;
                }
                yield cap < MatchRules.MIN_RESIDENT_PAGES ? null : rules.withResidentPages(cap);
            }
            case "followTickets" -> {
                int cap;
                try {
                    cap = Integer.parseInt(value);
                } catch (NumberFormatException e) {
                    yield null;
                }
                yield cap < 1 ? null : rules.withFollowTickets(cap);
            }
            default -> null;
        };
    }
}
