package dev.strategos.core.sim.capture;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The capture points of buildings being captured (M9 spec §2.6), per faction in thousandths, and the strength their
 * capturers put in this second. A building its owner fully holds has no entry. Saved ({@code Play.capture}) and hashed
 * only while an entry exists, so matches without capture keep their hashes.
 *
 * <p>An entry has a slot for each player faction and one after them for Gaia (TERR-04, M14 spec §2.8): the points a
 * building loses to neutral ground, which turn it Gaia at zero. A row is players-only until Gaia is handed points; only
 * then is it saved and hashed with Gaia's slot, its kind then {@link #KIND_GAIA}. So a match that never touches Gaia
 * saves and hashes exactly as it did before the slot, and a row that lost its Gaia points comes back to that layout.
 */
@CoreApi
public final class CaptureStore {
    /** The saved kind of a row that carries a Gaia slot after its player factions' (the kinds 0 and 1 are the old). */
    public static final long KIND_GAIA = 2;

    private final int factions;
    private final int slots; // Gaia's slot is the one after the player factions'
    private final Map<Integer, long[]> points = new TreeMap<>();
    private final Map<Integer, long[]> strength = new TreeMap<>(); // per building: per faction, thousandths × ticks

    /** A store of {@code factions} player factions and no slot after them: a plain simulation, as before TERR-04. */
    public CaptureStore(int factions) {
        this.factions = factions;
        this.slots = factions;
    }

    /**
     * A store of {@code factions} player factions and a slot after them for Gaia: a match's, whose
     * {@code MatchState.gaia()} is {@code factions}.
     */
    public CaptureStore(int factions, int slots) {
        this.factions = factions;
        this.slots = Math.max(factions + 1, slots);
    }

    public int factions() {
        return factions;
    }

    /** Gaia's slot in a row: the one after the player factions' (TERR-04); ever non-zero only once written. */
    public int gaia() {
        return factions;
    }

    /** A capturer of {@code faction} adds {@code perSecond} thousandths of strength to building {@code handle} this tick. */
    public void contribute(int handle, int faction, long perSecond) {
        if (faction < 0 || faction >= factions || perSecond <= 0) {
            return;
        }
        strength.computeIfAbsent(handle, k -> new long[factions])[faction] += perSecond;
    }

    /** This second's summed strength of building {@code handle}, per faction (per-tick sums; divide by the ticks). */
    long[] takeStrength(int handle) {
        long[] s = strength.remove(handle);
        return s == null ? new long[factions] : s;
    }

    boolean contributed(int handle) {
        return strength.containsKey(handle);
    }

    /**
     * Building {@code handle}'s points, or null while its owner holds them all. Its player factions are indices 0 to
     * {@link #factions()} − 1; a row carries Gaia's slot after them only once Gaia holds points ({@link #addPoints}).
     */
    public long @org.jspecify.annotations.Nullable [] points(int handle) {
        return points.get(handle);
    }

    /** Opens building {@code handle}'s entry afresh: its {@code owner} holds all {@code total} of its points, Gaia none. */
    long[] open(int handle, int owner, long total) {
        points.remove(handle);
        long[] p = new long[factions];
        p[owner] = total;
        points.put(handle, p);
        return p;
    }

    /**
     * A building decaying hands {@code delta} thousandths of building {@code handle}'s points to {@code faction}: a
     * player's slot, or {@link #gaia()}'s (TERR-04, M14 spec §2.8); nothing for a negative amount or a faction past
     * Gaia's. A building without an entry opens with its {@code keeper}, the owner, holding all {@code total} of them;
     * the points move from the keeper, at most what it holds, so a row's points never exceed the building's total; a row
     * widens to carry Gaia's slot only as Gaia is handed points, and narrows back once they are gone.
     */
    public void addPoints(int handle, int faction, long delta, int keeper, long total) {
        if (faction < 0 || faction >= slots || delta <= 0 || keeper < 0 || keeper >= factions) {
            return;
        }
        long[] p = points.get(handle);
        if (p == null) {
            p = open(handle, keeper, total); // an entry opens here only: nothing to take Gaia's points from
        }
        long moved = Math.min(delta, p[keeper]); // the keeper hands these over: points move, none are made
        if (faction == keeper || moved <= 0) {
            return;
        }
        if (faction >= factions && p.length < slots) { // Gaia's slot, added only as Gaia is handed points
            p = Arrays.copyOf(p, slots);
            points.put(handle, p);
        }
        p[keeper] -= moved;
        p[faction] += moved;
    }

