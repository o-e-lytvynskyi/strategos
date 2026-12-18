package dev.strategos.core.sim.territory;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.TerritoryGrid;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.MatchSystem;
import dev.strategos.core.sim.Phase;
import dev.strategos.core.sim.build.BuildingLife;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.capture.CaptureStore;
import dev.strategos.core.sim.capture.CaptureSystem;
import org.jspecify.annotations.Nullable;

/**
 * Territory decay (TERR-04; M14 spec §2.8): a finished capturable building cut off from its owner's connected territory
 * loses its capture points to the holder of the ground it stands on, and turns theirs at zero.
 *
 * <p>Once a second ({@code tick % 20}), in handle order, each such building moves {@code Capturable/decayRate} of its
 * points to the tile's owner, or to Gaia when nobody holds it: a thousandth of the building's points for each point of
 * the rate its template gives, or {@code rules/territory.json}'s (ten by default — 1 %), a second; less {@code
 * Capturable/garrisonSlow} (half by default) for each unit inside, and never less than {@code 1000 − maxSlow} of it
 * (nine tenths, by default); none at all for a rate of zero, which turns decay off. A tile of its owner's own
 * unconnected land, or of an ally's, is no side's to take from it, and pays Gaia as a tile nobody's does. The points
 * move like a capturer's, in the building's own capture row ({@link CaptureStore#addPoints}): none are made, and the row
 * is saved and hashed as capture's own is. When its owner's points reach zero the building changes hands as a capture's
 * completion does — to the row's highest holder, Gaia's included, ties to the lower faction — its new owner holding
 * every point.
 *
 * <p>The owner's regeneration does not run where the ground takes points from such a building ({@link
 * #takesPoints}, {@link CaptureSystem}), which this model needs: decay is a share of the building's points each second,
 * and a regeneration running beside it would hold the building whole for as long as the garrison slows the decay below
 * it. So the two are one balance, as the spec has it: regeneration stops where points are taken, and starts again as
 * soon as none are — a rate of zero, or a building back on its owner's connected land, heals as before, its row closing
 * at the full total. A tile of an ally's <em>connected</em> land counts as the owner's: no decay there, and
 * regeneration runs.
 *
 * <p>It runs in {@code WORLD}, right after {@link TerritorySystem}, so the land it judges is this tick's; capture's
 * second runs earlier, in {@code COMBAT}, so a building's row holds that second's result when decay draws on it, and a
 * player's capture in progress competes with the decay in the same row. A tile is judged where the territory grid
 * watches it, by the anchor column of the building's footprint: a building past the grid's tiles is not decaying — no
 * faction's land reaches there, and its points pay Gaia as on a tile nobody's. A side that holds no connected land
 * anywhere — a scene with no centre yet — has no territory for its buildings to be cut off from, and none of them
 * decays. A pass asks the grid for a faction's connected land once, the first time it meets a building of it, and
 * remembers the answer for the rest of the second.
 *
 * <p>Nothing here is saved or hashed: the tick gives the second, and the points are the capture store's own. A match
 * where no building ever stands off its owner's connected land opens no entry and saves and hashes exactly as it did
 * before TERR-04.
 */
@CoreApi
public final class Decay implements MatchSystem {
    /** Ticks in a decay second: the capture second, the store's points being per second. */
    public static final int SECOND = CaptureSystem.SECOND;

    /** The template's share of a building's points lost a second, in thousandths (TERR-04, M14 spec §2.8). */
    public static final String RATE = "Capturable/decayRate";

    /** The template's slowing of the decay a second per garrisoned unit, in thousandths (TERR-04, M14 spec §2.8). */
    public static final String GARRISON_SLOW = "Capturable/garrisonSlow";

    /** A point's worth of points, as {@code CaptureSystem} counts them. */
    private static final int PER_POINT = 1_000;

    @Override
    public Phase phase() {
        return Phase.WORLD;
    }

    @Override
    public void run(MatchState s) {
        long start = s.scratch().systemTimes().start();
        step(s);
        s.scratch().systemTimes().decay(start);
    }

    private void step(MatchState s) {
        if (!s.territoryDecayEnabled()
                || s.tick() % SECOND != 0
                || s.buildings().empty()) {
            return;
        }
        @Nullable TerritorySystem territory = s.play().territorySystem();
        if (territory == null || territory.recomputes() == 0) {
            return; // no grid delivered yet: no land to judge a building by
        }
        new Pass(s, territory.grid()).run(); // one pass; its cache lives no longer than it
    }

    /** Runs one decay pass over {@code s} now, whatever the tick, and returns how many grid scans it made (tests). */
    static int passScans(MatchState s, TerritoryGrid grid) {
        Pass pass = new Pass(s, grid);
        pass.run();
        return pass.scans;
    }

    /** One decay second's pass: the grid it judges by, and each faction's connected land as it has asked for it. */
    private static final class Pass {
        private static final byte UNKNOWN = 0;
        private static final byte ROOTED = 1;
        private static final byte ROOTLESS = 2;

