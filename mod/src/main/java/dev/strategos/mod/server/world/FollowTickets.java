package dev.strategos.mod.server.world;

import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.mod.server.match.MatchSpace;
import java.util.Comparator;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

/**
 * The follow tickets of open-world matches (CORE-09, M13 §2.6): for each page the core wants as the next of a group that
 * travels across summary pages ({@code PageWanted#follow}), the 3 x 3 chunks around the page's chunk are loaded at FULL,
 * not ticking, so that the capture on their load ({@link PageJobs#chunkLoaded}) makes the page resident and the group
 * materialises on it. At most the match's {@code followTickets} pages are held at once ({@link FollowBook}).
 *
 * <p>The level arithmetic (DistanceManager.java:197-202, ChunkLevel.java:58, TickingTracker.java): a region ticket of
 * distance {@code d} has level {@code 33 - d} on its chunk and one more for each chunk away. Level 33 is FULL and does
 * not tick; 32 would already tick blocks and 31 entities. So the ticket of {@code distance 0} on each of the nine
 * chunks, which gives each of them FULL and no more, is placed, and not one ticket of distance 1 on the middle chunk,
 * which would tick it. A ticket of type {@link #TICKET} has a lifespan of {@value #LIFESPAN} ticks
 * (DistanceManager.java:67-84 purges the stale), and is placed again every {@value FollowBook#REPLACE_EVERY} ticks while
 * the want stands, so the lifespan only matters when the match stops being stepped.
 *
 * <p>Pages next to each other share chunks; {@link FollowBook} counts the pages that need each and places a chunk's
 * ticket once, removing it with the last page that needed it.
 *
 * <p>One instance per match (held by its runtime); {@link #release} when the match pauses, ends or is disposed. Server
 * thread only.
 */
public final class FollowTickets {
    /** A follow ticket's lifespan in ticks. */
    static final int LIFESPAN = 100;

    /** The ticket type of a page's chunks. */
    public static final TicketType<ChunkPos> TICKET =
            TicketType.create("strategos:follow", Comparator.comparingLong(ChunkPos::toLong), LIFESPAN);

    private final FollowBook book;
    private final ServerLevel level;
    private final MatchSpace space;
    private final PageJobs pages;
    private final int pagesX;
    private final int pagesZ;
    private long tick;

    /** The follow tickets of a match in {@code space} of {@code level}, whose pages are {@code pages}. */
    public FollowTickets(ServerLevel level, MatchSpace space, PageJobs pages) {
        this.level = level;
        this.space = space;
        this.pages = pages;
        this.pagesX = (space.sizeX() + 15) / 16;
        this.pagesZ = (space.sizeZ() + 15) / 16;
        this.book = new FollowBook(pagesX * pagesZ, this::chunksOf);
    }

    /** Releases every follow ticket: the match paused, ended or was disposed. */
    public void release() {
        book.clear(sink);
    }

    /** The page ({@code px}, {@code pz}) is wanted this tick. */
    public void want(int px, int pz) {
        if (px >= 0 && pz >= 0 && px < pagesX && pz < pagesZ) {
            book.want(pz * pagesX + px);
        }
    }

    /** The core evicted page ({@code px}, {@code pz}); one held is captured again, its chunks staying loaded. */
    public void evicted(int px, int pz) {
        if (px >= 0 && pz >= 0 && px < pagesX && pz < pagesZ) {
            book.evicted(pz * pagesX + px);
        }
    }

    /** Ends match tick {@code tick}: places, replaces and releases the tickets by this tick's wants, up to {@code cap}. */
    public void endTick(long tick, int cap) {
        this.tick = tick;
        book.reconcile(tick, cap, sink);
    }

    /** The pages held, for the match's diagnostics and tests. */
    public int held() {
        return book.held();
    }

    private final FollowBook.Sink sink = new FollowBook.Sink() {
        @Override
        public void placeChunk(long chunk) {
            ChunkPos pos = new ChunkPos(chunk);
            level.getChunkSource().addRegionTicket(TICKET, pos, 0, pos);
        }

        @Override
        public void removeChunk(long chunk) {
            ChunkPos pos = new ChunkPos(chunk);
            level.getChunkSource().removeRegionTicket(TICKET, pos, 0, pos);
        }

        @Override
        public boolean held(int page) {
            int cx = (space.origin().getX() >> 4) + page % pagesX;
            int cz = (space.origin().getZ() >> 4) + page / pagesX;
            if (level.getChunkSource().getChunkNow(cx, cz) == null) {
                return false;
            }
            // accessible: no load event will come to capture the page (it was loaded already, or came back from a
            // lapsed ticket), so it is asked for here
            pages.chunkLoaded(cx, cz, tick);
            return true;
        }
    };

    /** The page's chunk and the eight around it that lie in the space and its mask, as chunk keys. */
    private int chunksOf(int page, long[] out) {
        int px = page % pagesX;
        int pz = page / pagesX;
        ChunkMask mask = space.mask();
        int n = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int x = px + dx;
                int z = pz + dz;
                if (x < 0 || z < 0 || x >= pagesX || z >= pagesZ || (mask != null && !mask.contains(x, z))) {
                    continue;
                }
                out[n++] = ChunkPos.asLong(
                        (space.origin().getX() >> 4) + x, (space.origin().getZ() >> 4) + z);
            }
        }
        return n;
    }
}
