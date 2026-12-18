package dev.strategos.core.sim.order;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Vec2d;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Each unit's order queue (ORD-02, 04 §7.4, spec §5.9), by handle index: a ring of at most {@value #MAX} orders, each
 * a kind ({@link OrderKind}), a target on the ground plane, a group id (0 for an order given to one unit alone) and the
 * unit's slot in its group (0 until ORD-03's slots). An attack also holds the unit it attacks, and its slot is the
 * attacker's place round that unit (CMB-02); its place on the ground is where the attacker walks to, which the machine
 * moves as the target does. A patrol also holds the points it loops through, its anchors, and its slot is the leg it is
 * on (ORD-07); a ground attack holds its cell as its one anchor and its place is where the
 * unit walks to fire from (CMB-15). The first is the current order, which the unit's machine carries out; the others wait
 * their turn. Replaces M0's single order, which is a queue of one.
 */
public final class OrderQueues {
    /** The most orders a unit holds. */
    public static final int MAX = 16;

    private int[] head = new int[0];
    private int[] count = new int[0];
    private byte[] kinds = new byte[0]; // per unit MAX entries, at i * MAX + its ring position
    private double[] xs = new double[0];
    private double[] zs = new double[0];
    private int[] groups = new int[0];
    private int[] slots = new int[0];
    private int[] targets = new int[0];
    private Vec2d[][] anchors = new Vec2d[0][]; // per order like kinds; empty for an order with none
    private final Vec2d[] none = new Vec2d[0]; // the anchors of an order with none, shared

    /** One order as a save keeps it; {@code target} is the attacked unit's handle, 0 for any other kind. */
    @CoreApi
    public record Order(int kind, double x, double z, int group, int slot, int target, List<Vec2d> anchors) {
        public Order {
            anchors = List.copyOf(anchors);
        }

        /** An order that has no anchors. */
        public Order(int kind, double x, double z, int group, int slot, int target) {
            this(kind, x, z, group, slot, target, List.of());
        }

        /** An order that attacks no unit. */
        public Order(int kind, double x, double z, int group, int slot) {
            this(kind, x, z, group, slot, 0);
        }
    }

    /**
     * The part of a unit's queue its save keeps beside the current order's place: that order's kind, group, slot and
     * attacked unit, and the orders after it. {@link #NONE} for M0's single order, a move.
     */
    @CoreApi
    public record Saved(int kind, int group, int slot, int target, List<Order> next, List<Vec2d> anchors) {
        public static final Saved NONE = new Saved(OrderKind.MOVE, 0, 0, 0, List.of());

        /** A current order with no anchors. */
        public Saved(int kind, int group, int slot, int target, List<Order> next) {
            this(kind, group, slot, target, next, List.of());
        }

        /** A current move's rest, as M1 saved it. */
        public Saved(int group, int slot, List<Order> next) {
            this(OrderKind.MOVE, group, slot, 0, next);
        }

        public Saved {
            next = List.copyOf(next);
            anchors = List.copyOf(anchors);
            if (next.size() >= MAX) {
                throw new IllegalArgumentException(
                        next.size() + " orders after the current one, more than " + (MAX - 1));
            }
        }
    }

    public void ensureCapacity(int size) {
        if (size > head.length) {
            int capacity = Math.max(size, head.length * 2);
            head = Arrays.copyOf(head, capacity);
            count = Arrays.copyOf(count, capacity);
            kinds = Arrays.copyOf(kinds, capacity * MAX);
            xs = Arrays.copyOf(xs, capacity * MAX);
            zs = Arrays.copyOf(zs, capacity * MAX);
            groups = Arrays.copyOf(groups, capacity * MAX);
            slots = Arrays.copyOf(slots, capacity * MAX);
            targets = Arrays.copyOf(targets, capacity * MAX);
            int held = anchors.length;
            anchors = Arrays.copyOf(anchors, capacity * MAX);
            Arrays.fill(anchors, held, anchors.length, none);
        }
    }

    /** How many orders unit {@code i} holds, the current one included. */
    public int size(int i) {
        return count[i];
    }

