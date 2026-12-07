package dev.strategos.core.sim.nav;

import dev.strategos.core.shared.Hasher;
import java.util.Arrays;
import java.util.function.IntPredicate;
import org.jspecify.annotations.Nullable;

/**
 * The abstract travel of units across pages the core holds only as summaries (CORE-09, M13 §2.6): per unit index, the
 * {@link CoarseStretch} its path delivered, and once the unit has walked the resident prefix of its path and entered
 * the stretch, where it is on it. Beside the motion store, one array per field, nothing allocated per tick; a match
 * without a mask never holds a stretch, so {@link #empty()} is its whole cost.
 *
 * <p>A unit has a stretch {@linkplain #pend pending} from its path's delivery, and is {@linkplain #active active}
 * from {@link #enter} until it leaves the stretch ({@link #clear}). While active it is at {@code leg}, {@code
 * progress} cost units into that leg (the cost units of {@link GridAStar}: one block of level ground is 1, so a leg
 * takes {@code cost / walkSpeed} ticks), as of tick {@code last}; its position is the interpolation along the leg plus
 * the lateral offset ({@code offX}, {@code offZ}) it had from the entry point, which keeps a group's formation roughly
 * as it was. {@code since} is the tick it entered; {@code waiting} that it stands at the last portal for a page it
 * wants; {@code alerted} that an enemy near it already made the core want its page.
 */
public final class AbstractTravel {
    private static final long TAG = 0xAB57_7AAEL;

    private int count;
    private int activeCount;
    private @Nullable CoarseStretch[] stretch = new CoarseStretch[0];
    private int[] owner = new int[0];
    private boolean[] active = new boolean[0];
    private int[] leg = new int[0];
    private double[] progress = new double[0];
    private long[] last = new long[0];
    private long[] since = new long[0];
    private boolean[] waiting = new boolean[0];
    private boolean[] alerted = new boolean[0];
    private double[] offX = new double[0];
    private double[] offZ = new double[0];
    private boolean[] redirect = new boolean[0];
    // not saved, not hashed: when and for which page the unit last wanted one, and how often it failed to land
    private int[] wantedPage = new int[0];
    private long[] lastWant = new long[0];
    private int[] attempts = new int[0];

    private final IntPredicate activeTest = this::active;

    /** One unit's abstract travel, as a snapshot keeps it. */
    public record Saved(
            CoarseStretch stretch,
            boolean active,
            int leg,
            double progress,
            long last,
            long since,
            boolean waiting,
            boolean alerted,
            double offX,
            double offZ,
            boolean redirect) {}

    /** Whether no unit holds a stretch: every arena, and every open-world match between marches. */
    public boolean empty() {
        return count == 0;
    }

    /** Whether no unit is abstract (a stretch may still be pending). */
    public boolean noneActive() {
        return activeCount == 0;
    }

    /** {@link #active} as a predicate, allocated once, for the spatial index's rebuild. */
    public IntPredicate activeTest() {
        return activeTest;
    }

    /** Whether unit index {@code i} travels abstractly now. */
    public boolean active(int i) {
        return i < active.length && active[i];
    }

    /** Whether unit index {@code i} holds a stretch, pending or active. */
    public boolean has(int i) {
        return i < stretch.length && stretch[i] != null;
    }

    /** The handle the unit's stretch was given to, or 0. */
    public int owner(int i) {
        return i < owner.length ? owner[i] : 0;
    }

    public @Nullable CoarseStretch stretch(int i) {
        return i < stretch.length ? stretch[i] : null;
    }

    /** The stretch of a unit that {@link #has} one. */
    public CoarseStretch stretchOf(int i) {
        CoarseStretch s = stretch(i);
        if (s == null) {
            throw new IllegalStateException("unit " + i + " holds no stretch");
        }
        return s;
    }

    public int leg(int i) {
        return i < leg.length ? leg[i] : 0;
    }

    public double progress(int i) {
        return i < progress.length ? progress[i] : 0;
    }

    public long last(int i) {
        return i < last.length ? last[i] : 0;
    }

    public long since(int i) {
        return i < since.length ? since[i] : 0;
    }

