package dev.strategos.mod.server.match;

import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.WorldEffect;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.List;
import net.minecraft.core.BlockPos;

/**
 * Where a match's sacred-site beacons stand (MATCH-15), for the protection events, which must know a beacon without
 * reading the world. Read from the core's world claims, which are rebuilt per call: so nothing is read in a match
 * without sites, the answer is kept once a beacon exists (sites never move), and while sites exist but no beacon was
 * found the claims are read again at most once a second.
 *
 * <p>The cache is filled once and never refreshed: sites are made only at the start (SpawnSitesRule refuses a second
 * command with LIMIT). If sites are ever added later, the cache must be dropped on that command (a new site would
 * otherwise be unprotected from use and from placing above it).
 */
final class SiteBeacons {
    private static final String BEACON = "minecraft:beacon";
    static final long RETRY_TICKS = 20;

    /** What the lookup needs of a match: a seam, so the rule runs without a server. */
    interface Source {
        /** How many sites the match holds (cheap). */
        int siteCount();

        /** The match's world claims (rebuilt on every call). */
        List<WorldEffect> claims();

        long tick();
    }

    private final LongOpenHashSet cells = new LongOpenHashSet();
    private long builtAt = Long.MIN_VALUE;

    /** Whether world position {@code pos} is the beacon of one of {@code rt}'s sites. */
    boolean isBeacon(MatchRuntime rt, BlockPos pos) {
        MatchCore core = rt.core();
        if (core == null) {
            return false;
        }
        return isBeacon(
                new Source() {
                    @Override
                    public int siteCount() {
                        return core.queries().siteCount();
                    }

                    @Override
                    public List<WorldEffect> claims() {
                        return core.queries().worldClaims();
                    }

                    @Override
                    public long tick() {
                        return core.queries().tick();
                    }
                },
                rt.space().origin(),
                pos);
    }

    boolean isBeacon(Source source, BlockPos origin, BlockPos pos) {
        if (cells.isEmpty() && source.siteCount() > 0) {
            long now = source.tick();
            if (builtAt == Long.MIN_VALUE || now - builtAt >= RETRY_TICKS) {
                builtAt = now;
                for (WorldEffect e : source.claims()) {
                    if (e.state().equals(BEACON)) {
                        cells.add(new BlockPos(origin.getX() + e.x(), e.y(), origin.getZ() + e.z()).asLong());
                    }
                }
            }
        }
        return cells.contains(pos.asLong());
    }
}
