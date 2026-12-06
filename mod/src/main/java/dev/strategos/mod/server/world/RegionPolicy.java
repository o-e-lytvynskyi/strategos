package dev.strategos.mod.server.world;

import dev.strategos.core.shared.MatchId;
import dev.strategos.mod.server.match.MatchSpace;
import net.minecraft.server.level.ServerLevel;

/**
 * M0's development match in any world (04 §3.1, {@code /strategos match create} outside an arena): a region of the level
 * taken as it is, with no tickets of its own; the chunks stay loaded while the player who made it stands there.
 */
public final class RegionPolicy implements SpacePolicy {
    public static final RegionPolicy INSTANCE = new RegionPolicy();

    private RegionPolicy() {}

    @Override
    public boolean holdsTickets() {
        return false;
    }

    @Override
    public void prepare(ServerLevel level, MatchId id, MatchSpace space) {}

    @Override
    public void release(ServerLevel level, MatchId id, MatchSpace space) {}
}
