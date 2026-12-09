package dev.strategos.core.sim.command;

import dev.strategos.core.protocol.CommandKind;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.PickUp;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.OrderReceived;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.order.OrderQueues;
import dev.strategos.core.sim.victory.RelicStore;
import dev.strategos.core.sim.victory.Relics;

/**
 * PickUp (MATCH-10, T12): each owned unit that may carry a relic and carries none gets an order to walk to the relic's
 * cell and take it. A relic that is not on the ground (or does not exist) is {@link RejectReason#UNKNOWN_TARGET} for
 * every unit, a unit that is no carrier is {@link RejectReason#UNSUPPORTED}, one that already carries a relic
 * {@link RejectReason#INVALID_ARGUMENT}.
 */
final class PickUpRule implements CommandRule<PickUp> {
    @Override
    public CommandKind<PickUp> kind() {
        return CommandKinds.PICK_UP;
    }

    @Override
    public CommandResult apply(CommandEnvelope envelope, PickUp cmd, MatchState state) {
        UnitSet units = cmd.units();
        if (units.size() == 0) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.INVALID_ARGUMENT);
        }
        RelicStore relics = state.play().relics();
        int id = cmd.relic();
        if (id < 0 || id >= relics.count() || relics.kind(id) != RelicStore.GROUND) {
            return Tally.rejectAll(envelope, kind(), units.size(), RejectReason.UNKNOWN_TARGET);
        }
        double x = relics.a(id) + 0.5;
        double z = relics.c(id) + 0.5;
        OrderQueues orders = state.orders();
        Tally tally = new Tally();
        for (int k = 0; k < units.size(); k++) {
            int handle = units.get(k);
            RejectReason reason = Ownership.check(envelope.issuer(), handle, state);
            if (reason != null) {
                tally.reject(reason);
                continue;
            }
            int i = Handle.index(handle);
            if (!Relics.mayCarry(state, i)) {
                tally.reject(RejectReason.UNSUPPORTED);
                continue;
            }
            if (relics.carriedBy(handle) >= 0) {
                tally.reject(RejectReason.INVALID_ARGUMENT);
                continue;
            }
            int before = orders.size(i);
            boolean joined = switch (cmd.mode()) {
                case REPLACE -> {
                    orders.replace(i, OrderKind.PICK_UP, x, z, 0, id);
                    yield true;
                }
                case QUEUE -> orders.queue(i, OrderKind.PICK_UP, x, z, 0, id);
                case PUSH_FRONT -> orders.pushFront(i, OrderKind.PICK_UP, x, z, 0, id);
            };
            if (!joined) {
                tally.reject(RejectReason.QUEUE_FULL);
                continue;
            }
            if (cmd.mode() != QueueMode.QUEUE || before == 0) {
                state.bus().publish(new OrderReceived(handle));
            }
            tally.accept();
        }
        return tally.result(envelope, kind());
    }
}
