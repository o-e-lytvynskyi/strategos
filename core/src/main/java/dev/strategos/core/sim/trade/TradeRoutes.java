package dev.strategos.core.sim.trade;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.unitai.UnitAi;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The trade routes under way (ECO-13, M14 T17): per trader (a unit handle) its home market and far market (building
 * handles), the leg it walks ({@link #OUT} to the far market, {@link #BACK} to the home one) and the cargo it carries,
 * in the treasury's thousandths. Cargo is not stock: it is credited to the owner's treasury ({@code Treasury.trade})
 * only where the trader arrives, so a trader that dies on the way takes nothing out of any counter. Rows are kept in
 * handle order, searched by bisection, and go when the trader leaves its route (another order, a market's loss) or the
 * match. Empty while no trader runs a route, so such a match saves and hashes as before.
 */
public final class TradeRoutes {
    /** Walking to the far market. */
    public static final int OUT = 0;

    /** Walking back to the home market. */
    public static final int BACK = 1;

    /** The leg or cargo of a unit with no row. */
    public static final int NONE = -1;

    /** One saved route, in handle order. */
    @CoreApi
    public record Row(int handle, int home, int far, int leg, long cargo) {}

    /** The saved routes; empty while there are none. */
    @CoreApi
    public record Saved(List<Row> rows) {
        public static final Saved EMPTY = new Saved(List.of());

        public Saved {
            rows = List.copyOf(rows);
        }
    }

    private int[] handles = new int[8];
    private int[] homes = new int[8];
    private int[] fars = new int[8];
    private int[] legs = new int[8];
    private long[] cargos = new long[8];
    private int count;

    public boolean empty() {
        return count == 0;
    }

    public int count() {
        return count;
    }

    private int find(int handle) {
        return count == 0 ? -1 : Arrays.binarySearch(handles, 0, count, handle);
    }

    public boolean has(int handle) {
        return find(handle) >= 0;
    }

    /** The home market of trader {@code handle}, or {@link #NONE}. */
    public int home(int handle) {
        int at = find(handle);
        return at < 0 ? NONE : homes[at];
    }

    /** The far market of trader {@code handle}, or {@link #NONE}. */
    public int far(int handle) {
        int at = find(handle);
        return at < 0 ? NONE : fars[at];
    }

    /** The leg trader {@code handle} walks, {@link #OUT} or {@link #BACK}, or {@link #NONE}. */
    public int leg(int handle) {
        int at = find(handle);
        return at < 0 ? NONE : legs[at];
    }

    /** What trader {@code handle} carries, in thousandths; 0 for one with no row. */
    public long cargo(int handle) {
        int at = find(handle);
        return at < 0 ? 0 : cargos[at];
    }

    /** The traders whose route names building {@code market} as home or far market, in handle order. */
    public int[] tradersOf(int market) {
        int n = 0;
        for (int k = 0; k < count; k++) {
            if (homes[k] == market || fars[k] == market) {
                n++;
            }
        }
        int[] out = new int[n];
        n = 0;
        for (int k = 0; k < count; k++) {
            if (homes[k] == market || fars[k] == market) {
                out[n++] = handles[k];
            }
        }
        return out;
    }

    /** Trader {@code handle} starts a route between {@code home} and {@code far}: outbound, empty-handed. */
    public void start(int handle, int home, int far) {
        int at = find(handle);
        if (at < 0) {
            int pos = -at - 1;
            if (count == handles.length) {
                int n = count * 2;
                handles = Arrays.copyOf(handles, n);
                homes = Arrays.copyOf(homes, n);
                fars = Arrays.copyOf(fars, n);
                legs = Arrays.copyOf(legs, n);
                cargos = Arrays.copyOf(cargos, n);
            }
            shift(pos, pos + 1, count - pos);
            handles[pos] = handle;
            count++;
            at = pos;
        }
        homes[at] = home;
        fars[at] = far;
        legs[at] = OUT;
        cargos[at] = 0;
    }

    /** Trader {@code handle} has arrived: it turns to the other leg carrying {@code cargo}. */
    public void turn(int handle, long cargo) {
        int at = find(handle);
        if (at < 0) {
            return;
        }
        legs[at] = legs[at] == OUT ? BACK : OUT;
        cargos[at] = cargo;
    }

    /** Trader {@code handle} leaves its route, its cargo lost; nothing for one with no row. */
    public void remove(int handle) {
        int at = find(handle);
        if (at < 0) {
            return;
        }
        shift(at + 1, at, count - at - 1);
        count--;
    }

    private void shift(int from, int to, int length) {
        System.arraycopy(handles, from, handles, to, length);
        System.arraycopy(homes, from, homes, to, length);
        System.arraycopy(fars, from, fars, to, length);
        System.arraycopy(legs, from, legs, to, length);
        System.arraycopy(cargos, from, cargos, to, length);
    }

    /** Folds the routes into {@code h}; returns {@code h} untouched while {@link #empty()}. */
    public long mix(long h) {
        if (count == 0) {
            return h;
        }
        h = Hasher.mix(h, 0x54524144L); // TRAD
        h = Hasher.mix(h, count);
        for (int k = 0; k < count; k++) {
            h = Hasher.mix(h, handles[k]);
            h = Hasher.mix(h, homes[k]);
            h = Hasher.mix(h, fars[k]);
            h = Hasher.mix(h, legs[k]);
            h = Hasher.mix(h, cargos[k]);
        }
        return h;
    }

    /** Snapshot form: {@link Saved#EMPTY} while there are no routes. */
    public Saved save() {
        if (count == 0) {
            return Saved.EMPTY;
        }
        List<Row> rows = new ArrayList<>(count);
        for (int k = 0; k < count; k++) {
            rows.add(new Row(handles[k], homes[k], fars[k], legs[k], cargos[k]));
        }
        return new Saved(rows);
    }

    /**
     * Restores the routes, strictly: rows in ascending handle order, each a living unit in the TRADING leaf whose
     * current order is a trade between the row's home and far markets, both living finished buildings, the leg 0 or 1
     * and the cargo not negative; and every unit in the TRADING leaf has a row. Called after the units and buildings.
     */
    public void restore(Saved saved, MatchState s) {
        count = 0;
        int previous = Integer.MIN_VALUE;
        for (Row row : saved.rows()) {
            String what = "trade row for " + Handle.toString(row.handle());
            if (count > 0 && row.handle() <= previous) {
                throw new IllegalArgumentException("trade rows are not in handle order at " + row.handle());
            }
            if (!s.entities().isAlive(row.handle())) {
                throw new IllegalArgumentException(what + ", which is no live unit");
            }
            int i = Handle.index(row.handle());
            if (s.ai().code(i) != UnitAi.TRADING.code()
                    || s.orders().kind(i) != OrderKind.TRADE
                    || s.orders().slot(i) != row.home()
                    || s.orders().target(i) != row.far()) {
                throw new IllegalArgumentException(what + ", whose state or order is no trade between its markets");
            }
            if (!finished(s, row.home()) || !finished(s, row.far())) {
                throw new IllegalArgumentException(what + " names a market that is no finished building");
            }
            if (row.leg() != OUT && row.leg() != BACK) {
                throw new IllegalArgumentException(what + " is on leg " + row.leg());
            }
            if (row.cargo() < 0) {
                throw new IllegalArgumentException(what + " carries " + row.cargo());
            }
            previous = row.handle();
            start(row.handle(), row.home(), row.far());
            int at = find(row.handle());
            legs[at] = row.leg();
            cargos[at] = row.cargo();
        }
        for (int i = 0; i < s.entities().highWater(); i++) {
            if (s.entities().aliveAt(i)
                    && s.ai().code(i) == UnitAi.TRADING.code()
                    && !has(s.entities().handleAt(i))) {
                throw new IllegalArgumentException(
                        "unit " + Handle.toString(s.entities().handleAt(i)) + " is TRADING with no trade row");
            }
        }
    }

    private static boolean finished(MatchState s, int building) {
        return BuildingStore.isBuilding(building)
                && s.buildings().alive(building)
                && s.buildings().state(building) == BuildingStore.COMPLETE;
    }
}
