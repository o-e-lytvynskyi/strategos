package dev.strategos.core.sim.victory;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.MatchBounds;
import java.util.ArrayList;
import java.util.List;

/**
 * The sacred sites of a match (MATCH-15, M14 T13): where each stands (the column of its beacon and the block it stands
 * on), who owns it, and the claim being made on it. A site's id is its place in the order the sites were made and
 * never changes. A claim is {@code points} toward {@code claimant}; {@link Sites} moves them. Empty while the match has
 * no sites, so such a match saves and hashes as before.
 */
public final class SiteStore {
    /** The owner or claimant of a site nobody has taken, or no claim. */
    public static final int NEUTRAL = -1;

    /** Most sites a match holds, as many as {@code rules/victory.json} allows. */
    public static final int MAX = VictoryRules.MAX_SITE_COUNT;

    /** The base's half-width: a site is a 3 by 3 pad of iron around its beacon's column. */
    public static final int REACH = 1;

    /** Most points a saved claim may hold, as many as {@link SiteRules#MAX_POINTS}. */
    private static final int MAX_POINTS = SiteRules.MAX_POINTS;

    /** One site as the store sees it. */
    @CoreApi
    public record Site(int id, int x, int y, int z, int owner, int claimant, int points) {}

    /** One saved site, in id order: its column, its standing level, its owner, its claimant and the claim's points. */
    @CoreApi
    public record Row(int x, int y, int z, int owner, int claimant, int points) {}

    /** The saved sites; empty while there are none. */
    @CoreApi
    public record Saved(List<Row> rows) {
        public static final Saved EMPTY = new Saved(List.of());

        public Saved {
            rows = List.copyOf(rows);
        }
    }

    private final int[] xs = new int[MAX];
    private final int[] ys = new int[MAX];
    private final int[] zs = new int[MAX];
    private final int[] owners = new int[MAX];
    private final int[] claimants = new int[MAX];
    private final int[] points = new int[MAX];
    private int count;

    /** Per-faction unit counts of one site's evaluation: scratch, not saved or hashed. */
    private final int[] near;

    public SiteStore(int factions) {
        this.near = new int[factions];
    }

    public boolean empty() {
        return count == 0;
    }

    public int count() {
        return count;
    }

    /** Site {@code id} as it is now. */
    public Site get(int id) {
        check(id);
        return new Site(id, xs[id], ys[id], zs[id], owners[id], claimants[id], points[id]);
    }

    public int x(int id) {
        check(id);
        return xs[id];
    }

    /** The level the site stands at: its beacon's block, one above the iron pad. */
    public int y(int id) {
        check(id);
        return ys[id];
    }

    public int z(int id) {
        check(id);
        return zs[id];
    }

    /** The faction that owns site {@code id}, or {@link #NEUTRAL}. */
    public int owner(int id) {
        check(id);
        return owners[id];
    }

    /** The faction the points of site {@code id} are toward, or {@link #NEUTRAL} when nobody is claiming it. */
    public int claimant(int id) {
        check(id);
        return claimants[id];
    }

    public int points(int id) {
        check(id);
        return points[id];
    }

    /** A new, neutral site whose beacon stands at column ({@code x}, {@code z}), level {@code y}; its id, or -1 when full. */
    public int add(int x, int y, int z) {
        if (count == MAX) {
            return -1;
        }
        int id = count++;
        xs[id] = x;
        ys[id] = y;
        zs[id] = z;
        owners[id] = NEUTRAL;
        claimants[id] = NEUTRAL;
        points[id] = 0;
        return id;
    }

    /** Site {@code id} is now {@code owner}'s ({@link #NEUTRAL} for none) and nobody is claiming it. */
    public void setOwner(int id, int owner) {
        check(id);
        owners[id] = owner;
        claimants[id] = NEUTRAL;
        points[id] = 0;
    }

    /** The claim on site {@code id}: {@code points} toward {@code claimant}. */
    public void setClaim(int id, int claimant, int points) {
        check(id);
        claimants[id] = points == 0 ? NEUTRAL : claimant;
        this.points[id] = points;
    }

