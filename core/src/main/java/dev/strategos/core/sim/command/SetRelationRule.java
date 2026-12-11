package dev.strategos.core.sim.command;

import dev.strategos.core.protocol.CommandKind;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SetRelation;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.Notice;
import dev.strategos.core.sim.OrderReceived;
import dev.strategos.core.sim.StopOrdered;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.garrison.Garrisons;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.order.OrderQueues;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * SET_RELATION (MATCH-11, M14 T18): faction {@code from}'s stance toward {@code to}, at once. Refused for the whole
 * command with {@code INVALID_ARGUMENT} for the same faction twice, Gaia, an absent or a defeated faction; {@code
 * UNSUPPORTED} while the match's teams are locked or it has no relations (anything but an open match); {@code
 * NOT_OWNER} for a faction the issuer does not control. A changed stance tells both factions ({@link
 * NoticeKind#RELATION}, detail {@code from:to:stance}); control grants between factions no longer allied end with it
 * ({@code DiplomacyState}); and when the pair stops being hostile the fighters' attack, burn and capture orders on the
 * other side stop, as a stop command would.
 */
final class SetRelationRule implements CommandRule<SetRelation> {
    @Override
    public CommandKind<SetRelation> kind() {
        return CommandKinds.SET_RELATION;
    }

    @Override
    public CommandResult apply(CommandEnvelope envelope, SetRelation cmd, MatchState state) {
        int from = cmd.from().value();
        int to = cmd.to().value();
        int factions = state.config().factions();
        if (state.outcome().ended()) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.NOT_PERMITTED); // a finished match is saved as is
        }
        if (from >= factions
                || to >= factions
                || from == to
                || state.outcome().defeated(from)
                || state.outcome().defeated(to)) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.INVALID_ARGUMENT);
        }
        var authority = state.diplomacy();
        if (!authority.hasRelations()) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.UNSUPPORTED);
        }
        if (!envelope.issuer().isAdmin() && !authority.controlsFaction(envelope.issuer(), from)) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.NOT_OWNER);
        }
        if (authority.stance(from, to) == cmd.stance()) {
            return Tally.acceptAll(envelope, kind(), 0); // nothing to change, nothing to tell
        }
        boolean fought = authority.hostile(from, to);
        boolean allied = authority.alliedFactions(from, to);
        state.setStance(from, to, cmd.stance());
        String detail = from + ":" + to + ":" + cmd.stance();
        state.outputs().add(new Notice(new FactionSlot(from), NoticeKind.RELATION, Handle.NONE, detail));
        state.outputs().add(new Notice(new FactionSlot(to), NoticeKind.RELATION, Handle.NONE, detail));
        if (fought && !state.diplomacy().hostile(from, to)) {
            ceaseFire(state, from, to);
        }
        if (allied && !state.diplomacy().alliedFactions(from, to)) {
            releaseGarrisons(state, from, to);
        }
        return Tally.acceptAll(envelope, kind(), 0);
    }

    /**
     * Takes every order that attacks, burns or captures the other side's out of every unit's queue, the head and what
     * waits behind it; when the head goes the unit stops, as a stop command would, and goes on with what is left.
     */
    private static void ceaseFire(MatchState state, int a, int b) {
        OrderQueues orders = state.orders();
        for (int i = 0; i < state.entities().highWater(); i++) {
            if (!state.entities().aliveAt(i)) continue;
            int faction = state.identity().faction(i);
            if (faction != a && faction != b) continue;
            int other = faction == a ? b : a;
            int size = orders.size(i);
            boolean any = false;
            boolean head = false;
            for (int k = 0; k < size; k++) {
                if (hostileOrder(state, orders.order(i, k), other)) {
                    any = true;
                    head |= k == 0;
                }
            }
            if (!any) continue;
            List<OrderQueues.Order> kept = new ArrayList<>(size);
            for (int k = 0; k < size; k++) {
                OrderQueues.Order order = orders.order(i, k);
                if (!hostileOrder(state, order, other)) kept.add(order);
            }
            orders.clear(i);
            for (OrderQueues.Order o : kept) {
                orders.queue(i, o.kind(), o.x(), o.z(), o.group(), o.slot(), o.target(), o.anchors());
            }
            int handle = state.entities().handleAt(i);
            if (head) {
                state.bus().publish(new StopOrdered(handle));
                if (!kept.isEmpty()) state.bus().publish(new OrderReceived(handle));
            }
        }
    }

    private static boolean hostileOrder(MatchState state, OrderQueues.Order order, int other) {
        int kind = order.kind();
        return (kind == OrderKind.ATTACK
                        || kind == OrderKind.ENGAGE
                        || kind == OrderKind.BURN
                        || kind == OrderKind.CAPTURE)
                && ownerOf(state, order.target()) == other;
    }

    /** Lets the units of either faction out of the other's buildings: no one stays inside a former ally's. */
    private static void releaseGarrisons(MatchState state, int a, int b) {
        boolean any = false;
        for (int building : state.garrison().holders()) {
            int owner = state.buildings().faction(building);
            if (owner != a && owner != b) continue;
            int other = owner == a ? b : a;
            int[] inside = state.garrison().occupants(building);
            int count = 0;
            for (int unit : inside) {
                if (state.identity().faction(Handle.index(unit)) == other) inside[count++] = unit;
            }
            if (count == 0) continue;
            Garrisons.release(state, building, Arrays.copyOf(inside, count));
            any = true;
        }
        if (any) state.spatial().rebuild(state);
    }

    private static int ownerOf(MatchState state, int handle) {
        if (BuildingStore.isBuilding(handle)) {
            return state.buildings().alive(handle) ? state.buildings().faction(handle) : -1;
        }
        return state.entities().isAlive(handle) ? state.identity().faction(Handle.index(handle)) : -1;
    }
}
