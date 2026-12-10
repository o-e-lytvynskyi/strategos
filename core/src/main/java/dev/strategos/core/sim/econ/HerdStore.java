package dev.strategos.core.sim.econ;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.EntityStore;
import dev.strategos.core.sim.IdentityStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The domestic animals of a match (ECO-12, M14 T15) and whose herd each is: animal handle to the faction that trained
 * it at a corral. While such an animal lives only its herd owner gathers it; the animals of the map and a wild kill
 * have no row and are open to everyone. Rows are kept in handle order, searched by bisection, and go when the animal
 * leaves the match. Empty while the match has no corral animal, so such a match saves and hashes as before.
 */
public final class HerdStore {
    /** The herd owner of an animal with no row. */
    public static final int NONE = -1;

    /** One saved animal, in handle order: its handle and its herd owner. */
    @CoreApi
    public record Row(int handle, int owner) {}

    /** The saved herds; empty while there are none. */
    @CoreApi
    public record Saved(List<Row> rows) {
        public static final Saved EMPTY = new Saved(List.of());

        public Saved {
            rows = List.copyOf(rows);
        }
    }

    private int[] handles = new int[16];
    private int[] owners = new int[16];
    private int count;

    public boolean empty() {
        return count == 0;
    }

    public int count() {
        return count;
    }

    /** The herd owner of animal {@code handle}, or {@link #NONE}. */
    public int owner(int handle) {
        if (count == 0) {
            return NONE;
        }
        int at = Arrays.binarySearch(handles, 0, count, handle);
        return at < 0 ? NONE : owners[at];
    }

    /** Animal {@code handle} joins {@code owner}'s herd. */
    public void set(int handle, int owner) {
        int at = Arrays.binarySearch(handles, 0, count, handle);
        if (at >= 0) {
            owners[at] = owner;
            return;
        }
        int pos = -at - 1;
        if (count == handles.length) {
            handles = Arrays.copyOf(handles, count * 2);
            owners = Arrays.copyOf(owners, count * 2);
        }
        System.arraycopy(handles, pos, handles, pos + 1, count - pos);
        System.arraycopy(owners, pos, owners, pos + 1, count - pos);
        handles[pos] = handle;
        owners[pos] = owner;
        count++;
    }

    /** Animal {@code handle} leaves its herd; nothing for one with no row. */
    public void remove(int handle) {
        if (count == 0) {
            return;
        }
        int at = Arrays.binarySearch(handles, 0, count, handle);
        if (at < 0) {
            return;
        }
        System.arraycopy(handles, at + 1, handles, at, count - at - 1);
        System.arraycopy(owners, at + 1, owners, at, count - at - 1);
        count--;
    }

    /** Folds the herds into {@code h}; returns {@code h} untouched while {@link #empty()}. */
    public long mix(long h) {
        if (count == 0) {
            return h;
        }
        h = Hasher.mix(h, 0x48455244L);
        h = Hasher.mix(h, count);
        for (int k = 0; k < count; k++) {
            h = Hasher.mix(h, handles[k]);
            h = Hasher.mix(h, owners[k]);
        }
        return h;
    }

    /** Snapshot form: {@link Saved#EMPTY} while there are no herds. */
    public Saved save() {
        if (count == 0) {
            return Saved.EMPTY;
        }
        List<Row> rows = new ArrayList<>(count);
        for (int k = 0; k < count; k++) {
            rows.add(new Row(handles[k], owners[k]));
        }
        return new Saved(rows);
    }

    /**
     * Restores the herds, strictly: rows in ascending handle order, each a living Gaia unit, its owner a player
     * faction of the match (one of {@code factions}).
     */
    public void restore(Saved saved, EntityStore entities, IdentityStore identity, int factions) {
        count = 0;
        int previous = Integer.MIN_VALUE;
        for (Row row : saved.rows()) {
            if (count > 0 && row.handle() <= previous) {
                throw new IllegalArgumentException("herd rows are not in handle order at " + row.handle());
            }
            if (!entities.isAlive(row.handle())) {
                throw new IllegalArgumentException("herd animal " + row.handle() + " is not alive");
            }
            if (identity.faction(Handle.index(row.handle())) != factions) {
                throw new IllegalArgumentException("herd animal " + row.handle() + " is not Gaia's");
            }
            if (row.owner() < 0 || row.owner() >= factions) {
                throw new IllegalArgumentException(
                        "herd animal " + row.handle() + " belongs to faction " + row.owner());
            }
            previous = row.handle();
            set(row.handle(), row.owner());
        }
    }
}