    /** Whether column ({@code x}, {@code z}) lies on a site's pad; one pass over the sites, and at once false with none. */
    public boolean occupies(int x, int z) {
        for (int id = 0; id < count; id++) {
            if (Math.abs(xs[id] - x) <= REACH && Math.abs(zs[id] - z) <= REACH) {
                return true;
            }
        }
        return false;
    }

    /**
     * The faction that owns every site, or {@link #NEUTRAL} when a site is neutral or the owners differ (or there are
     * no sites). One faction must own them all: allies who split the sites do not hold them together, although capture
     * counts allies as one side (the same rule as relics).
     */
    public int holder() {
        if (count == 0) {
            return NEUTRAL;
        }
        int faction = owners[0];
        for (int id = 1; id < count && faction != NEUTRAL; id++) {
            if (owners[id] != faction) {
                return NEUTRAL;
            }
        }
        return faction;
    }

    /** The scratch row of per-faction counts of one evaluation, zeroed; at most as long as the match has factions. */
    int[] clearedCounts() {
        java.util.Arrays.fill(near, 0);
        return near;
    }

    /** Folds the sites into {@code h}; returns {@code h} untouched while {@link #empty()}. */
    public long mix(long h) {
        if (count == 0) {
            return h;
        }
        h = Hasher.mix(h, 0x53495445L);
        h = Hasher.mix(h, count);
        for (int id = 0; id < count; id++) {
            h = Hasher.mix(h, xs[id]);
            h = Hasher.mix(h, ys[id]);
            h = Hasher.mix(h, zs[id]);
            h = Hasher.mix(h, owners[id]);
            h = Hasher.mix(h, claimants[id]);
            h = Hasher.mix(h, points[id]);
        }
        return h;
    }

    /** Snapshot form: {@link Saved#EMPTY} while there are no sites. */
    public Saved save() {
        if (count == 0) {
            return Saved.EMPTY;
        }
        List<Row> rows = new ArrayList<>(count);
        for (int id = 0; id < count; id++) {
            rows.add(new Row(xs[id], ys[id], zs[id], owners[id], claimants[id], points[id]));
        }
        return new Saved(rows);
    }

    /**
     * Restores the sites, strictly: a pad inside {@code bounds}, an owner and a claimant a faction of the match or
     * neutral, a claim with points exactly when it has a claimant, and no two pads over each other.
     */
    public void restore(Saved saved, int factions, MatchBounds bounds) {
        if (saved.rows().size() > MAX) {
            throw new IllegalArgumentException(
                    "a snapshot holds " + saved.rows().size() + " sites, over " + MAX);
        }
        count = 0;
        for (Row row : saved.rows()) {
            int id = count;
            if (!bounds.contains(row.x() - REACH + 0.5, row.z() - REACH + 0.5)
                    || !bounds.contains(row.x() + REACH + 0.5, row.z() + REACH + 0.5)) {
                throw new IllegalArgumentException("site " + id + " lies outside the match");
            }
            if (row.owner() < NEUTRAL || row.owner() >= factions) {
                throw new IllegalArgumentException("site " + id + " is owned by faction " + row.owner());
            }
            if (row.claimant() < NEUTRAL || row.claimant() >= factions) {
                throw new IllegalArgumentException("site " + id + " is claimed by faction " + row.claimant());
            }
            if (row.points() < 0 || row.points() > MAX_POINTS || (row.points() == 0) != (row.claimant() == NEUTRAL)) {
                throw new IllegalArgumentException("site " + id + " holds " + row.points() + " points");
            }
            for (int other = 0; other < id; other++) {
                if (Math.abs(xs[other] - row.x()) <= 2 * REACH && Math.abs(zs[other] - row.z()) <= 2 * REACH) {
                    throw new IllegalArgumentException("site " + id + " overlaps site " + other);
                }
            }
            xs[id] = row.x();
            ys[id] = row.y();
            zs[id] = row.z();
            owners[id] = row.owner();
            claimants[id] = row.claimant();
            points[id] = row.points();
            count++;
        }
    }

    private void check(int id) {
        if (id < 0 || id >= count) {
            throw new IndexOutOfBoundsException("site " + id + " of " + count);
        }
    }
}
