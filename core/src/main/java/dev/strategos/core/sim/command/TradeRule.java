package dev.strategos.core.sim.command;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.MarketRules;
import dev.strategos.core.protocol.CommandKind;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.Trade;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.OrderReceived;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.econ.Dropsites;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.order.OrderQueues;
import dev.strategos.core.sim.trade.Markets;

/**
 * Trade (ECO-13, M14 T17): each owned living trader of the selection takes up a route between its home market, the
 * finished market of its faction nearest to it among those at least {@code Gains.MIN_DISTANCE} blocks from the far
 * market (a better rule than "the nearest", which would send a trader standing at the far market nowhere), and the far
 * market, a finished market of its faction or an ally's. The order replaces the unit's others (or queues behind them, as the command's mode says) and goes on until
 * another order, a death or a market's loss ends it. Refused for the whole command with {@code INVALID_ARGUMENT} for an
 * empty set, {@code UNKNOWN_TARGET} for no such building and {@code UNSUPPORTED} for one that is no finished market;
 * per unit with the unit's usual refusals, {@code NOT_PERMITTED} for a unit that is no trader, {@code NOT_OWNER} when the
 * far market is neither its faction's nor an ally's, {@code REQUIREMENTS} when its faction has no finished market to
 * start from and {@code TOO_CLOSE} when each of them is under 32 blocks from the far one (the far market itself
 * included).
 */
final class TradeRule implements CommandRule<Trade> {
    @Override
    public CommandKind<Trade> kind() {
        return CommandKinds.TRADE;
    }

    @Override
    public CommandResult apply(CommandEnvelope envelope, Trade trade, MatchState state) {
        UnitSet units = trade.units();
        if (units.size() == 0) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.INVALID_ARGUMENT);
        }
        int far = trade.market();
        if (!BuildingStore.isBuilding(far)
                || !state.buildings().alive(far)
                || (Ownership.enforcesTargetVisibility(state)
                        && !Ownership.buildingVisible(envelope.issuer(), far, state))) {
            return Tally.rejectAll(envelope, kind(), units.size(), RejectReason.UNKNOWN_TARGET);
        }
        if (state.buildings().state(far) != BuildingStore.COMPLETE
                || !MarketRules.isMarket(state.templates(), state.buildings().template(far))) {
            return Tally.rejectAll(envelope, kind(), units.size(), RejectReason.UNSUPPORTED);
        }
        Footprint farAt = state.footprintOf(far);
        Tally tally = new Tally();
        for (int k = 0; k < units.size(); k++) {
            int unit = units.get(k);
            RejectReason reason = Ownership.check(envelope.issuer(), unit, state);
            if (reason != null) {
                tally.reject(reason);
                continue;
            }
            int i = Handle.index(unit);
            int faction = state.identity().faction(i);
            if (!state.templates()
                    .byIndex(state.identity().templateIndex(i))
                    .classes()
                    .contains(Markets.TRADER)) {
                tally.reject(RejectReason.NOT_PERMITTED);
            } else if (!Markets.usable(state, faction, far)) {
                tally.reject(RejectReason.NOT_OWNER);
            } else {
                int home = Markets.home(
                        state, faction, state.motion().x(i), state.motion().z(i), farAt);
                if (home == Markets.NO_MARKET) {
                    tally.reject(RejectReason.REQUIREMENTS);
                } else if (home == Markets.TOO_NEAR) {
                    tally.reject(RejectReason.TOO_CLOSE);
                } else {
                    double[] door = Dropsites.dropPoint(
                            state, far, state.motion().x(i), state.motion().z(i));
                    OrderQueues orders = state.orders();
                    int before = orders.size(i);
                    boolean joined = switch (trade.mode()) {
                        case REPLACE -> {
                            orders.replace(i, OrderKind.TRADE, door[0], door[1], 0, home, far);
                            yield true;
                        }
                        case QUEUE -> orders.queue(i, OrderKind.TRADE, door[0], door[1], 0, home, far);
                        case PUSH_FRONT -> orders.pushFront(i, OrderKind.TRADE, door[0], door[1], 0, home, far);
                    };
                    if (!joined) {
                        tally.reject(RejectReason.QUEUE_FULL);
                        continue;
                    }
                    if (trade.mode() != QueueMode.QUEUE || before == 0) {
                        state.bus().publish(new OrderReceived(unit));
                    }
                    tally.accept();
                }
            }
        }
        return tally.result(envelope, kind());
    }
}
