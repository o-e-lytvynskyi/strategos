package dev.strategos.mod.server.world;

import dev.strategos.core.shared.MatchId;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.mod.registry.ModTickets;
import dev.strategos.mod.server.match.MatchSpace;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

/**
 * Policy for an open-world area match (MAP-06, M13 §2.1, §2.6, ADR-0034): holds no chunk tickets over the area's
 * space ({@link #holdsTickets()} is false), places a single non-ticking forced chunk ({@code TicketController#forceChunk})
 * at the area's anchor chunk while the match runs so a player-less level keeps ticking entities (ServerLevel.java:395),
 * removes it on pause and release, and never touches any {@code GameRules}.
 */
public final class OpenWorldPolicy implements SpacePolicy {
    public static final OpenWorldPolicy INSTANCE = new OpenWorldPolicy();

    private OpenWorldPolicy() {}

    @Override
    public boolean holdsTickets() {
        return false;
    }

    @Override
    public void prepare(ServerLevel level, MatchId id, MatchSpace space) {
        setLevelAlive(level, id, space, true);
    }

    @Override
    public void release(ServerLevel level, MatchId id, MatchSpace space) {
        setLevelAlive(level, id, space, false);
        // the follow tickets are the runtime's: MatchRegistry releases them when the match pauses, ends or is disposed
    }

    @Override
    public void onPause(ServerLevel level, MatchId id, MatchSpace space) {
        setLevelAlive(level, id, space, false);
    }

    @Override
    public void onResume(ServerLevel level, MatchId id, MatchSpace space) {
        setLevelAlive(level, id, space, true);
    }

    /** First chunk inside {@code space}'s mask in ascending {@code (cx, cz)} order, or {@link MatchSpace#minChunk()}. */
    public static ChunkPos anchorChunk(MatchSpace space) {
        ChunkMask mask = space.mask();
        if (mask == null) {
            return space.minChunk();
        }
        int ox = space.origin().getX() >> 4;
        int oz = space.origin().getZ() >> 4;
        for (int cx = 0; cx < mask.chunksX(); cx++) {
            for (int cz = 0; cz < mask.chunksZ(); cz++) {
                if (mask.contains(cx, cz)) {
                    return new ChunkPos(ox + cx, oz + cz);
                }
            }
        }
        return space.minChunk();
    }

    private static void setLevelAlive(ServerLevel level, MatchId id, MatchSpace space, boolean add) {
        ChunkPos anchor = anchorChunk(space);
        ModTickets.MATCH.forceChunk(level, ArenaTickets.owner(id), anchor.x, anchor.z, add, false);
    }
}
