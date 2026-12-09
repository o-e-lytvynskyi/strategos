package dev.strategos.core.sim.command;

import dev.strategos.core.protocol.CommandKind;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnRelics;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.victory.RelicStore;
import dev.strategos.core.sim.victory.Relics;
import java.util.ArrayList;
import java.util.List;

/**
 * SpawnRelics (MATCH-10, T12), admin only: the match's relics, on the named columns that are land and then where the
 * seed puts the rest ({@link Relics#place}). Refused with {@link RejectReason#LIMIT} when the match already holds
 * relics or the request would take it past {@link RelicStore#MAX}, so a start is done once. Placement never refuses:
 * a map with no room for them all gets the ones that fit (none, at worst) and a warning, and the match starts.
 */
final class SpawnRelicsRule implements CommandRule<SpawnRelics> {
    @Override
    public CommandKind<SpawnRelics> kind() {
        return CommandKinds.SPAWN_RELICS;
    }

    @Override
    public CommandResult apply(CommandEnvelope envelope, SpawnRelics cmd, MatchState state) {
        if (!envelope.issuer().isAdmin()) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.NOT_PERMITTED);
        }
        long wanted = (long) cmd.cells().size() + cmd.seeded();
        if (cmd.seeded() < 0 || wanted == 0) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.INVALID_ARGUMENT);
        }
        RelicStore relics = state.play().relics();
        if (!relics.empty() || wanted > RelicStore.MAX) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.LIMIT);
        }
        List<int[]> cells = new ArrayList<>(cmd.cells().size());
        for (SpawnRelics.Cell c : cmd.cells()) {
            cells.add(new int[] {c.x(), c.z()});
        }
        int placed = Relics.place(state, cells, cmd.seeded());
        if (placed < wanted) {
            state.log().warn(state.tick(), "relics: {} of {} wanted found a place", placed, wanted);
        }
        return Tally.acceptAll(envelope, kind(), 0);
    }
}