    public boolean waiting(int i) {
        return i < waiting.length ? waiting[i] : false;
    }

    public boolean alerted(int i) {
        return i < alerted.length ? alerted[i] : false;
    }

    public double offsetX(int i) {
        return i < offX.length ? offX[i] : 0;
    }

    /** Whether a new order, a stop or a moved place told the unit to leave the stretch where it stands. */
    public boolean redirect(int i) {
        return i < redirect.length && redirect[i];
    }

    public void setRedirect(int i, boolean value) {
        if (i < redirect.length && stretch[i] != null) {
            redirect[i] = value;
        }
    }

    /** The page unit {@code i} last wanted, or -1. */
    public int wantedPage(int i) {
        return i < wantedPage.length ? wantedPage[i] : -1;
    }

    public long lastWant(int i) {
        return i < lastWant.length ? lastWant[i] : Long.MIN_VALUE / 2;
    }

    public void wanted(int i, int page, long tick) {
        wantedPage[i] = page;
        lastWant[i] = tick;
    }

    /** Counts a failed attempt to land and returns the count so far. */
    public int failedLanding(int i) {
        return ++attempts[i];
    }

    public double offsetZ(int i) {
        return i < offZ.length ? offZ[i] : 0;
    }

    /** Unit index {@code i} (handle {@code handle}) was delivered a path whose route ends at {@code stretch}'s entry. */
    public void pend(int i, int handle, CoarseStretch s) {
        ensure(i + 1);
        if (active[i]) {
            return; // it is on a stretch already; a path delivered meanwhile is dropped by the caller
        }
        if (stretch[i] == null) {
            count++;
        }
        stretch[i] = s;
        owner[i] = handle;
    }

    /** A path without a stretch was delivered: a pending stretch is void. */
    public void unpend(int i) {
        if (i < stretch.length && stretch[i] != null && !active[i]) {
            clear(i);
        }
    }

    /** The unit walked its prefix and enters the stretch at {@code tick}, {@code (offX, offZ)} off its entry point. */
    public void enter(int i, long tick, double offsetX, double offsetZ) {
        if (stretch[i] == null || active[i]) {
            throw new IllegalStateException("unit " + i + " has no pending stretch to enter");
        }
        active[i] = true;
        activeCount++;
        leg[i] = 0;
        progress[i] = 0;
        last[i] = tick;
        since[i] = tick;
        waiting[i] = false;
        alerted[i] = false;
        offX[i] = offsetX;
        offZ[i] = offsetZ;
        redirect[i] = false;
        attempts[i] = 0;
        wantedPage[i] = -1;
        lastWant[i] = Long.MIN_VALUE / 2;
    }

    /** Where the unit is on the stretch, as of {@code tick}. */
    public void moved(int i, int newLeg, double newProgress, long tick) {
        leg[i] = newLeg;
        progress[i] = newProgress;
        last[i] = tick;
    }

    public void setWaiting(int i, boolean value) {
        waiting[i] = value;
    }

    public void setAlerted(int i, boolean value) {
        alerted[i] = value;
    }

    /** The unit leaves abstract travel, or loses its pending stretch: dead, reordered, materialised. */
    public void clear(int i) {
        if (i >= stretch.length || stretch[i] == null) {
            return;
        }
        if (active[i]) {
            activeCount--;
        }
        count--;
        stretch[i] = null;
        owner[i] = 0;
        active[i] = false;
        leg[i] = 0;
        progress[i] = 0;
        last[i] = 0;
        since[i] = 0;
        waiting[i] = false;
        alerted[i] = false;
        offX[i] = 0;
        offZ[i] = 0;
        redirect[i] = false;
        wantedPage[i] = -1;
        lastWant[i] = Long.MIN_VALUE / 2;
        attempts[i] = 0;
    }

    /** The first page index on the stretch, from the unit's leg on, that the grid does not hold, or -1. */
    public int nextNonResident(int i, SurfaceGrid grid) {
        CoarseStretch s = stretch[i];
        if (s == null) {
            return -1;
        }
        int from = active[i] ? leg[i] : 0;
        for (int k = Math.max(from, 0); k < s.points().size(); k++) {
            CoarseStretch.Point p = s.points().get(k);
            int px = grid.nodeX(p.node()) >> 4;
            int pz = grid.nodeZ(p.node()) >> 4;
            if (!grid.resident(px, pz)) {
                return pz * grid.pagesX() + px;
            }
        }
        return -1;
    }

