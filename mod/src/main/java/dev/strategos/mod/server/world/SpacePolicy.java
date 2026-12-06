package dev.strategos.mod.server.world;

import dev.strategos.core.shared.MatchId;
import dev.strategos.mod.server.match.MatchSource;
import dev.strategos.mod.server.match.MatchSpace;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * What a match's space assumes of the world around it (MAP-06, M13 §2.1, ADR-0034): whether it holds chunks loaded,
 * and what it does to the world when it starts and when it is disposed. One policy a match; the registry asks it
 * instead of asking which kind of world it is in. {@link ArenaPolicy} holds the arena's assumptions, {@link
 * RegionPolicy} M0's development match in any world; M13 T9 adds the open world's.
 */
public interface SpacePolicy {
    /** Whether the match holds chunk tickets over its space from its creation to its disposal. */
    boolean holdsTickets();

    /** The match's space is reserved: what the world needs before its terrain is read. */
    void prepare(ServerLevel level, MatchId id, MatchSpace space);

    /** The match is disposed: what {@link #prepare} did is undone. */
    void release(ServerLevel level, MatchId id, MatchSpace space);

    /**
     * The policy of a match in {@code space}: the arena's for one a player made in an arena world and for one on a map
     * package (both hold their whole space loaded), M0's otherwise.
     */
    static SpacePolicy of(MinecraftServer server, MatchSpace space, MatchSource source, boolean onMap) {
        return onMap || ArenaPolicy.governs(server, space, source) ? ArenaPolicy.INSTANCE : RegionPolicy.INSTANCE;
    }
}
