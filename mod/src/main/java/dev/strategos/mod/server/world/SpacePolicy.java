package dev.strategos.mod.server.world;

import dev.strategos.core.shared.MatchId;
import dev.strategos.mod.server.match.MatchSource;
import dev.strategos.mod.server.match.MatchSpace;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * What a match's space assumes of the world around it (MAP-06, M13 §2.1, ADR-0034): whether it holds chunks loaded,
 * and what it does to the world when it starts, pauses, resumes, and is disposed. One policy a match; the registry asks
 * it instead of asking which kind of world it is in. {@link ArenaPolicy} holds the arena's assumptions, {@link
 * RegionPolicy} M0's development match in any world, and {@link OpenWorldPolicy} an open-world area.
 */
public interface SpacePolicy {
    /** Whether the match holds chunk tickets over its space from its creation to its disposal. */
    boolean holdsTickets();

    /** The match's space is reserved: what the world needs before its terrain is read. */
    void prepare(ServerLevel level, MatchId id, MatchSpace space);

    /** The match is disposed: what {@link #prepare} did is undone. */
    void release(ServerLevel level, MatchId id, MatchSpace space);

    /** The match paused or ended: temporary runtime tickets (such as the level-alive ticket) are removed. */
    default void onPause(ServerLevel level, MatchId id, MatchSpace space) {}

    /** The match resumed: temporary runtime tickets are re-placed. */
    default void onResume(ServerLevel level, MatchId id, MatchSpace space) {}

    /**
     * The policy of a match in {@code space}: {@link OpenWorldPolicy} for any masked area space, {@link ArenaPolicy}
     * for an arena match or a non-area map package, {@link RegionPolicy} otherwise.
     */
    static SpacePolicy of(MinecraftServer server, MatchSpace space, MatchSource source, boolean onMap) {
        if (space.mask() != null) {
            return OpenWorldPolicy.INSTANCE;
        }
        return onMap || ArenaPolicy.governs(server, space, source) ? ArenaPolicy.INSTANCE : RegionPolicy.INSTANCE;
    }
}