    void close(int handle) {
        points.remove(handle);
    }

    /** The buildings with an entry or with strength this second, in handle order. */
    int[] active() {
        java.util.TreeSet<Integer> all = new java.util.TreeSet<>(points.keySet());
        all.addAll(strength.keySet());
        return all.stream().mapToInt(Integer::intValue).toArray();
    }

    /** A building gone: its entry and its strength go too. */
    public void forget(int handle) {
        points.remove(handle);
        strength.remove(handle);
    }

    public boolean empty() {
        return points.isEmpty() && strength.isEmpty();
    }

    /** The entries and strength, a row with Gaia's points hashed with its slot and any other as before TERR-04. */
    public long mix(long h) {
        for (Map.Entry<Integer, long[]> e : points.entrySet()) {
            h = Hasher.mix(h, e.getKey());
            long[] v = e.getValue();
            int carried = gaiaHolds(v) ? slots : factions; // Gaia's slot only while it holds points
            for (int f = 0; f < carried; f++) {
                h = Hasher.mix(h, v[f]);
            }
        }
        for (Map.Entry<Integer, long[]> e : strength.entrySet()) {
            h = Hasher.mix(h, ~e.getKey());
            for (long v : e.getValue()) {
                h = Hasher.mix(h, v);
            }
        }
        return h;
    }

    /** {@code [handle, kind (0 points, 1 strength, 2 points with Gaia's slot), values × factions (+ 1 for Gaia)]…}. */
    public List<Long> save() {
        List<Long> out = new ArrayList<>();
        for (Map.Entry<Integer, long[]> e : points.entrySet()) {
            long[] v = e.getValue();
            int carried = gaiaHolds(v) ? slots : factions;
            out.add((long) e.getKey());
            out.add(carried > factions ? KIND_GAIA : 0);
            for (int f = 0; f < carried; f++) {
                out.add(v[f]);
            }
        }
        put(out, strength, 1);
        return out;
    }

    /** Puts back what {@link #save} wrote, in its layout or the players-only one of before Gaia's slot. */
    public void restore(List<Long> saved) {
        points.clear();
        strength.clear();
        int wide = 2 + slots;
        int[] at = new int[Math.max(1, saved.size() / 2)]; // each row's start; a row is at least two numbers
        int rows = 0;
        for (int i = 0; i < saved.size(); rows++) {
            if (i + 2 > saved.size() || rows == at.length) {
                throw malformed(saved.size());
            }
            at[rows] = i;
            i += width(saved.get(i + 1), wide);
            if (i > saved.size()) {
                throw malformed(saved.size());
            }
        }
        for (int r = 0; r < rows; r++) {
            int i = at[r];
            long kind = saved.get(i + 1);
            if (kind == 1) {
                long[] v = new long[factions];
                for (int f = 0; f < factions; f++) {
                    v[f] = saved.get(i + 2 + f);
                }
                strength.put((int) (long) saved.get(i), v);
            } else {
                long[] v = new long[width(kind, wide) - 2];
                for (int f = 0; f < v.length; f++) {
                    v[f] = saved.get(i + 2 + f);
                }
                points.put((int) (long) saved.get(i), v);
            }
        }
    }

    /** A row's numbers after its handle and kind: players-only, or with Gaia's slot when its kind says so. */
    private int width(long kind, int wide) {
        return kind == KIND_GAIA ? wide : 2 + factions; // a kind not ours is read as a players-only row, as before
    }

    /** Whether a row carries Gaia's points, and so its slot; a row that had them and lost them goes back to the old. */
    private boolean gaiaHolds(long[] v) {
        return v.length > factions && v[factions] > 0;
    }

    private IllegalArgumentException malformed(int size) {
        return new IllegalArgumentException("capture state of " + size + " numbers for " + factions);
    }

    private static void put(List<Long> out, Map<Integer, long[]> m, long kind) {
        for (Map.Entry<Integer, long[]> e : m.entrySet()) {
            out.add((long) e.getKey());
            out.add(kind);
            for (long v : e.getValue()) {
                out.add(v);
            }
        }
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder("CaptureStore[");
        points.forEach(
                (k, v) -> b.append(k).append('=').append(Arrays.toString(v)).append(' '));
        return b.append(']').toString();
    }
}
