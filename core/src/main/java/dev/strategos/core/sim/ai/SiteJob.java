package dev.strategos.core.sim.ai;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.civ.AiHint;
import dev.strategos.core.sim.econ.NodeView;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;

/**
 * A site search as a resumable job (M11 T7): the building's corner near a wanted point, or a second civic centre on
 * neutral land. The candidates are listed and ordered afresh each advance, in the order {@link SiteFinder}'s searches
 * have always used (nearest the wanted point, then by corner), and the cursor is the number of candidates passed and
 * the number that counted as a look.
 *
 * <p>Every candidate list is geometry plus the key: the map's bounds, the base's centre, the building's footprint and
 * the wanted point, never the match's changing state (buildings, territory, nodes). So an index cursor means the same
 * candidate on every think, and a resumed search checks each candidate against the view of the think it reaches it in.
 * A search whose inputs changed (another building, another wanted point, another base centre, another corner to skip)
 * is another search by key and begins at its first candidate. The first candidate that passes is the site, so the best
 * so far is simply none yet.
 *
 * <p>Costs left out of the prices, on purpose: the work slots of the nodes round the search are gathered again by
 * each advance and charged only as the cells the view lists; and a deep search, which looks at about two sites a
 * think (each look walks the region twice), can hold its cursor past {@link AiJob#MAX_AGE_TICKS}, give up and, after
 * the caller's wait ({@code Slots.PLACED}), begin again.
 */
public final class SiteJob implements AiJob {
    /**
     * The kinds, one cursor each, so that searches of different callers in turn never overwrite one another: the
     * house, the build order's step, the catch-up of a skipped step, a remote dropsite, a second centre.
     */
    public static final int KIND_HOUSE = 1;

    public static final int KIND_STEP = 2;
    public static final int KIND_CATCH_UP = 3;
    public static final int KIND_REMOTE = 4;
    public static final int KIND_CENTRE = 5;

    /** A base's own dropsite by its largest uncovered cluster of nodes (T9), and its farmstead and fields. */
    public static final int KIND_BASE_DROPSITE = 7;

    public static final int KIND_BASE_BUILD = 8;

    private final int kind;
    private final Base base;
    private final TemplateId building;
    private final double wantX;
    private final double wantZ;
    private final long skip;
    private final boolean remote;
    private final boolean neutral;

    private SiteJob(
            int kind,
            Base base,
            TemplateId building,
            double wantX,
            double wantZ,
            long skip,
            boolean remote,
            boolean neutral) {
        this.kind = kind;
        this.base = base;
        this.building = building;
        this.wantX = wantX;
        this.wantZ = wantZ;
        this.skip = skip;
        this.remote = remote;
        this.neutral = neutral;
    }

    /**
     * A site for {@code building} of slot {@code kind} near the point, skipping corner {@code skip} (a packed corner
     * the server just refused, or -1). Within {@value SiteFinder#REACH} blocks of the centre, {@code remote}: within
     * {@value SiteFinder#REMOTE} of the point wherever that is, with no walk asked of it (a storehouse by the wood
     * line walls nothing off).
     */
    public static SiteJob site(
            int kind, Base base, TemplateId building, double wantX, double wantZ, long skip, boolean remote) {
        return new SiteJob(kind, base, building, wantX, wantZ, skip, remote, false);
    }

    /**
     * AI-08: the site for a second civic centre on neutral land nearest the base: a place whose middle is on no one's
     * territory, at least {@value SiteFinder#CENTRE_SPACING} blocks from the centre, that the ground's rules take.
     * Looks at most {@value SiteFinder#CENTRE_LOOKS} places.
     */
    public static SiteJob neutral(Base base, TemplateId building) {
        return new SiteJob(KIND_CENTRE, base, building, 0, 0, -1, false, true);
    }

    @Override
    public int kind() {
        return kind;
    }

    @Override
    public long key() {
        long h = Hasher.mix(Hasher.start(kind), building.value().hashCode());
        h = Hasher.mix(h, Double.doubleToLongBits(wantX));
        h = Hasher.mix(h, Double.doubleToLongBits(wantZ));
        h = Hasher.mix(h, skip);
        h = Hasher.mix(h, ((long) Math.floor(base.x()) << 20) ^ (long) Math.floor(base.z()));
        return Hasher.finish(h);
    }

    /** Runs to its end, as far as the budget allows: the site, or null. For tests; a think takes the steps of {@link AiJob#drive}. */
    int @Nullable [] complete(AiView view, AiBudget budget) {
        Step s = advance(view, budget, 0, Integer.MAX_VALUE);
        return s.found() ? new int[] {s.x(), s.z()} : null;
    }

