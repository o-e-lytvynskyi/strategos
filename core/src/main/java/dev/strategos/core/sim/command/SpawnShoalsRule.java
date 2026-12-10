package dev.strategos.core.sim.command;

import dev.strategos.core.protocol.CommandKind;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnShoals;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.econ.Shoals;

/**
 * SpawnShoals (UNIT-08, T22), admin only: a fish shoal on each named column. Refused with {@link
 * RejectReason#INVALID_ARGUMENT} only when malformed: it names none, or an amount outside 1 to {@link
 * SpawnShoals#MAX_AMOUNT}. Map content never refuses it: a column named twice, outside the match or holding no naval
 * cell is skipped with a debug line, an economy with no fish places none, and a warning counts the shoals short.
 */
final class SpawnShoalsRule implements CommandRule<SpawnShoals> {
    @Override
    public CommandKind<SpawnShoals> kind() {
        return CommandKinds.SPAWN_SHOALS;
    }

    @Override
    public CommandResult apply(CommandEnvelope envelope, SpawnShoals cmd, MatchState state) {
        if (!envelope.issuer().isAdmin()) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.NOT_PERMITTED);
        }
        if (cmd.cells().isEmpty() || cmd.amount() < 1 || cmd.amount() > SpawnShoals.MAX_AMOUNT) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.INVALID_ARGUMENT);
        }
        int minY = state.config().bounds().minY();
        int placed = 0;
        java.util.TreeSet<Long> seen = new java.util.TreeSet<>();
        for (SpawnShoals.Cell c : cmd.cells()) {
            // a start command never refuses on a map's content: what cannot hold a shoal is skipped and logged
            if (!seen.add(((long) c.x() << 32) | (c.z() & 0xFFFFFFFFL))) {
                state.log().debug(state.tick(), "shoals: column ({}, {}) named twice, skipped", c.x(), c.z());
            } else if (c.x() >= 0
                    && c.z() >= 0
                    && c.x() < state.config().bounds().sizeX()
                    && c.z() < state.config().bounds().sizeZ()
                    && !state.openWaterAt(c.x(), c.z())) {
                state.log()
                        .debug(
                                state.tick(),
                                "shoals: column ({}, {}) is no water a ship floats on, skipped",
                                c.x(),
                                c.z());
            } else if (Shoals.spawn(state, c.x(), minY + c.y(), c.z(), cmd.amount()) != 0) {
                placed++;
            }
        }
        if (placed < cmd.cells().size()) {
            state.log()
                    .warn(
                            state.tick(),
                            "shoals: {} of {} wanted found a place",
                            placed,
                            cmd.cells().size());
        }
        return Tally.acceptAll(envelope, kind(), 0);
    }
}
