package dev.strategos.core.sim.victory;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.EntityStore;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.build.BuildingStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The relics of a match (MATCH-10, M14 T12) and where each is: lying on a ground cell, carried by a unit, or held in a
 * building. A relic's id is its place in the order they were made and never changes; a relic is never destroyed. The
 * store holds a unit's or a building's handle only while that unit or building is alive: {@link Relics} drops the
 * relic on the cell at the carrier's death and on a building's fall, so no handle outlives what it names. Empty while
 * the match has no relics, so such a match saves and hashes as before.
 */
public final class RelicStore {
    /** On a ground cell: {@code a}, {@code b}, {@code c} are its column {@code x}, its floor {@code y} and column {@code z}. */
    public static final int GROUND = 0;

    /** Carried by a unit: {@code a} is the unit's handle. */
    public static final int CARRIED = 1;

    /** Held in a building: {@code a} is the building's handle. */
    public static final int HELD = 2;

    /** Most relics a match holds, as many as {@code rules/victory.json} allows. */
    public static final int MAX = VictoryRules.MAX_RELIC_COUNT;

    /** One relic as the store sees it. */
    @CoreApi
    public record Relic(int id, int kind, int a, int b, int c) {}

    /** One saved relic, in id order: kind, then {@code a}, {@code b}, {@code c} as {@link Relic} reads them. */
    @CoreApi
    public record Row(int kind, int a, int b, int c) {}

    /** The saved relics; empty while there are none. */
    @CoreApi
    public record Saved(List<Row> rows) {
        public static final Saved EMPTY = new Saved(List.of());

        public Saved {
            rows = List.copyOf(rows);
        }
    }

    private final int[] kinds = new int[MAX];
    private final int[] as = new int[MAX];
    private final int[] bs = new int[MAX];
    private final int[] cs = new int[MAX];
    private int count;

    /** Derived index of the ground relics' columns, an open-addressing table rebuilt on every change; not saved or hashed. */
    private static final int SLOTS = 128; // a power of two over twice MAX

    private static final long NO_COLUMN = Long.MIN_VALUE;

    private final long[] columns = new long[SLOTS];
    private int ground;

    public RelicStore() {
        Arrays.fill(columns, NO_COLUMN);
    }

    public boolean empty() {
        return count == 0;
    }

    public int count() {
        return count;
    }

    /** Relic {@code id} as it is now. */
    public Relic get(int id) {
        check(id);
        return new Relic(id, kinds[id], as[id], bs[id], cs[id]);
    }

    public int kind(int id) {
        check(id);
        return kinds[id];
    }

    /** What {@code kind} of relic {@code id} names: a cell's {@code x}, or a unit's or building's handle. */
    public int a(int id) {
        check(id);
        return as[id];
    }

    public int b(int id) {
        check(id);
        return bs[id];
    }

    public int c(int id) {
        check(id);
        return cs[id];
    }

    /** A new relic lying on column ({@code x}, {@code z}) at floor {@code y}; its id, or -1 when the match is full of them. */
    public int add(int x, int y, int z) {
        if (count == MAX) {
            return -1;
        }
        int id = count++;
        set(id, GROUND, x, y, z);
        return id;
    }

    /** Whether a relic lies on the ground in column ({@code x}, {@code z}); constant time, and at once false with none. */
    public boolean groundAt(int x, int z) {
        if (ground == 0) {
            return false;
        }
        long key = key(x, z);
        for (int slot = slot(key); columns[slot] != NO_COLUMN; slot = (slot + 1) & (SLOTS - 1)) {
            if (columns[slot] == key) {
                return true;
            }
        }
        return false;
    }

    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    private static int slot(long key) {
        long h = key * 0x9e3779b97f4a7c15L;
        return (int) (h >>> 57) & (SLOTS - 1);
    }

    /** Rebuilds the column index from the relics; at most {@link #MAX} inserts into a table of {@link #SLOTS}. */
    private void reindex() {
        Arrays.fill(columns, NO_COLUMN);
        ground = 0;
        for (int id = 0; id < count; id++) {
            if (kinds[id] == GROUND) {
                ground++;
                long key = key(as[id], cs[id]);
                int slot = slot(key);
                while (columns[slot] != NO_COLUMN && columns[slot] != key) {
                    slot = (slot + 1) & (SLOTS - 1);
                }
                columns[slot] = key;
            }
        }
    }

    /** The relic unit {@code handle} carries, or -1. */
    public int carriedBy(int handle) {
        for (int id = 0; id < count; id++) {
            if (kinds[id] == CARRIED && as[id] == handle) {
                return id;
            }
        }
        return -1;
    }