    /** The current order's kind, {@link OrderKind#NONE} when the queue is empty. */
    public int kind(int i) {
        return count[i] == 0 ? OrderKind.NONE : kinds[at(i, 0)];
    }

    public double targetX(int i) {
        return count[i] == 0 ? 0 : xs[at(i, 0)];
    }

    public double targetZ(int i) {
        return count[i] == 0 ? 0 : zs[at(i, 0)];
    }

    public int group(int i) {
        return count[i] == 0 ? 0 : groups[at(i, 0)];
    }

    public int slot(int i) {
        return count[i] == 0 ? 0 : slots[at(i, 0)];
    }

    /** The unit the current order attacks, 0 for any other order. */
    public int target(int i) {
        return count[i] == 0 ? 0 : targets[at(i, 0)];
    }

    /** How many anchor points the current order holds. */
    public int anchorCount(int i) {
        return count[i] == 0 ? 0 : anchors[at(i, 0)].length;
    }

    /** The {@code k}th anchor of the current order. */
    public Vec2d anchor(int i, int k) {
        return anchors[at(i, 0)][k];
    }

    /** Adds a point to the current order without changing its place in the queue. */
    public void addAnchor(int i, Vec2d point) {
        int at = at(i, 0);
        Vec2d[] points = anchors[at];
        anchors[at] = Arrays.copyOf(points, points.length + 1);
        anchors[at][points.length] = point;
    }

    /** Clears the current order's anchor points. */
    public void clearAnchors(int i) {
        anchors[at(i, 0)] = none;
    }

    /** The current order's slot is {@code slot}: a patrol's leg. */
    public void setSlot(int i, int slot) {
        slots[at(i, 0)] = slot;
    }

    /** The current order's place on the ground moves to (x, z): an attacker's walk follows its target. */
    public void setPlace(int i, double x, double z) {
        int at = at(i, 0);
        xs[at] = x;
        zs[at] = z;
    }

    /** The current attack turns on {@code target}, from place {@code slot} round it. */
    public void retarget(int i, int target, int slot) {
        int at = at(i, 0);
        targets[at] = target;
        slots[at] = slot;
    }

    /** The {@code k}th order of unit {@code i}, 0 being the current one. */
    public Order order(int i, int k) {
        if (k < 0 || k >= count[i]) {
            throw new IndexOutOfBoundsException("order " + k + " of a queue of " + count[i]);
        }
        int at = at(i, k);
        return new Order(kinds[at], xs[at], zs[at], groups[at], slots[at], targets[at], anchorList(at));
    }

    /** The current order finishes and the queue is cleared; the new order is the only one. */
    public void replace(int i, int kind, double x, double z, int group, int slot) {
        replace(i, kind, x, z, group, slot, 0);
    }

    /** As {@link #replace(int, int, double, double, int, int)}, for an order that attacks {@code target}. */
    public void replace(int i, int kind, double x, double z, int group, int slot, int target) {
        replace(i, kind, x, z, group, slot, target, List.of());
    }

    /** As {@link #replace(int, int, double, double, int, int, int)}, for an order that holds {@code anchors}. */
    public void replace(int i, int kind, double x, double z, int group, int slot, int target, List<Vec2d> anchors) {
        clear(i);
        put(i, 0, kind, x, z, group, slot, target, anchors);
        count[i] = 1;
    }

    /** Units {@code i} and {@code j} trade the places of their current orders: targets and place numbers (ORD-03). */
    public void tradePlaces(int i, int j) {
        int a = at(i, 0);
        int b = at(j, 0);
        double x = xs[a];
        double z = zs[a];
        int slot = slots[a];
        xs[a] = xs[b];
        zs[a] = zs[b];
        slots[a] = slots[b];
        xs[b] = x;
        zs[b] = z;
        slots[b] = slot;
    }

    /** A single move to (x, z), alone: the arrival latch's walk back and M0's orders. */
    public void replaceMove(int i, double x, double z) {
        replace(i, OrderKind.MOVE, x, z, 0, 0);
    }

    /** Appends an order; false, and nothing changes, when the unit already holds {@value #MAX}. */
    public boolean queue(int i, int kind, double x, double z, int group, int slot) {
        return queue(i, kind, x, z, group, slot, 0);
    }

