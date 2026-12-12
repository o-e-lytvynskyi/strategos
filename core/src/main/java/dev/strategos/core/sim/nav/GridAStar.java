package dev.strategos.core.sim.nav;

import dev.strategos.core.shared.HotPath;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;

/**
 * A* over the surfaces of a {@link SurfaceGrid} (04 §9.3, spec §5.6). Eight neighbours along the grid's links; a step
 * costs 1 or √2 times the destination's factor (shallow water 4, a door 1.5, slow ground 2), plus 0.5 for a rise of 4
 * sixteenths or more and 0.1 per point of the destination's cost code. The heuristic is the octile distance to the goal
 * column with weight 1: no step costs less than its distance, so the first goal-column node expanded ends a cheapest
 * path. The open set is a binary heap ordered by f, then h, then node id.
 *
 * <p>Scratch state is kept per discovered node in arrays that grow with the search, and found through a primitive
 * open-addressing map whose entries are stamped with the search they belong to: memory follows the cap, never the grid,
 * nothing is cleared between searches, and the map is never iterated, so its layout cannot reach a result. One instance
 * per thread ({@code JobScratch}).
 *
 * <p>A search that expands {@code cap} nodes without reaching the goal returns {@link PathStatus#PARTIAL} to the
 * expanded node with the least h (then g, then id); one that runs out of nodes returns {@link PathStatus#NO_PATH} to
 * that node. Either is {@code NO_PATH} with no path when that node is the start.
 */
@HotPath
public final class GridAStar {
    static final double SQRT2 = Math.sqrt(2.0);
    private static final int INITIAL = 4_096;

    /** What a search found: the nodes from the start to the end, the end's cost, and the expansions. */
    public static final class Result {
        private final PathStatus status;
        private final int[] nodes;
        private final double cost;
        private final int expansions;

        Result(PathStatus status, int[] nodes, double cost, int expansions) {
            this.status = status;
            this.nodes = nodes;
            this.cost = cost;
            this.expansions = expansions;
        }

        public PathStatus status() {
            return status;
        }

        /** The path's nodes, start first; the result's own array, not a copy. */
        public int[] nodes() {
            return nodes;
        }

        public double cost() {
            return cost;
        }

        public int expansions() {
            return expansions;
        }
    }

    private int[] node = new int[INITIAL];
    private int[] column = new int[INITIAL];
    private double[] g = new double[INITIAL];
    private double[] h = new double[INITIAL];
    private double[] f = new double[INITIAL];
    private int[] parent = new int[INITIAL];
    private int[] heapAt = new int[INITIAL];
    private boolean[] closed = new boolean[INITIAL];
    private int size;

    private int[] heap = new int[INITIAL];
    private int heapSize;

    private int[] keys = new int[INITIAL * 2];
    private int[] values = new int[INITIAL * 2];
    private int[] stamps = new int[INITIAL * 2];
    private int stamp;

    private int goalX;
    private int goalZ;

    /**
     * The cheapest path from node {@code from} to any surface of column ({@code goalX}, {@code goalZ}), expanding at
     * most {@code cap} nodes.
     */
    public Result search(SurfaceGrid grid, int from, int goalX, int goalZ, int cap) {
        return run(grid, from, goalX, goalZ, -1, -1, -1, cap, null, Double.POSITIVE_INFINITY);
    }

    /**
     * As {@link #search(SurfaceGrid, int, int, int, int)}, for a unit that may also cross the gates of {@code pass}
     * (PATH-12): beside a gate, a crossing to the surfaces across it at the door's cost. Null: no gates.
     */
    public Result search(SurfaceGrid grid, int from, int goalX, int goalZ, int cap, GateLinks.@Nullable Pass pass) {
        return run(grid, from, goalX, goalZ, -1, -1, -1, cap, pass, Double.POSITIVE_INFINITY);
    }

    /**
     * As {@link #search(SurfaceGrid, int, int, int, int)}, giving up with {@link PathStatus#NO_PATH} once no path of
     * a cost below {@code bound} can remain (the least estimate in the open set has reached it): a caller after the
     * cheapest of several goals passes the best cost so far, and a goal that cannot beat it costs little to refuse.
     */
    public Result searchBelow(SurfaceGrid grid, int from, int goalX, int goalZ, int cap, double bound) {
        return run(grid, from, goalX, goalZ, -1, -1, -1, cap, null, bound);
    }

    /**
     * The cheapest path from node {@code from} to any surface of column ({@code goalX}, {@code goalZ}) through the
     * surfaces of page ({@code pageX}, {@code pageZ}) only: a hierarchical path's refinement inside one page.
     */
    public Result searchInPage(SurfaceGrid grid, int from, int goalX, int goalZ, int pageX, int pageZ, int cap) {
        return run(grid, from, goalX, goalZ, -1, pageX, pageZ, cap, null, Double.POSITIVE_INFINITY);
    }

