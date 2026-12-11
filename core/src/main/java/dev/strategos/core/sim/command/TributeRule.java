package dev.strategos.core.sim.command;

import dev.strategos.core.protocol.CommandKind;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.Tribute;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.Notice;
import dev.strategos.core.sim.econ.Amount;
import dev.strategos.core.sim.econ.Treasury;
import org.jspecify.annotations.Nullable;

/**
 * TRIBUTE (MATCH-11, M14 T18): a controller of faction {@code from} gives faction {@code to} whole units of one
 * resource, at once, with no fee: what leaves one stock joins the other in full. Refused with {@code INVALID_ARGUMENT}
 * for a faction or resource out of range (Gaia's slot is none of the match's), the same faction twice, a defeated
 * faction or an amount outside 1 to {@link Tribute#MAX_AMOUNT}; {@code NOT_PERMITTED} once the match has ended and to
 * a faction at war with the giver (tribute is for teammates in a locked match and for allies and neutrals in an open
 * one); {@code NOT_OWNER} for a faction the issuer does not control; and {@code NOT_ENOUGH_RESOURCES}, naming the
 * missing amount, when the stock falls short. A refusal changes nothing; a gift tells both factions ({@link
 * NoticeKind#TRIBUTE}, detail {@code from:to:resource:units}).
 */
final class TributeRule implements CommandRule<Tribute> {
    @Override
    public CommandKind<Tribute> kind() {
        return CommandKinds.TRIBUTE;
    }

    @Override
    public CommandResult apply(CommandEnvelope envelope, Tribute cmd, MatchState state) {
        int from = cmd.from().value();
        int to = cmd.to().value();
        int resources = state.treasury().resources();
        if (state.outcome().ended()) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.NOT_PERMITTED); // a finished match is saved as is
        }
        if (from >= state.config().factions()
                || to >= state.config().factions()
                || from == to
                || cmd.resource() < 0
                || cmd.resource() >= resources
                || cmd.amount() < 1
                || cmd.amount() > Tribute.MAX_AMOUNT
                || state.outcome().defeated(from)
                || state.outcome().defeated(to)) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.INVALID_ARGUMENT);
        }
        var authority = state.diplomacy();
        if (!envelope.issuer().isAdmin() && !authority.controlsFaction(envelope.issuer(), from)) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.NOT_OWNER);
        }
        if (authority.hostile(from, to)) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.NOT_PERMITTED);
        }
        Treasury treasury = state.treasury();
        long thousandths = cmd.amount() * Amount.UNIT;
        long[] cost = new long[resources];
        cost[cmd.resource()] = thousandths;
        long @Nullable [] missing = treasury.missing(from, cost);
        if (missing != null) {
            return Tally.unaffordable(envelope, kind(), 0, missing, state, from);
        }
        treasury.tribute(from, to, cmd.resource(), thousandths);
        String detail = from + ":" + to + ":" + cmd.resource() + ":" + cmd.amount();
        state.outputs().add(new Notice(new FactionSlot(from), NoticeKind.TRIBUTE, Handle.NONE, detail));
        state.outputs().add(new Notice(new FactionSlot(to), NoticeKind.TRIBUTE, Handle.NONE, detail));
        return Tally.acceptAll(envelope, kind(), 0);
    }
}