        private final MatchState s;
        private int scans;
        private final TerritoryGrid grid;
        private final byte[] land; // per faction: UNKNOWN until a building of it asks, then ROOTED or ROOTLESS

        private Pass(MatchState s, TerritoryGrid grid) {
            this.s = s;
            this.grid = grid;
            this.land = new byte[Math.max(1, s.gaia())];
        }

        private void run() {
            BuildingStore b = s.buildings();
            int gaia = s.gaia();
            CaptureStore store = s.play().capture();
            for (int handle : b.handles()) {
                int owner = b.faction(handle);
                if (owner < 0 || owner >= gaia || b.state(handle) != BuildingStore.COMPLETE) {
                    continue; // Gaia's or an unfinished building: the second has no points to take
                }
                long total = CaptureSystem.total(s, handle);
                if (total <= 0) {
                    continue; // a field, a wall, a house: not capturable, so never decaying
                }
                if (!off(handle)) {
                    continue; // its owner's land, its friend's, or a side with no land to be cut off from
                }
                long amount = loss(s, handle, total);
                if (amount <= 0) {
                    continue; // its rate is zero: decay is off
                }
                int there = grid.ownerAt(
                        s.footprintOf(handle).anchorX(), s.footprintOf(handle).anchorZ());
                // the owner's own unconnected land, and an ally's, take nothing from it (a side does not capture its
                // friend's building), so the second is a tile nobody can hold that way: Gaia's, as for nobody's
                // a neutral's land (an open match) takes none either: war is declared before a building changes hands
                boolean neutralLand =
                        there >= 0 && there < gaia && s.diplomacy().neutral(owner, there);
                int to = there < 0 || friend(there, owner, s) || neutralLand ? gaia : there;
                store.addPoints(handle, to, amount, owner, total); // from its owner, at most what it holds
                long[] row = store.points(handle);
                if (row == null || row[owner] > 0) {
                    continue; // its owner keeps some: no hand-over yet
                }
                int now = winner(row, owner); // capture's completion path: the highest holder, Gaia's slot included
                BuildingLife.transfer(s, handle, now); // the tile's holder, or Gaia: the row's only one that has points
                store.forget(handle); // the new owner holds every point
            }
        }

        /** {@link Decay#standsOffItsOwnersLand(MatchState, int)}, its owner's land read from this pass's cache. */
        private boolean off(int handle) {
            int owner = s.buildings().faction(handle);
            if (owner < 0 || owner >= s.gaia() || !rooted(owner)) {
                return false; // Gaia's, or a side holding no connected land to be cut off from
            }
            Footprint at = s.footprintOf(handle);
            int x = at.anchorX();
            int z = at.anchorZ();
            if (x < 0 || z < 0) {
                return false;
            }
            int tx = x / TerritoryGrid.TILE;
            int tz = z / TerritoryGrid.TILE;
            if (tx >= grid.tilesX() || tz >= grid.tilesZ()) {
                return false; // past the grid's tiles: land the territory does not watch
            }
            int there = grid.owner(tx, tz);
            return !friend(there, owner, s) || !grid.connected(tx, tz); // the anchor tile is the building's own
        }

        /** Whether faction {@code faction} holds connected land on this pass's grid, its scan never asked twice. */
        private boolean rooted(int faction) {
            if (faction >= land.length) {
                return false; // a faction the store does not hold
            }
            byte known = land[faction];
            if (known == UNKNOWN) {
                known = scan(grid, faction, this) ? ROOTED : ROOTLESS;
                land[faction] = known;
            }
            return known == ROOTED;
        }
    }

    /**
     * The row's winner once its {@code owner} holds nothing: the faction with the most points, Gaia's slot included —
     * as {@code CaptureMaths.second} names it on a capture's completion — ties to the lower index; {@code owner} itself
     * if nobody else holds a point.
     */
    private static int winner(long[] row, int owner) {
        int best = -1;
        for (int f = 0; f < row.length; f++) {
            if (f != owner && (best < 0 || row[f] > row[best])) {
                best = f;
            }
        }
        return best >= 0 && row[best] > 0 ? best : owner;
    }

    /**
     * Whether building {@code handle} stands off its owner's <em>connected</em> land (TERR-04, M14 spec §2.8): off the
     * grid's tiles, or on a tile of a side that is no friend of its owner's, that holds no land of its own, or whose
     * land there is not connected to one of its roots. A tile of the owner's connected land, or of an ally's connected
     * land, is not off it — that is where a building regenerates ({@link CaptureSystem}). A side with no connected land
     * anywhere has no territory for its buildings to be cut off from, and so none of them is off it.
     *
     * <p>Where this answers true the ground takes a share of the building's points a second, unless its rate is zero
     * ({@link #loss}): only then does {@link CaptureSystem} hold back the owner's regeneration.
     */
    public static boolean standsOffItsOwnersLand(MatchState s, int handle) {
        @Nullable TerritorySystem territory = s.play().territorySystem();
        if (territory == null || territory.recomputes() == 0) {
            return false; // no land judged yet: nothing to be cut off from
        }
        return off(territory.grid(), s, handle); // a caller outside the pass scans the grid as it needs to
    }

