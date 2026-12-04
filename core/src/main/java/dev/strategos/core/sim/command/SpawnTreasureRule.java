package dev.strategos.core.sim.command;

import dev.strategos.core.protocol.CommandKind;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnTreasure;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.build.Placing;
import dev.strategos.core.sim.econ.TreasureTemplate;

/** Only an administrator can create a pile, and only in an unoccupied match column. */
final class SpawnTreasureRule implements CommandRule<SpawnTreasure> {
    @Override
    public CommandKind<SpawnTreasure> kind() {
        return CommandKinds.SPAWN_TREASURE;
    }

    @Override
    public CommandResult apply(CommandEnvelope envelope, SpawnTreasure spawn, MatchState state) {
        if (!envelope.issuer().isAdmin()) return Tally.rejectAll(envelope, kind(), 0, RejectReason.NOT_PERMITTED);
        var bounds = state.config().bounds();
        if (!bounds.contains(spawn.x(), spawn.z()) || spawn.y() < bounds.minY() || spawn.y() > bounds.maxY()) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.OUT_OF_BOUNDS);
        }
        if (state.templates().byId(spawn.template()) == null) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.UNKNOWN_TEMPLATE);
        }
        var yield = TreasureTemplate.resolve(
                state.templates(), state.config().rules().economy(), spawn.template());
        if (yield == null) return Tally.rejectAll(envelope, kind(), 0, RejectReason.UNSUPPORTED);
        var store = state.play().treasures();
        if (store.full()) return Tally.rejectAll(envelope, kind(), 0, RejectReason.LIMIT);
        int x = spawn.x();
        int z = spawn.z();
        if (store.occupied(x, z)
                || state.footprintAt(x, z)
                || !state.supportsMarker(x, spawn.y(), z)
                || state.nodes().occupiesColumn(x, z)
                || Placing.buildingAt(state, x, z)) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.BLOCKED);
        }
        state.outputs().add(store.spawn(spawn, yield).marker());
        return Tally.acceptAll(envelope, kind(), 0);
    }
}
