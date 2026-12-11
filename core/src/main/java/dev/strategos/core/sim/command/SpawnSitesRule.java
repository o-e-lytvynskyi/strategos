package dev.strategos.core.sim.command;

import dev.strategos.core.protocol.CommandKind;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnSites;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.victory.SiteStore;
import dev.strategos.core.sim.victory.Sites;
import java.util.ArrayList;
import java.util.List;

/**
 * SpawnSites (MATCH-15, T13), admin only: the match's sacred sites, on the named columns where a pad fits and then where
 * the seed puts the rest ({@link Sites#place}). Refused with {@link RejectReason#LIMIT} when the match already holds
 * sites or the request would take it past {@link SiteStore#MAX}, so a start is done once. Placement never refuses:
 * a map with no room for them all gets the ones that fit (none, at worst) and a warning, and the match starts.
 */
final class SpawnSitesRule implements CommandRule<SpawnSites> {
    @Override
    public CommandKind<SpawnSites> kind() {
        return CommandKinds.SPAWN_SITES;
    }

    @Override
    public CommandResult apply(CommandEnvelope envelope, SpawnSites cmd, MatchState state) {
        if (!envelope.issuer().isAdmin()) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.NOT_PERMITTED);
        }
        long wanted = (long) cmd.cells().size() + cmd.seeded();
        if (cmd.seeded() < 0 || wanted == 0) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.INVALID_ARGUMENT);
        }
        SiteStore sites = state.play().sites();
        if (!sites.empty() || wanted > SiteStore.MAX) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.LIMIT);
        }
        List<int[]> cells = new ArrayList<>(cmd.cells().size());
        for (SpawnSites.Cell c : cmd.cells()) {
            cells.add(new int[] {c.x(), c.z()});
        }
        int placed = Sites.place(state, cells, cmd.seeded());
        if (placed < wanted) {
            state.log().warn(state.tick(), "sites: {} of {} wanted found a place", placed, wanted);
        }
        return Tally.acceptAll(envelope, kind(), 0);
    }
}