    @Override
    public Step advance(AiView view, AiBudget budget, long cursor, int allowance) {
        UnitTemplate t = view.templates().byId(building);
        Blueprint bp = t == null ? null : view.templates().blueprint(t.netIndex());
        if (bp == null) {
            return Step.none();
        }
        Footprint probe = Footprint.of(bp, 0, 0, 0);
        long[] candidates = neutral ? neutralCandidates(view, probe) : candidates(view, probe);
        int start = budget.spent();
        if (!budget.spend(AiBudget.listing(candidates.length))) {
            return Step.pending(cursor);
        }
        int cx = (int) Math.floor(base.x());
        int cz = (int) Math.floor(base.z());
        int range = remote ? SiteFinder.REMOTE : SiteFinder.REACH;
        int ox = remote ? (int) Math.floor(wantX) : cx;
        int oz = remote ? (int) Math.floor(wantZ) : cz;
        int[] slots = neutral ? new int[0] : workSlots(view, ox, oz, range + SiteFinder.REGION / 4);
        int limit = neutral ? SiteFinder.CENTRE_LOOKS : SiteFinder.LOOKS;
        int next = (int) (cursor >>> 16);
        int looks = (int) (cursor & 0xFFFF);
        int firstLooks = looks;
        Footprint seed = base.centre().footprint();
        SiteFinder.Reach before = null;
        boolean needsSight = !view.needs(AiHint.NEEDS_BUILDERS);
        for (; next < candidates.length; next++) {
            if (looks == limit) {
                return Step.none();
            }
            if (budget.spent() - start >= allowance || budget.exhausted()) {
                return Step.pending(((long) next << 16) | looks);
            }
            int x = (int) (candidates[next] >>> 20) & 0xFFFFF;
            int z = (int) candidates[next] & 0xFFFFF;
            if (SiteFinder.pack(x, z) == skip) {
                continue;
            }
            if (neutral) {
                if (!affords(budget, start, allowance, AiBudget.SCREEN + AiBudget.PROBE)) {
                    return Step.pending(((long) next << 16) | looks);
                }
                budget.spend(AiBudget.SCREEN);
                if (view.territoryOwner(x + probe.spanX() / 2, z + probe.spanZ() / 2) != -1) {
                    continue; // on someone's land: not a look
                }
                if (needsSight && !Placement.footprintVisible(view, bp, x, z, 0)) {
                    continue;
                }
                looks++;
                if (view.placementRefusal(building, x, z) == null) {
                    return Step.found(x, z);
                }
                continue;
            }
            if (!affords(budget, start, allowance, AiBudget.SCREEN + AiBudget.PROBE)) {
                return Step.pending(((long) next << 16) | looks);
            }
            budget.spend(AiBudget.SCREEN);
            if (SiteFinder.crowded(view, x, z, probe) || coversSlot(slots, x, z, probe)) {
                continue;
            }
            if (needsSight && !Placement.footprintVisible(view, bp, x, z, 0)) {
                continue;
            }
            if (view.placementRefusal(building, x, z) != null) { // charged by the view: AiBudget.PROBE
                continue;
            }
            looks++;
            if (remote) {
                if (!SiteFinder.ringOpen(view, Footprint.of(bp, x, z, 0), null)) {
                    continue; // no walk is asked of a remote site, but its ring must be standable ground
                }
                return Step.found(x, z);
            }
            int walks = before == null ? 2 : 1; // the centre's own ground is walked once a think, then once a look
            // The first look of an advance walks even when its walks overrun the allowance, as long as
            // the allowance is
            // not already spent and the think's cap holds them: where the listing and the nodes' work
            // slots round the
            // base leave less than two walks (savanna: 2,780 left, 2,800 asked), a search that waits for
            // the
            // allowance never walks, never finishes and begins again each 600 ticks (M13 T15). The
            // overrun is under
            // one look's walks: a step spends at most STEP_ALLOWANCE + 2 * WALK.
            boolean first = looks - 1 == firstLooks;
            boolean fits = first
                    ? budget.cap() - budget.spent() >= walks * AiBudget.WALK && budget.spent() - start <= allowance
                    : affords(budget, start, allowance, walks * AiBudget.WALK);
            if (!fits) {
                return Step.pending((((long) next << 16) | (looks - 1))); // looked at again on the next think
            }
            budget.spend(walks * AiBudget.WALK);
            if (before == null) {
                before = SiteFinder.Reach.walk(view, cx, cz, seed, null);
            }
            SiteFinder.Reach after = SiteFinder.Reach.walk(view, cx, cz, seed, Footprint.of(bp, x, z, 0));
            if (after.covers(before) && SiteFinder.ringOpen(view, Footprint.of(bp, x, z, 0), after)) {
                return Step.found(x, z);
            }
        }
        return Step.none();
    }

    /**
     * Whether {@code units} fit what is left of the think and of the job's allowance (counted from {@code start}): a
     * job that would overspend stops instead, as an overspend would end the think.
     */
    private static boolean affords(AiBudget budget, int start, int allowance, int units) {
        return budget.cap() - budget.spent() >= units && (long) budget.spent() - start + units <= allowance;
    }

