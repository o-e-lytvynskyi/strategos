package dev.strategos.core.sim.move;

import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.EntityStore;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.nav.AbstractTravel;
import dev.strategos.core.sim.nav.CoarseStretch;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.order.OrderKind;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.Arrays;
import java.util.BitSet;
import org.jspecify.annotations.Nullable;

/**
 * Which groups the match follows with tickets (CORE-09, M13 §2.6). Each tick, in the world phase, the groups that hold
 * a coarse stretch with a page the core does not hold on it are ranked, and the first {@code followTickets} of them
 * get one want each, for the next such page on the way of their foremost member. A blocked group, one with a unit that
 * waits for its page or was told to leave the stretch, needs its page now and goes first; then attack orders, then the
 * larger group, then the lower id. A group whose page another group was granted this tick shares it and takes no slot. A group is a formation (its id), the units that share an order's group (its id), or a lone
 * unit (an id after all of those). The rest travel abstractly and want nothing, and a group whose page came back
 * yields its slot to the next one.
 *
 * <p>Nothing is allocated in a steady state: the tables grow to the largest tick's groups and are reused. A match with
 * no stretch held costs one test. Called for a masked match only.
 */
public final class FollowRanking {
    private static final long LONE = 1L << 32;

    private final Long2IntOpenHashMap index = new Long2IntOpenHashMap();
    private long[] id = new long[16];
    private int[] size = new int[16];
    private boolean[] attack = new boolean[16];
    private boolean[] blocked = new boolean[16];
    private int[] score = new int[16];
    private int[] page = new int[16];
    private boolean[] taken = new boolean[16];
    private final BitSet grantedPages = new BitSet();
    private int groups;

    // per unit, so a tick costs a comparison and not a scan of the stretch: the page found, and what it was found for
    private int[] cachePage = new int[0];
    private SurfaceGrid[] cacheGrid = new SurfaceGrid[0];
    private int[] cacheKey = new int[0];
    private @Nullable CoarseStretch[] cacheStretch = new CoarseStretch[0];

    public FollowRanking() {
        index.defaultReturnValue(-1);
    }

    /** The groups of this tick ranked, and the pages of the first {@code followTickets} of them wanted as follow wants. */
    public void rank(MatchState s) {
        AbstractTravel travel = s.abstractTravel();
        int cap = s.config().rules().followTickets();
        groups = 0;
        if (travel.empty()) {
            return;
        }
        gather(s, travel);
        if (groups == 0) {
            return;
        }
        Arrays.fill(taken, 0, groups, false);
        grantedPages.clear();
        int slots = cap;
        while (slots > 0) {
            int best = -1;
            for (int g = 0; g < groups; g++) {
                if (!taken[g] && (best < 0 || before(g, best))) {
                    best = g;
                }
            }
            if (best < 0) {
                break;
            }
            taken[best] = true;
            if (!grantedPages.get(page[best])) { // a page already granted this tick is shared, not paid for again
                grantedPages.set(page[best]);
                s.followPage(page[best]);
                slots--;
            }
        }
    }

    /** How many groups the last {@link #rank} ranked. */
    public int groups() {
        return groups;
    }

    /** Group {@code g}'s id as of the last {@link #rank}. */
    public long groupId(int g) {
        return id[g];
    }

    /** How many of group {@code g}'s units still have a page to wait for. */
    public int groupSize(int g) {
        return size[g];
    }

    public boolean groupAttack(int g) {
        return attack[g];
    }

    /** Whether group {@code g} has a unit that waits for its page or was told to leave the stretch. */
    public boolean groupBlocked(int g) {
        return blocked[g];
    }

    /** The page group {@code g} wants. */
    public int groupPage(int g) {
        return page[g];
    }

    /** Whether group {@code g} got a want in the last {@link #rank}. */
    public boolean granted(int g) {
        return taken[g];
    }

    /** Whether group {@code a} goes before {@code b}: blocked, then attack, then larger, then the lower id. */
    private boolean before(int a, int b) {
        if (blocked[a] != blocked[b]) {
            return blocked[a];
        }
        if (attack[a] != attack[b]) {
            return attack[a];
        }
        if (size[a] != size[b]) {
            return size[a] > size[b];
        }
        return id[a] < id[b];
    }

