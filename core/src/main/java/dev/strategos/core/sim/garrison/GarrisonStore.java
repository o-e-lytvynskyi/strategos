package dev.strategos.core.sim.garrison;

import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.build.BuildingStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.IntUnaryOperator;

/**
 * Who is inside which holder (BLD-16, UNIT-08): for each unit index the holder it sits in, and for each holder its
 * occupants in the order they went in, which is the order they come out. A holder is a building (a garrison) or a
 * unit (a transport's cargo, rules in {@code naval.Carriers}); its handle tells which, and {@link #holders} lists the
 * buildings only, {@link #carriers} the units. The unit keeps everything else it has: its
 * handle, hit points and order queue stay in their own stores. A unit the town bell called in is marked, so the all
 * clear lets out those and no others. Nothing is kept for a match nobody garrisons in, so such a
 * match saves and hashes as before.
 */
public final class GarrisonStore {
    private int[] building = new int[0]; // by unit index: the building handle, 0 for none
    private final Map<Integer, List<Integer>> occupants = new TreeMap<>(); // building handle -> unit handles, in order
    private boolean[] belled = new boolean[0]; // by unit index: went in at the bell's call
    private int total;
    private int belledTotal;
    private int carriedTotal; // the rows whose holder is a unit
    private final java.util.Set<Integer> unloading =
            new java.util.TreeSet<>(); // transports seen on a voyage to unload; never saved

    /**
     * One saved row: a unit, the building it is in and whether the bell called it in; rows come building by building,
     * in entry order.
     */
    public record Saved(int unit, int building, boolean bell) {
        public Saved {
            if (unit == 0 || building == 0) {
                throw new IllegalArgumentException("a garrison row needs a unit and a building");
            }
        }

        /** A unit that went in on its own order. */
        public Saved(int unit, int building) {
            this(unit, building, false);
        }
    }

    /** Grows the per-unit table to hold {@code size} indices. */
    public void ensureCapacity(int size) {
        if (size > building.length) {
            building = Arrays.copyOf(building, Math.max(size, building.length * 2));
            belled = Arrays.copyOf(belled, building.length);
        }
    }

    /** Whether nobody is inside any building. */
    public boolean empty() {
        return total == 0;
    }

    /** Whether unit {@code index} is inside a building. */
    public boolean inside(int index) {
        return index < building.length && building[index] != 0;
    }

    /** The building unit {@code index} is inside, or 0. */
    public int buildingOf(int index) {
        return index < building.length ? building[index] : 0;
    }

    /** Whether unit {@code index} is inside because the bell called it. */
    public boolean belled(int index) {
        return index < belled.length && belled[index];
    }

    /** How many units are inside building {@code handle}. */
    public int count(int handle) {
        List<Integer> list = occupants.get(handle);
        return list == null ? 0 : list.size();
    }

    /** Notes that transport {@code carrier} is on a voyage to unload; whether it was already noted. */
    public boolean noteUnloading(int carrier) {
        return !unloading.add(carrier);
    }

    /** Forgets the voyage of {@code carrier}; whether one was noted. */
    public boolean forgetUnloading(int carrier) {
        return unloading.remove(carrier);
    }