    /** The corners within reach, nearest the wanted point first: distance in sixteenths, corner x, corner z, packed. */
    private long[] candidates(AiView view, Footprint probe) {
        int cx = (int) Math.floor(base.x());
        int cz = (int) Math.floor(base.z());
        int range = remote ? SiteFinder.REMOTE : SiteFinder.REACH;
        int ox = remote ? (int) Math.floor(wantX) : cx;
        int oz = remote ? (int) Math.floor(wantZ) : cz;
        long[] out = new long[(2 * range + 1) * (2 * range + 1)];
        int n = 0;
        for (int dx = -range; dx <= range; dx++) {
            for (int dz = -range; dz <= range; dz++) {
                int mx = ox + dx;
                int mz = oz + dz;
                if (DetMath.length(dx, dz) > range) {
                    continue;
                }
                int x = mx - probe.spanX() / 2;
                int z = mz - probe.spanZ() / 2;
                if (x < 0
                        || z < 0
                        || x + probe.spanX() > view.bounds().sizeX()
                        || z + probe.spanZ() > view.bounds().sizeZ()) {
                    continue;
                }
                double d = DetMath.length(mx + 0.5 - wantX, mz + 0.5 - wantZ);
                out[n++] = ((long) Math.round(d * 16) << 40) | ((long) x << 20) | z;
            }
        }
        return byDistance(out, n);
    }

    /**
     * The first {@code n} of {@code keys} ordered by key. They are generated by corner x and then z, so within one
     * distance (the key's high bits) the order is already the key's: a stable counting sort on the distance gives the
     * order {@code Arrays.sort} would, in time linear in the corners (it was 13 % of the AI's time at 200 units).
     */
    private static long[] byDistance(long[] keys, int n) {
        int most = 0;
        for (int i = 0; i < n; i++) {
            most = Math.max(most, (int) (keys[i] >>> 40));
        }
        int[] start = new int[most + 2];
        for (int i = 0; i < n; i++) {
            start[(int) (keys[i] >>> 40) + 1]++;
        }
        for (int d = 0; d <= most; d++) {
            start[d + 1] += start[d];
        }
        long[] sorted = new long[n];
        for (int i = 0; i < n; i++) {
            sorted[start[(int) (keys[i] >>> 40)]++] = keys[i];
        }
        return sorted;
    }

    /** The places for a second centre: a stride of {@value SiteFinder#CENTRE_STRIDE}; whose land they are is asked per look. */
    private long[] neutralCandidates(AiView view, Footprint probe) {
        int cx = (int) Math.floor(base.x());
        int cz = (int) Math.floor(base.z());
        int side = 2 * SiteFinder.CENTRE_REACH / SiteFinder.CENTRE_STRIDE + 1;
        long[] out = new long[side * side];
        int n = 0;
        for (int dx = -SiteFinder.CENTRE_REACH; dx <= SiteFinder.CENTRE_REACH; dx += SiteFinder.CENTRE_STRIDE) {
            for (int dz = -SiteFinder.CENTRE_REACH; dz <= SiteFinder.CENTRE_REACH; dz += SiteFinder.CENTRE_STRIDE) {
                double d = DetMath.length(dx, dz);
                int mx = cx + dx;
                int mz = cz + dz;
                int x = mx - probe.spanX() / 2;
                int z = mz - probe.spanZ() / 2;
                if (d < SiteFinder.CENTRE_SPACING
                        || d > SiteFinder.CENTRE_REACH
                        || x < 0
                        || z < 0
                        || x + probe.spanX() > view.bounds().sizeX()
                        || z + probe.spanZ() > view.bounds().sizeZ()) {
                    continue;
                }
                out[n++] = ((long) Math.round(d * 16) << 40) | ((long) x << 20) | z;
            }
        }
        out = Arrays.copyOf(out, n);
        Arrays.sort(out);
        return out;
    }

    /**
     * The work slots of the live nodes within {@code reach} blocks of ({@code ox}, {@code oz}), as packed cells in
     * ascending order: a building on one leaves the gatherer who holds it walking to a place it cannot stand on (QA-12).
     */
    private static int[] workSlots(AiView view, int ox, int oz, int reach) {
        int[] cells = new int[64];
        int n = 0;
        for (NodeView node : view.nodes()) {
            if (node.amount() > 0 && Math.abs(node.anchorX() - ox) <= reach && Math.abs(node.anchorZ() - oz) <= reach) {
                for (int cell : view.nodeSlotCells(node.id())) {
                    if (n == cells.length) {
                        cells = Arrays.copyOf(cells, n * 2);
                    }
                    cells[n++] = cell;
                }
            }
        }
        cells = Arrays.copyOf(cells, n);
        Arrays.sort(cells);
        return cells;
    }

    /**
     * Whether the footprint of {@code probe} at corner ({@code x}, {@code z}), or the lane of {@code GAP / 2} blocks round
     * it, covers one of the sorted {@code slots}: a building flush with a slot leaves a one-block lane that a crowd of
     * gatherers jams.
     */
    private static boolean coversSlot(int[] slots, int x, int z, Footprint probe) {
        if (slots.length == 0) {
            return false;
        }
        for (int cx = x - SiteFinder.GAP / 2; cx < x + probe.spanX() + SiteFinder.GAP / 2; cx++) {
            for (int cz = z - SiteFinder.GAP / 2; cz < z + probe.spanZ() + SiteFinder.GAP / 2; cz++) {
                if (cx >= 0 && cz >= 0 && Arrays.binarySearch(slots, (cx << 16) | cz) >= 0) {
                    return true;
                }
            }
        }
        return false;
    }
}