    private void gather(MatchState s, AbstractTravel travel) {
        index.clear();
        EntityStore entities = s.entities();
        int high = entities.highWater();
        for (int i = 0; i < high; i++) {
            if (!travel.has(i) || !entities.aliveAt(i) || entities.handleAt(i) != travel.owner(i)) {
                continue;
            }
            SurfaceGrid grid = s.surfacesFor(i);
            int wanted = pageWanted(s, travel, grid, i);
            if (wanted < 0) {
                continue;
            }
            int kind = s.orders().kind(i);
            long key = groupId(s, i, kind);
            int g = index.get(key);
            if (g < 0) {
                g = groups++;
                grow(g + 1);
                index.put(key, g);
                id[g] = key;
                size[g] = 0;
                attack[g] = false;
                blocked[g] = false;
                score[g] = -1;
            }
            size[g]++;
            attack[g] |= kind == OrderKind.ATTACK || kind == OrderKind.ATTACK_MOVE;
            boolean stuck = travel.waiting(i) || travel.redirect(i);
            blocked[g] |= stuck;
            int mine = stuck ? Integer.MAX_VALUE : progress(travel, i);
            if (mine > score[g]) { // the foremost member's page: the group's front is where terrain is wanted
                score[g] = mine;
                page[g] = wanted;
            }
        }
    }

    /**
     * The page unit {@code i} needs next, or -1: the one it stands on when told to leave, else the stretch's next. Found
     * again only when the unit's place on its stretch, its stretch or the grid (a new one each time pages come or go) changed.
     */
    @SuppressWarnings("ReferenceEquality") // the stretch and the grid are compared by identity: a new one is a change
    private int pageWanted(MatchState s, AbstractTravel travel, SurfaceGrid grid, int i) {
        if (i >= cachePage.length) {
            int n = Math.max(i + 1, cachePage.length * 2);
            cachePage = Arrays.copyOf(cachePage, n);
            cacheGrid = Arrays.copyOf(cacheGrid, n);
            cacheKey = Arrays.copyOf(cacheKey, n);
            cacheStretch = Arrays.copyOf(cacheStretch, n);
        }
        int key = (travel.active(i) ? travel.leg(i) + 1 : 0) << 2
                | (travel.waiting(i) ? 2 : 0)
                | (travel.redirect(i) ? 1 : 0);
        CoarseStretch stretch = travel.stretchOf(i);
        if (cacheStretch[i] == stretch && cacheGrid[i] == grid && cacheKey[i] == key) {
            return cachePage[i];
        }
        int found;
        if (travel.redirect(i)) {
            int px = (int) Math.floor(s.motion().x(i)) >> 4;
            int pz = (int) Math.floor(s.motion().z(i)) >> 4;
            found = grid.resident(px, pz) ? -1 : pz * grid.pagesX() + px;
        } else {
            found = travel.nextNonResident(i, grid);
        }
        cacheStretch[i] = stretch;
        cacheGrid[i] = grid;
        cacheKey[i] = key;
        cachePage[i] = found;
        return found;
    }

    /** How far along its stretch a unit is: 0 while pending, then its leg plus one (the last portal is the foremost). */
    private static int progress(AbstractTravel travel, int i) {
        return travel.active(i) ? travel.leg(i) + 1 : 0;
    }

    private long groupId(MatchState s, int i, int kind) {
        if (kind == OrderKind.FORMATION) {
            return s.orders().target(i); // a formation's id comes from the same counter as an order group's
        }
        int group = s.orders().group(i);
        return group != 0 ? group : LONE + Handle.index(s.entities().handleAt(i));
    }

    private void grow(int n) {
        if (n <= id.length) {
            return;
        }
        int m = Math.max(n, id.length * 2);
        id = Arrays.copyOf(id, m);
        size = Arrays.copyOf(size, m);
        attack = Arrays.copyOf(attack, m);
        blocked = Arrays.copyOf(blocked, m);
        score = Arrays.copyOf(score, m);
        page = Arrays.copyOf(page, m);
        taken = Arrays.copyOf(taken, m);
    }
}