    /** As {@link #queue(int, int, double, double, int, int)}, for an order that attacks {@code target}. */
    public boolean queue(int i, int kind, double x, double z, int group, int slot, int target) {
        return queue(i, kind, x, z, group, slot, target, List.of());
    }

    /** As {@link #queue(int, int, double, double, int, int, int)}, for an order that holds {@code anchors}. */
    public boolean queue(int i, int kind, double x, double z, int group, int slot, int target, List<Vec2d> anchors) {
        if (count[i] == MAX) {
            return false;
        }
        put(i, count[i], kind, x, z, group, slot, target, anchors);
        count[i]++;
        return true;
    }

    /**
     * Puts an order before the current one, which resumes after it; false, and nothing changes, when the unit already
     * holds {@value #MAX}.
     */
    public boolean pushFront(int i, int kind, double x, double z, int group, int slot) {
        return pushFront(i, kind, x, z, group, slot, 0);
    }

    /** As {@link #pushFront(int, int, double, double, int, int)}, for an order that attacks {@code target}. */
    public boolean pushFront(int i, int kind, double x, double z, int group, int slot, int target) {
        return pushFront(i, kind, x, z, group, slot, target, List.of());
    }

    /** As {@link #pushFront(int, int, double, double, int, int, int)}, for an order that holds {@code anchors}. */
    public boolean pushFront(
            int i, int kind, double x, double z, int group, int slot, int target, List<Vec2d> anchors) {
        if (count[i] == MAX) {
            return false;
        }
        head[i] = (head[i] + MAX - 1) % MAX;
        count[i]++;
        put(i, 0, kind, x, z, group, slot, target, anchors);
        return true;
    }

    /** Drops the current order: the next, if any, becomes current. */
    public void pop(int i) {
        if (count[i] == 0) {
            return;
        }
        put(i, 0, OrderKind.NONE, 0, 0, 0, 0, 0);
        head[i] = (head[i] + 1) % MAX;
        count[i]--;
        if (count[i] == 0) {
            head[i] = 0;
        }
    }

    /** Every order goes. */
    public void clear(int i) {
        for (int k = 0; k < count[i]; k++) {
            put(i, k, OrderKind.NONE, 0, 0, 0, 0, 0);
        }
        head[i] = 0;
        count[i] = 0;
    }

    /** What a save keeps of unit {@code i}'s queue besides the current order's place. */
    public Saved saved(int i) {
        int kind = count[i] == 0 ? OrderKind.MOVE : kind(i);
        if (count[i] <= 1 && kind == OrderKind.MOVE && group(i) == 0 && slot(i) == 0) {
            return Saved.NONE;
        }
        List<Order> next = new ArrayList<>(count[i]);
        for (int k = 1; k < count[i]; k++) {
            next.add(order(i, k));
        }
        return new Saved(kind, group(i), slot(i), target(i), next, count[i] == 0 ? List.of() : anchorList(at(i, 0)));
    }

    /** Unit {@code i}'s queue as saved: the current order to (x, z), if any, then the saved orders after it. */
    public void restore(int i, double x, double z, Saved saved) {
        clear(i);
        replace(i, saved.kind(), x, z, saved.group(), saved.slot(), saved.target(), saved.anchors());
        for (Order o : saved.next()) {
            queue(i, o.kind(), o.x(), o.z(), o.group(), o.slot(), o.target(), o.anchors());
        }
    }

    private List<Vec2d> anchorList(int at) {
        return anchors[at].length == 0 ? List.of() : List.of(anchors[at]);
    }

    private void put(int i, int k, int kind, double x, double z, int group, int slot, int target) {
        put(i, k, kind, x, z, group, slot, target, List.of());
    }

    private void put(int i, int k, int kind, double x, double z, int group, int slot, int target, List<Vec2d> held) {
        int at = at(i, k);
        anchors[at] = held.isEmpty() ? none : held.toArray(none);
        kinds[at] = (byte) kind;
        xs[at] = x;
        zs[at] = z;
        groups[at] = group;
        slots[at] = slot;
        targets[at] = target;
    }

    private int at(int i, int k) {
        return i * MAX + (head[i] + k) % MAX;
    }
}
