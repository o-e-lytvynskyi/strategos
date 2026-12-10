package dev.strategos.core.sim.command;

import dev.strategos.core.protocol.AttackGround;
import dev.strategos.core.protocol.CommandKind;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.OrderReceived;
import dev.strategos.core.sim.combat.Engagement;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.order.OrderQueues;
import java.util.List;

/**
 * AttackGround (CMB-15): each owned ranged unit bombards the ground cell ({@code x}, {@code y}, {@code z}),
 * refusing non-ranged units as {@link RejectReason#UNSUPPORTED} and targets nearer than {@code minRange} as
 * {@link RejectReason#BELOW_MIN_RANGE}.
 */
final class AttackGroundRule implements CommandRule<AttackGround> {
    @Override
    public CommandKind<AttackGround> kind() {
        return CommandKinds.ATTACK_GROUND;
    }

    @Override
    public CommandResult apply(CommandEnvelope envelope, AttackGround cmd, MatchState state) {
        UnitSet units = cmd.units();
        if (units.size() == 0) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.INVALID_ARGUMENT);
        }
        MatchBounds bounds = state.config().bounds();
        double tx = cmd.x() + 0.5;
        double tz = cmd.z() + 0.5;
        if (!bounds.contains(tx, tz) || cmd.y() < bounds.minY() || cmd.y() > bounds.maxY()) {
            return Tally.rejectAll(envelope, kind(), units.size(), RejectReason.OUT_OF_BOUNDS);
        }
        OrderQueues orders = state.orders();
        List<Vec2d> cell = List.of(new Vec2d(tx, tz)); // the order's place is the approach point; the cell stays here
        Tally tally = new Tally();
        for (int k = 0; k < units.size(); k++) {
            int handle = units.get(k);
            RejectReason reason = Ownership.check(envelope.issuer(), handle, state);
            if (reason != null) {
                tally.reject(reason);
                continue;
            }
            int i = Handle.index(handle);
            if (!state.stats().canRanged(i)) {
                tally.reject(RejectReason.UNSUPPORTED);
                continue;
            }
            double minRange = state.stats().deploy().minRange(i);
            if (minRange > 0 && Engagement.cellGap(state, i, tx, tz) < minRange - 1e-9) {
                tally.reject(RejectReason.BELOW_MIN_RANGE);
                continue;
            }
            int before = orders.size(i);
            boolean joined = switch (cmd.mode()) {
                case REPLACE -> {
                    orders.replace(i, OrderKind.ATTACK_GROUND, tx, tz, 0, cmd.y(), 0, cell);
                    yield true;
                }
                case QUEUE -> orders.queue(i, OrderKind.ATTACK_GROUND, tx, tz, 0, cmd.y(), 0, cell);
                case PUSH_FRONT -> orders.pushFront(i, OrderKind.ATTACK_GROUND, tx, tz, 0, cmd.y(), 0, cell);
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