    /** As {@link #searchInPage}, to node {@code to} itself. */
    public Result searchInPage(SurfaceGrid grid, int from, int to, int pageX, int pageZ, int cap) {
        return run(grid, from, grid.nodeX(to), grid.nodeZ(to), to, pageX, pageZ, cap, null, Double.POSITIVE_INFINITY);
    }

    private Result run(
            SurfaceGrid grid,
            int from,
            int goalX,
            int goalZ,
            int goalNode,
            int pageX,
            int pageZ,
            int cap,
            GateLinks.@Nullable Pass pass,
            double bound) {
        this.goalX = goalX;
        this.goalZ = goalZ;
        size = 0;
        heapSize = 0;
        if (++stamp == 0) {
            Arrays.fill(stamps, 0);
            stamp = 1;
        }
        int start = slot(from, grid.nodeX(from), grid.nodeZ(from));
        g[start] = 0;
        f[start] = h[start];
        parent[start] = -1;
        push(start);
        int best = start;
        int expansions = 0;
        while (heapSize > 0) {
            int s = pop();
            if (f[s] >= bound) { // the heuristic never overestimates: nothing cheaper than the bound is left
                return new Result(PathStatus.NO_PATH, new int[0], 0, expansions);
            }
            closed[s] = true;
            expansions++;
            int x = column[s] >>> 16;
            int z = column[s] & 0xFFFF;
            if (goalNode >= 0 ? node[s] == goalNode : x == goalX && z == goalZ) {
                return new Result(PathStatus.OK, path(s), g[s], expansions);
            }
            if (better(s, best)) {
                best = s;
            }
            if (expansions >= cap) {
                return end(PathStatus.PARTIAL, best, start, expansions);
            }
            int layer = SurfaceGrid.nodeLayer(node[s]);
            int here = grid.surface(x, z, layer);
            int hereBase = grid.base(x, z);
            for (int dir = 0; dir < Dir.COUNT; dir++) {
                int nl = grid.neighbour(x, z, layer, dir);
                if (nl < 0) {
                    continue;
                }
                int nx = x + Dir.dx(dir);
                int nz = z + Dir.dz(dir);
                if (pageX >= 0 && ((nx >> 4) != pageX || (nz >> 4) != pageZ)) {
                    continue;
                }
                int n = slot(grid.node(nx, nz, nl), nx, nz);
                if (closed[n]) {
                    continue; // no step cost for a neighbour already settled
                }
                relax(s, n, step(here, grid.surface(nx, nz, nl), dir, (grid.base(nx, nz) - hereBase) * 16));
            }
            int gate = pass == null ? -1 : pass.indexOf(node[s]);
            if (pass != null && gate >= 0) { // beside a gate it may use: across it, at the door's cost
                int[] across = pass.targets(gate);
                double[] costs = pass.costs(gate);
                for (int k = 0; k < across.length; k++) {
                    relax(s, slot(across[k], grid.nodeX(across[k]), grid.nodeZ(across[k])), costs[k]);
                }
            }
        }
        return end(PathStatus.NO_PATH, best, start, expansions);
    }

    /** Offers slot {@code n} a path through {@code s} at {@code stepCost} more. */
    private void relax(int s, int n, double stepCost) {
        if (closed[n]) {
            return;
        }
        double ng = g[s] + stepCost;
        if (heapAt[n] < 0 && parent[n] == -2) { // discovered just now
            g[n] = ng;
            f[n] = ng + h[n];
            parent[n] = s;
            push(n);
        } else if (ng < g[n]) {
            g[n] = ng;
            f[n] = ng + h[n];
            parent[n] = s;
            up(heapAt[n]);
        }
    }

    /** The cost of a step in direction {@code dir} from surface {@code from} onto surface {@code to}. */
    static double step(int from, int to, int dir) {
        return step(from, to, dir, 0);
    }

    /** As {@link #step(int, int, int)}; {@code lift} is how much higher {@code to}'s page band lies, in sixteenths. */
    static double step(int from, int to, int dir, int lift) {
        double factor = switch (Surface.kind(to)) {
            case Surface.SHALLOW_WATER -> 4.0;
            case Surface.DOOR -> 1.5;
            case Surface.SLOW -> 2.0;
            default -> 1.0;
        };
        double cost = (Dir.diagonal(dir) ? SQRT2 : 1.0) * factor;
        if (Surface.floor(to) + lift - Surface.floor(from) >= 4) {
            cost += 0.5;
        }
        return cost + 0.1 * Surface.cost(to);
    }