    /** The transports noted on a voyage to unload, ascending. */
    public int[] unloadingCarriers() {
        return unloading.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Whether any unit is inside another unit (a transport's cargo). */
    public boolean anyCarried() {
        return carriedTotal > 0;
    }

    /** Whether unit {@code index} is inside a unit rather than a building. */
    public boolean carried(int index) {
        return inside(index) && !BuildingStore.isBuilding(building[index]);
    }

    /** The buildings that hold anyone, by handle ascending. */
    public int[] holders() {
        return holders(true);
    }

    /** The units that hold anyone, by handle ascending. */
    public int[] carriers() {
        return holders(false);
    }

    private int[] holders(boolean buildings) {
        int n = 0;
        for (int handle : occupants.keySet()) {
            if (BuildingStore.isBuilding(handle) == buildings) {
                n++;
            }
        }
        int[] out = new int[n];
        int k = 0;
        for (int handle : occupants.keySet()) {
            if (BuildingStore.isBuilding(handle) == buildings) {
                out[k++] = handle;
            }
        }
        return out;
    }

    /** The {@code k}th unit inside holder {@code handle}, in the order they went in; {@code k} must be below {@link #count}. */
    public int occupantAt(int handle, int k) {
        List<Integer> list = occupants.get(handle);
        if (list == null || k < 0 || k >= list.size()) {
            throw new IndexOutOfBoundsException("holder " + handle + " has no occupant " + k);
        }
        return list.get(k);
    }

    /** The handles of the units inside building {@code handle}, in the order they went in. */
    public int[] occupants(int handle) {
        List<Integer> list = occupants.get(handle);
        if (list == null) {
            return new int[0];
        }
        int[] out = new int[list.size()];
        for (int k = 0; k < out.length; k++) {
            out[k] = list.get(k);
        }
        return out;
    }

    /** Unit {@code index}, whose handle is {@code unit}, goes inside building {@code handle}, after those already in. */
    public void add(int index, int unit, int handle) {
        add(index, unit, handle, false);
    }

    /** As {@link #add(int, int, int)}; {@code bell} when the town bell called the unit in. */
    public void add(int index, int unit, int handle, boolean bell) {
        ensureCapacity(index + 1);
        if (building[index] != 0) {
            throw new IllegalStateException("unit " + index + " is inside a building already");
        }
        building[index] = handle;
        if (bell) {
            belled[index] = true;
            belledTotal++;
        }
        occupants.computeIfAbsent(handle, h -> new ArrayList<>()).add(unit);
        total++;
        if (!BuildingStore.isBuilding(handle)) {
            carriedTotal++;
        }
    }

    /** Unit {@code index} is no longer inside: it came out, or it died. Nothing happens if it was not inside. */
    public void remove(int index) {
        if (!inside(index)) {
            return;
        }
        int handle = building[index];
        building[index] = 0;
        if (belled[index]) {
            belled[index] = false;
            belledTotal--;
        }
        List<Integer> list = occupants.get(handle);
        if (list != null) {
            for (int k = 0; k < list.size(); k++) {
                if (Handle.index(list.get(k)) == index) {
                    list.remove(/* index */ k);
                    break;
                }
            }
            if (list.isEmpty()) {
                occupants.remove(handle);
                unloading.remove(handle); // the last cargo is out: no voyage is left to note, however it left
            }
        }
        total--;
        if (!BuildingStore.isBuilding(handle)) {
            carriedTotal--;
        }
    }

    /** The rows, building by building, each building's units in entry order. */
    public List<Saved> save() {
        List<Saved> rows = new ArrayList<>(total);
        for (Map.Entry<Integer, List<Integer>> e : occupants.entrySet()) {
            for (int unit : e.getValue()) {
                rows.add(new Saved(unit, e.getKey(), belled(Handle.index(unit))));
            }
        }
        return rows;
    }

    /** Rows saved by {@link #save}; {@code indexOf} maps a unit handle to its index. */
    public void restore(List<Saved> rows, IntUnaryOperator indexOf) {
        for (Saved row : rows) {
            add(indexOf.applyAsInt(row.unit()), row.unit(), row.building(), row.bell());
        }
    }

    /** Folds the rows into hash {@code h}. */
    public long mix(long h) {
        h = Hasher.mix(h, 0x47415252L);
        for (Map.Entry<Integer, List<Integer>> e : occupants.entrySet()) {
            h = Hasher.mix(h, e.getKey());
            h = Hasher.mix(h, e.getValue().size());
            for (int unit : e.getValue()) {
                h = Hasher.mix(h, unit);
            }
        }
        if (belledTotal > 0) { // only once the bell called someone in, so older states keep their hashes
            h = Hasher.mix(h, 0x42454C4CL);
            for (List<Integer> list : occupants.values()) {
                for (int unit : list) {
                    if (belled(Handle.index(unit))) {
                        h = Hasher.mix(h, unit);
                    }
                }
            }
        }
        return h;
    }
}