    /** The unit's travel for a snapshot, or null when it holds no stretch. */
    public @Nullable Saved save(int i, int handle) {
        if (i >= stretch.length || stretch[i] == null || owner[i] != handle) {
            return null;
        }
        return new Saved(
                stretch[i],
                active[i],
                leg[i],
                progress[i],
                last[i],
                since[i],
                waiting[i],
                alerted[i],
                offX[i],
                offZ[i],
                redirect[i]);
    }

    /** Restores unit {@code i}'s travel from a snapshot. */
    public void restore(int i, int handle, Saved saved) {
        ensure(i + 1);
        clear(i);
        count++;
        stretch[i] = saved.stretch();
        owner[i] = handle;
        active[i] = saved.active();
        if (saved.active()) {
            activeCount++;
        }
        leg[i] = saved.leg();
        progress[i] = saved.progress();
        last[i] = saved.last();
        since[i] = saved.since();
        waiting[i] = saved.waiting();
        alerted[i] = saved.alerted();
        offX[i] = saved.offX();
        offZ[i] = saved.offZ();
        redirect[i] = saved.redirect();
        wantedPage[i] = -1;
        lastWant[i] = Long.MIN_VALUE / 2; // a restored waiter wants its page again at once
        attempts[i] = 0;
    }

    /** Mixes unit {@code i}'s travel into {@code h}; unchanged for a unit with none, so arena hashes hold. */
    public long mix(long h, int i, int handle) {
        CoarseStretch s = stretch(i);
        if (s == null || owner[i] != handle) {
            return h;
        }
        h = Hasher.mix(h, TAG);
        h = Hasher.mix(h, active[i] ? 1L : 0L);
        h = Hasher.mix(h, leg[i]);
        h = Hasher.mix(h, Double.doubleToLongBits(progress[i]));
        h = Hasher.mix(h, last[i]);
        h = Hasher.mix(h, since[i]);
        h = Hasher.mix(h, (waiting[i] ? 1L : 0L) | (alerted[i] ? 2L : 0L) | (redirect[i] ? 4L : 0L));
        h = Hasher.mix(h, Double.doubleToLongBits(offX[i]));
        h = Hasher.mix(h, Double.doubleToLongBits(offZ[i]));
        h = Hasher.mix(h, s.points().size());
        for (CoarseStretch.Point p : s.points()) {
            h = Hasher.mix(h, p.node());
            h = Hasher.mix(h, Double.doubleToLongBits(p.x()));
            h = Hasher.mix(h, Double.doubleToLongBits(p.z()));
            h = Hasher.mix(h, p.absFloor());
        }
        for (double c : s.legCosts()) {
            h = Hasher.mix(h, Double.doubleToLongBits(c));
        }
        for (int page : s.pages()) {
            h = Hasher.mix(h, page);
        }
        return h;
    }

    private void ensure(int size) {
        if (size <= stretch.length) {
            return;
        }
        int old = stretch.length;
        int n = Math.max(size, old * 2);
        stretch = Arrays.copyOf(stretch, n);
        owner = Arrays.copyOf(owner, n);
        active = Arrays.copyOf(active, n);
        leg = Arrays.copyOf(leg, n);
        progress = Arrays.copyOf(progress, n);
        last = Arrays.copyOf(last, n);
        since = Arrays.copyOf(since, n);
        waiting = Arrays.copyOf(waiting, n);
        alerted = Arrays.copyOf(alerted, n);
        offX = Arrays.copyOf(offX, n);
        offZ = Arrays.copyOf(offZ, n);
        redirect = Arrays.copyOf(redirect, n);
        wantedPage = Arrays.copyOf(wantedPage, n);
        Arrays.fill(wantedPage, old, n, -1);
        lastWant = Arrays.copyOf(lastWant, n);
        Arrays.fill(lastWant, old, n, Long.MIN_VALUE / 2);
        attempts = Arrays.copyOf(attempts, n);
    }
}