    /** Relic {@code id}, lying on the ground, is taken by unit {@code handle}, which carried none. */
    public void pick(int id, int handle) {
        if (kind(id) != GROUND || carriedBy(handle) >= 0) {
            throw new IllegalStateException("relic " + id + " cannot be picked up by " + handle);
        }
        set(id, CARRIED, handle, 0, 0);
    }

    /** Relic {@code id} goes into building {@code handle}. */
    public void deposit(int id, int handle) {
        check(id);
        set(id, HELD, handle, 0, 0);
    }

    /** Relic {@code id} lies on column ({@code x}, {@code z}) at floor {@code y}. */
    public void drop(int id, int x, int y, int z) {
        check(id);
        set(id, GROUND, x, y, z);
    }

    /** Every relic held in building {@code handle} lies on column ({@code x}, {@code z}) at floor {@code y}; how many. */
    public int dropHeldIn(int handle, int x, int y, int z) {
        int n = 0;
        for (int id = 0; id < count; id++) {
            if (kinds[id] == HELD && as[id] == handle) {
                set(id, GROUND, x, y, z);
                n++;
            }
        }
        return n;
    }

    /**
     * The faction whose buildings hold every relic, or -1 when one is not held in a finished building or the buildings
     * are of different factions (or there are no relics).
     */
    public int holder(BuildingStore buildings) {
        if (count == 0) {
            return -1;
        }
        int faction = -1;
        for (int id = 0; id < count; id++) {
            if (kinds[id] != HELD || !buildings.alive(as[id]) || buildings.state(as[id]) != BuildingStore.COMPLETE) {
                return -1;
            }
            int f = buildings.faction(as[id]);
            if (faction >= 0 && faction != f) {
                return -1;
            }
            faction = f;
        }
        return faction;
    }

    /** Folds the relics into {@code h}; returns {@code h} untouched while {@link #empty()}. */
    public long mix(long h) {
        if (count == 0) {
            return h;
        }
        h = Hasher.mix(h, 0x52454C494353L);
        h = Hasher.mix(h, count);
        for (int id = 0; id < count; id++) {
            h = Hasher.mix(h, kinds[id]);
            h = Hasher.mix(h, as[id]);
            h = Hasher.mix(h, bs[id]);
            h = Hasher.mix(h, cs[id]);
        }
        return h;
    }

    /** Snapshot form: {@link Saved#EMPTY} while there are no relics. */
    public Saved save() {
        if (count == 0) {
            return Saved.EMPTY;
        }
        List<Row> rows = new ArrayList<>(count);
        for (int id = 0; id < count; id++) {
            rows.add(new Row(kinds[id], as[id], bs[id], cs[id]));
        }
        return new Saved(rows);
    }

    /**
     * Restores the relics, strictly: a carrier must be a live unit carrying one relic only, a holder a live finished
     * building, a ground cell inside {@code bounds}.
     */
    public void restore(Saved saved, EntityStore entities, BuildingStore buildings, MatchBounds bounds) {
        if (saved.rows().size() > MAX) {
            throw new IllegalArgumentException(
                    "a snapshot holds " + saved.rows().size() + " relics, over " + MAX);
        }
        count = 0;
        reindex();
        for (Row row : saved.rows()) {
            int id = count;
            switch (row.kind()) {
                case GROUND -> {
                    if (!bounds.contains(row.a() + 0.5, row.c() + 0.5)) {
                        throw new IllegalArgumentException("relic " + id + " lies outside the match");
                    }
                }
                case CARRIED -> {
                    if (!entities.isAlive(row.a())) {
                        throw new IllegalArgumentException("relic " + id + " is carried by a unit that is not alive");
                    }
                    if (carriedBy(row.a()) >= 0) {
                        throw new IllegalArgumentException("a unit carries two relics: " + row.a());
                    }
                }
                case HELD -> {
                    if (!BuildingStore.isBuilding(row.a())
                            || !buildings.alive(row.a())
                            || buildings.state(row.a()) != BuildingStore.COMPLETE) {
                        throw new IllegalArgumentException("relic " + id + " is held in a building that is not alive");
                    }
                }
                default -> throw new IllegalArgumentException("relic " + id + " has kind " + row.kind());
            }
            count++;
            set(id, row.kind(), row.a(), row.b(), row.c());
        }
    }

    private void set(int id, int kind, int a, int b, int c) {
        kinds[id] = kind;
        as[id] = a;
        bs[id] = b;
        cs[id] = c;
        reindex();
    }

    private void check(int id) {
        if (id < 0 || id >= count) {
            throw new IndexOutOfBoundsException("relic " + id + " of " + count);
        }
    }
}