    /** The octile distance between two columns. */
    static double octile(int x0, int z0, int x1, int z1) {
        int dx = Math.abs(x1 - x0);
        int dz = Math.abs(z1 - z0);
        return Math.max(dx, dz) + (SQRT2 - 1.0) * Math.min(dx, dz);
    }

    private Result end(PathStatus status, int best, int start, int expansions) {
        if (best == start) {
            return new Result(PathStatus.NO_PATH, new int[0], 0, expansions);
        }
        return new Result(status, path(best), g[best], expansions);
    }

    /** Least h, then least g, then the lower node id. */
    private boolean better(int a, int b) {
        if (h[a] != h[b]) {
            return h[a] < h[b];
        }
        if (g[a] != g[b]) {
            return g[a] < g[b];
        }
        return node[a] < node[b];
    }

    private int[] path(int end) {
        int length = 0;
        for (int s = end; s >= 0; s = parent[s]) {
            length++;
        }
        int[] nodes = new int[length];
        for (int s = end, i = length - 1; s >= 0; s = parent[s], i--) {
            nodes[i] = node[s];
        }
        return nodes;
    }

    /** The slot of node {@code id} in this search, made on first sight with parent -2 and its heuristic. */
    private int slot(int id, int x, int z) {
        int mask = keys.length - 1;
        int i = mix(id) & mask;
        while (stamps[i] == stamp) {
            if (keys[i] == id) {
                return values[i];
            }
            i = (i + 1) & mask;
        }
        if (size == node.length) {
            grow();
            return slot(id, x, z);
        }
        int s = size++;
        keys[i] = id;
        values[i] = s;
        stamps[i] = stamp;
        node[s] = id;
        column[s] = x << 16 | z;
        g[s] = Double.POSITIVE_INFINITY;
        h[s] = octile(x, z, goalX, goalZ);
        parent[s] = -2;
        heapAt[s] = -1;
        closed[s] = false;
        return s;
    }

    /** Doubles the slot arrays and rebuilds the map at twice their length, keeping it at most half full. */
    private void grow() {
        int capacity = node.length * 2;
        node = Arrays.copyOf(node, capacity);
        column = Arrays.copyOf(column, capacity);
        g = Arrays.copyOf(g, capacity);
        h = Arrays.copyOf(h, capacity);
        f = Arrays.copyOf(f, capacity);
        parent = Arrays.copyOf(parent, capacity);
        heapAt = Arrays.copyOf(heapAt, capacity);
        closed = Arrays.copyOf(closed, capacity);
        heap = Arrays.copyOf(heap, capacity);
        keys = new int[capacity * 2];
        values = new int[capacity * 2];
        stamps = new int[capacity * 2];
        int mask = keys.length - 1;
        for (int s = 0; s < size; s++) {
            int i = mix(node[s]) & mask;
            while (stamps[i] == stamp) {
                i = (i + 1) & mask;
            }
            keys[i] = node[s];
            values[i] = s;
            stamps[i] = stamp;
        }
    }

    private static int mix(int id) {
        int x = id * 0x9E3779B9;
        return x ^ (x >>> 16);
    }

    private boolean less(int a, int b) {
        if (f[a] != f[b]) {
            return f[a] < f[b];
        }
        if (h[a] != h[b]) {
            return h[a] < h[b];
        }
        return node[a] < node[b];
    }

    private void push(int s) {
        heap[heapSize] = s;
        heapAt[s] = heapSize;
        up(heapSize++);
    }

    private int pop() {
        int top = heap[0];
        heapAt[top] = -1;
        int last = heap[--heapSize];
        if (heapSize > 0) {
            heap[0] = last;
            heapAt[last] = 0;
            down(0);
        }
        return top;
    }

    private void up(int i) {
        int s = heap[i];
        while (i > 0) {
            int p = (i - 1) >>> 1;
            int ps = heap[p];
            if (!less(s, ps)) {
                break;
            }
            heap[i] = ps;
            heapAt[ps] = i;
            i = p;
        }
        heap[i] = s;
        heapAt[s] = i;
    }

    private void down(int i) {
        int s = heap[i];
        while (true) {
            int c = 2 * i + 1;
            if (c >= heapSize) {
                break;
            }
            if (c + 1 < heapSize && less(heap[c + 1], heap[c])) {
                c++;
            }
            if (!less(heap[c], s)) {
                break;
            }
            heap[i] = heap[c];
            heapAt[heap[c]] = i;
            i = c;
        }
        heap[i] = s;
        heapAt[s] = i;
    }
}