    /** {@link #standsOffItsOwnersLand} on {@code grid}, no pass's cache: each faction's land scanned as asked. */
    private static boolean off(TerritoryGrid grid, MatchState s, int handle) {
        int owner = s.buildings().faction(handle);
        if (owner < 0 || owner >= s.gaia()) {
            return false; // Gaia's
        }
        Footprint at = s.footprintOf(handle);
        int x = at.anchorX();
        int z = at.anchorZ();
        if (x < 0 || z < 0) {
            return false;
        }
        int tx = x / TerritoryGrid.TILE;
        int tz = z / TerritoryGrid.TILE;
        if (tx >= grid.tilesX() || tz >= grid.tilesZ()) {
            return false; // past the grid's tiles: land the territory does not watch
        }
        int there = grid.owner(tx, tz);
        if (friend(there, owner, s) && grid.connected(tx, tz)) {
            return false; // on a friend's connected land: no scan needed, the common case of every capture second
        }
        return scan(grid, owner, null); // off it, unless its side holds no connected land to be cut off from
    }

    /** Whether faction {@code there} is {@code owner} or an ally of it: its connected land is the owner's own. */
    private static boolean friend(int there, int owner, MatchState s) {
        if (there < 0) {
            return false; // nobody's land is no friend's
        }
        return there == owner || (there < s.gaia() && s.allies().allied(owner, there));
    }

    /** Whether faction {@code faction} holds any connected land on {@code grid}: what a building of it can stand off. */
    static boolean rooted(TerritoryGrid grid, int faction) {
        return scan(grid, faction, null);
    }

    /** {@link #rooted} by one grid scan, counted on {@code pass} when a pass makes it. */
    private static boolean scan(TerritoryGrid grid, int faction, @Nullable Pass pass) {
        if (pass != null) {
            pass.scans++; // one grid scan, as a pass makes at most one of for a faction
        }
        for (int t = 0; t < grid.size(); t++) {
            int value = grid.value(t);
            if ((value & 0x80) == 0
                    && (value & TerritoryGrid.OWNER) == faction
                    && (value & TerritoryGrid.CONNECTED) != 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether building {@code handle} stands off its owner's connected land and the ground there takes points from it
     * this second — its owner's own unconnected land and an ally's landing it on Gaia, a friend's connected land on
     * nothing: {@code takesPoints(s, handle) == (standsOffItsOwnersLand(s, handle) && loss(s, handle, …) > 0)}.
     * {@link CaptureSystem} holds the owner's regeneration back exactly here: a rate of zero, or a loss that rounds to
     * none, takes no points, and the building heals as it always did.
     */
    public static boolean takesPoints(MatchState s, int handle) {
        if (!s.territoryDecayEnabled()
                || s.buildings().state(handle) != BuildingStore.COMPLETE
                || !standsOffItsOwnersLand(s, handle)) {
            return false;
        }
        return loss(s, handle, CaptureSystem.total(s, handle)) > 0;
    }

    /** Building {@code handle}'s loss this second in thousandths: its rate less the garrison's slowing, of {@code total}. */
    static long loss(MatchState s, int handle, long total) {
        long rate = rate(s, handle);
        if (rate <= 0 || total <= 0) {
            return 0; // a rate of zero disables decay (TERR-04)
        }
        long kept = kept(s, handle);
        long amount = total * rate * kept / (PER_POINT * PER_POINT);
        return Math.min(total, amount); // it never loses more than it holds
    }

    /** Building {@code handle}'s rate in thousandths a second: its template's {@code Capturable/decayRate}, or the rules'. */
    static long rate(MatchState s, int handle) {
        long template = thousandths(s, handle, RATE);
        return template >= 0
                ? Math.min(template, TerritoryRules.MAX_RATE)
                : s.config().rules().play().territoryRules().decayRate();
    }

    /**
     * The share of building {@code handle}'s rate that its garrisoned units leave, in thousandths: {@code garrisonSlow}
     * off each, down to {@code maxSlow} off. A template's own {@code Capturable/garrisonSlow} replaces the rules' value,
     * as its rate does.
     */
    static long kept(MatchState s, int handle) {
        TerritoryRules rules = s.config().rules().play().territoryRules();
        long slow = thousandths(s, handle, GARRISON_SLOW);
        slow = slow >= 0 ? Math.min(slow, TerritoryRules.MAX_SLOW) : rules.garrisonSlow();
        return Math.max(PER_POINT - slow * s.garrison().count(handle), PER_POINT - rules.maxSlow());
    }

    /** Building {@code handle}'s {@code path} in thousandths, or -1 for one its owner has no number for. */
    private static long thousandths(MatchState s, int handle, String path) {
        int p = s.stats().path(path);
        if (p < 0) {
            return -1;
        }
        int faction = s.buildings().faction(handle);
        if (faction < 0 || faction >= s.gaia()) {
            return -1;
        }
        double v = s.stats().blockValue(s.buildings().template(handle), faction, p);
        return Double.isFinite(v) ? Math.round(v * PER_POINT) : -1;
    }
}
