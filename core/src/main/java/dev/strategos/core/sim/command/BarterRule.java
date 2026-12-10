package dev.strategos.core.sim.command;

import dev.strategos.core.content.MarketRules;
import dev.strategos.core.protocol.Barter;
import dev.strategos.core.protocol.CommandKind;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.econ.Treasury;
import dev.strategos.core.sim.trade.MarketBook;
import dev.strategos.core.sim.trade.Markets;
import org.jspecify.annotations.Nullable;

/**
 * Barter (ECO-13, M14 T16): a controller of a faction that owns a finished market sells whole lots of one resource for
 * another, each lot struck at the faction's prices as they stand and moving them ({@link MarketBook}). Every resource
 * of the economy may be sold and bought: the match has no resource that is not a plain stockpile. Refused with {@code
 * INVALID_ARGUMENT} for an unknown faction or resource, the same resource twice or lots outside 1 to {@link
 * Barter#MAX_LOTS}; {@code NOT_OWNER} for a faction the issuer does not control; {@code UNSUPPORTED} when the content
 * has no market; {@code REQUIREMENTS} without a finished market; and {@code NOT_ENOUGH_RESOURCES}, naming the missing
 * amount, when the stock of the sold resource does not cover every lot. A refusal changes nothing.
 */
final class BarterRule implements CommandRule<Barter> {
    @Override
    public CommandKind<Barter> kind() {
        return CommandKinds.BARTER;
    }

    @Override
    public CommandResult apply(CommandEnvelope envelope, Barter cmd, MatchState state) {
        int faction = cmd.faction().value();
        int resources = state.treasury().resources();
        if (faction >= state.config().factions()
                || cmd.sell() < 0
                || cmd.sell() >= resources
                || cmd.buy() < 0
                || cmd.buy() >= resources
                || cmd.sell() == cmd.buy()
                || cmd.lots() < 1
                || cmd.lots() > Barter.MAX_LOTS) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.INVALID_ARGUMENT);
        }
        if (!envelope.issuer().isAdmin() && !state.diplomacy().controlsFaction(envelope.issuer(), faction)) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.NOT_OWNER);
        }
        MarketBook book = state.play().market();
        MarketRules rules = book.rules(state.templates());
        if (rules == null) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.UNSUPPORTED);
        }
        if (!Markets.hasComplete(state, faction)) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.REQUIREMENTS);
        }
        Treasury treasury = state.treasury();
        long[] cost = new long[resources];
        cost[cmd.sell()] = (long) cmd.lots() * MarketRules.LOT;
        long @Nullable [] missing = treasury.missing(faction, cost);
        if (missing != null) {
            return Tally.unaffordable(envelope, kind(), 0, missing, state, faction);
        }
        for (int lot = 0; lot < cmd.lots(); lot++) {
            long bought = book.payout(faction, cmd.sell(), cmd.buy(), rules.fee());
            treasury.barter(faction, cmd.sell(), MarketRules.LOT, cmd.buy(), bought);
            book.moved(faction, cmd.sell(), cmd.buy(), rules);
        }
        return Tally.acceptAll(envelope, kind(), 0);
    }
}
