package dev.strategos.core.sim.map;

import dev.strategos.core.content.StartSlot;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.econ.NodeDiscovery;
import dev.strategos.core.sim.econ.NodeStore;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.NavOverlay;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.nav.SurfacePage;
import dev.strategos.core.sim.nav.VoxelSlice;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.function.IntFunction;
import org.jspecify.annotations.Nullable;

/**
 * The start sites of a match without manifest starts (AI-16, M13 T15, spec §2.9): each computer player starts on the
 * flattest reachable {@value #WINDOW} x {@value #WINDOW} window of the space that has wood and stone in reach, at least
 * {@value #MIN_DISTANCE} blocks from every other start, ties broken by id. It runs once at the match's start, never in
 * a think.
 *
 * <p>The windows are the lattice of corners {@value #STRIDE} blocks apart, their id the corner's row-major index
 * ({@code z} then {@code x}). A window counts when all its columns are inside the space, at least {@value #LAND_WANTED}
 * percent of them are land ({@value #LAND_MIN} where no window has so much; water and hazards are not land, a column
 * under a tree is), and its middle is in the walkable region the fixed starts stand in (the region of the best window
 * when there are none): columns join through floors that differ by a block at most, as the AI's own walks do. A
 * window's cost is 32 per block of the span of its floors and one per 8 columns that are no land. Windows rank by
 * whether they have wood and stone in reach first ({@value #WOOD_NODES} trees within {@value #WOOD_REACH} blocks of
 * the middle, about the wood of an opening's buildings, and {@value #STONE_NODES} stone node within {@value
 * #STONE_REACH}), then by how rough the kit's clearing of {@value #KIT} blocks round the middle is (none up to {@value
 * #KIT_BAD_OK} columns that are not level standable land, see {@link #kitBad}, then a step for each {@value
 * #KIT_BAD_STEP} more), then by the wood still short, then by cost (the stone short costing two blocks of span), then
 * by id. With no window that keeps the distance the search gives
 * fewer starts than asked and the caller falls back to its own rule.
 */
@CoreApi
public final class StartSites {
    /** The side of a start's window, in blocks: the base the opening raises fits in it. */
    public static final int WINDOW = 48;

    /** The least distance between the middles of two starts, in blocks. */
    public static final int MIN_DISTANCE = 160;

    /** The lattice of corners the search looks at, in blocks. */
    public static final int STRIDE = 8;

    /** How far from a start's middle its wood and stone count, in blocks, and how many nodes of each it should have. */
    public static final int WOOD_REACH = 48;

    public static final int WOOD_NODES = 12;
    public static final int STONE_REACH = 64;
    public static final int STONE_NODES = 1;

    /** The half side of the kit's clearing: the opening's units stand within this many blocks of the middle. */
    static final int KIT = 12;

    /**
     * The columns of the kit's clearing that may be no level ground without costing rank (a tree or two, a puddle: 6 % of
     * its 625), and the step of rank for each further {@value #KIT_BAD_STEP}.
     */
    static final int KIT_BAD_OK = 40;

    static final int KIT_BAD_STEP = 8;

    /** What a stone node short of {@link #STONE_NODES} costs in a window's rank: two blocks of span. */
    static final int STONE_COST = 2 * 32;

    /**
     * The share of a window's columns that should be standable land, in percent, and the least that will do when no
     * window has the wanted share (a jungle's ponds): the kit stands and walks round the middle, and water takes it.
     */
    static final int LAND_WANTED = 90;

    static final int LAND_MIN = 60;

    /** The resource ids the reach counts: the economy's {@code wood} and {@code stone}. */
    static final String WOOD = "wood";

    static final String STONE = "stone";

    /** What a start reads of the space: its extent, where it may start, and the floors it stands on. */
    @CoreApi
    public interface Ground {
        int sizeX();

        int sizeZ();

        /** Whether column (x, z) is inside the space the match may use (an area's mask); true for a whole map. */
        boolean inside(int x, int z);

        /** The height a unit stands at in column (x, z), or {@link #NO_FLOOR}: water, a hazard, no ground. */
        int floor(int x, int z);

        /**
         * Whether column (x, z) counts as land for a window's share: everything but water and hazards. A column under a
         * tree (no clear surface, or a canopy over one) is land; it has no {@link #floor} only because nothing can stand
         * in it. Defaults to having a floor.
         */
        default boolean land(int x, int z) {
            return floor(x, z) != NO_FLOOR;
        }
    }

    /**
     * Whether a column with {@code surfaces} standable surfaces, the topmost being {@code top} (see {@link Surface}),
     * is land for {@link Ground#land}: only a single surface that is water, a hazard or never entered is not.
     */
    public static boolean landColumn(int surfaces, int top) {
        if (surfaces != 1) {
            return true; // none (a trunk) or overlapping (a canopy, an overhang): blocked by a tree or a roof, not wet
        }
        int kind = Surface.kind(top);
        return kind != Surface.SHALLOW_WATER
                && kind != Surface.DEEP_WATER
                && kind != Surface.HAZARD
                && Surface.passable(top);
    }

    /** No standable floor in a column. */
    public static final int NO_FLOOR = Integer.MIN_VALUE;

    /** A resource node's place: its resource id, match-local column. */
    @CoreApi
    public record Resource(String resource, int x, int z) {}

    private StartSites() {}

    /**
     * {@link Ground} of a surface grid: the surface of a column that has exactly one, no floor under water, on a hazard or
     * on a surface a unit never enters; heights in whole blocks from {@code minY} (0 for match-local ones).
     */
    public static Ground ofGrid(SurfaceGrid grid, int minY) {
        return new Ground() {
            @Override
            public int sizeX() {
                return grid.sizeX();
            }

            @Override
            public int sizeZ() {
                return grid.sizeZ();
            }

            @Override
            public boolean inside(int x, int z) {
                return true;
            }

            @Override
            public boolean land(int x, int z) {
                int n = grid.count(x, z);
                return landColumn(n, n == 0 ? 0 : grid.surface(x, z, n - 1));
            }

            @Override
            public int floor(int x, int z) {
                int n = grid.count(x, z);
                return n == 0 ? NO_FLOOR : floorOf(n, grid.surface(x, z, n - 1), grid.absFloor(x, z, n - 1), minY);
            }
        };
    }

    /** The floor of a column: its one standable surface {@code top} at {@code absFloor}, or {@link #NO_FLOOR}. */
    private static int floorOf(int surfaces, int top, int absFloor, int minY) {
        if (surfaces != 1) {
            return NO_FLOOR; // none, or overlapping surfaces (a canopy, an overhang): no clear place to stand
        }
        int kind = Surface.kind(top);
        if (kind == Surface.SHALLOW_WATER
                || kind == Surface.DEEP_WATER
                || kind == Surface.HAZARD
                || !Surface.passable(top)) {
            return NO_FLOOR;
        }
        return minY + absFloor / 16;
    }

    /** Whether a column is inside the space: an area's mask. */
    @FunctionalInterface
    @CoreApi
    public interface Inside {
        boolean at(int x, int z);
    }

    /**
     * What one pass over a space's captured pages found: the floor and land of every column and the wood and stone
     * nodes, kept as compact arrays while the pages themselves are dropped as they are read.
     */
    @CoreApi
    public static final class Scanned {
        private final int sizeX;
        private final int sizeZ;
        private final int[] floors;
        private final BitSet lands;
        private final List<Resource> resources;

        Scanned(int sizeX, int sizeZ, int[] floors, BitSet lands, List<Resource> resources) {
            this.sizeX = sizeX;
            this.sizeZ = sizeZ;
            this.floors = floors;
            this.lands = lands;
            this.resources = resources;
        }

        /** The wood and stone nodes, as {@link StartSites#resources} finds them. */
        public List<Resource> resources() {
            return resources;
        }

        /** The scan as a {@link Ground} with only the columns {@code inside} usable. */
        public Ground ground(Inside inside) {
            return new Ground() {
                @Override
                public int sizeX() {
                    return sizeX;
                }

                @Override
                public int sizeZ() {
                    return sizeZ;
                }

                @Override
                public boolean inside(int x, int z) {
                    return inside.at(x, z);
                }

                @Override
                public int floor(int x, int z) {
                    return floors[x * sizeZ + z];
                }

                @Override
                public boolean land(int x, int z) {
                    return lands.get(x * sizeZ + z);
                }
            };
        }
    }

    /**
     * One pass over the pages ({@code slices.apply(p)} is page {@code p}'s encoded slice, {@code pz * pagesX + px}, null
     * for a page not captured): each is decoded once, read for its columns' floors and land and for its nodes, and
     * dropped. A column's floor and land are what {@link #ofGrid} and {@link Ground#land} say of the same surface.
     */
    public static Scanned scan(int pagesX, int pagesZ, int minY, IntFunction<byte @Nullable []> slices) {
        int sx = pagesX * VoxelSlice.SIDE;
        int sz = pagesZ * VoxelSlice.SIDE;
        int[] floors = new int[sx * sz];
        Arrays.fill(floors, NO_FLOOR);
        BitSet lands = new BitSet(sx * sz);
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        EconomyRules economy = EconomyRules.DEFAULTS;
        NodeStore store = new NodeStore();
        NodeDiscovery.discover(store, economy, pagesX, pagesZ, minY, p -> {
            byte[] bytes = slices.apply(p);
            if (bytes == null) {
                return null;
            }
            VoxelSlice slice = VoxelSlice.decode(bytes);
            int px = p % pagesX;
            int pz = p / pagesX;
            SurfacePage page = builder.build(slice, NavOverlay.EMPTY, new PageCoord(px, pz));
            for (int cx = 0; cx < VoxelSlice.SIDE; cx++) {
                for (int cz = 0; cz < VoxelSlice.SIDE; cz++) {
                    int column = SurfacePage.column(cx, cz);
                    int n = page.count(column);
                    int top = n == 0 ? 0 : page.surface(column, n - 1);
                    int at = (px * VoxelSlice.SIDE + cx) * sz + pz * VoxelSlice.SIDE + cz;
                    floors[at] = n == 0 ? NO_FLOOR : floorOf(n, top, page.absFloor(column, n - 1), minY);
                    lands.set(at, landColumn(n, top));
                }
            }
            return slice;
        });
        return new Scanned(sx, sz, floors, lands, nodesOf(store, economy));
    }

    /**
     * The wood and stone nodes the slices hold, found as a match finds them (default economy): one {@link Resource} per
     * tree and per rock, at its anchor. {@code slices} gives page {@code p}'s slice ({@code pz * pagesX + px}), null for
     * a page not captured.
     */
    public static List<Resource> resources(int pagesX, int pagesZ, int minY, IntFunction<@Nullable VoxelSlice> slices) {
        EconomyRules economy = EconomyRules.DEFAULTS;
        NodeStore store = new NodeStore();
        NodeDiscovery.discover(store, economy, pagesX, pagesZ, minY, slices);
        return nodesOf(store, economy);
    }

    private static List<Resource> nodesOf(NodeStore store, EconomyRules economy) {
        List<Resource> out = new ArrayList<>();
        for (int id = 1; id <= store.count(); id++) {
            String resource = economy.resources().get(store.resource(id)).id();
            if (resource.equals(WOOD) || resource.equals(STONE)) {
                out.add(new Resource(
                        resource, (int) Math.floor(store.anchorX(id)), (int) Math.floor(store.anchorZ(id))));
            }
        }
        return out;
    }

    /**
     * Starts for slots {@code fixed.size()} to {@code count - 1}, after the {@code fixed} ones (the human's, already
     * placed), each facing {@code yaw}. Returns {@code fixed} followed by as many starts as the space has room for.
     */
    public static List<StartSlot> pick(
            Ground ground, List<Resource> nodes, List<StartSlot> fixed, int count, float yaw) {
        return pickQualified(ground, nodes, fixed, count, yaw).starts();
    }

    /**
     * The starts of {@link #pick} and, for each, whether it qualifies: a window of {@value #WINDOW} blocks that meets
     * {@value #LAND_WANTED} % land, with {@value #WOOD_NODES} trees within {@value #WOOD_REACH} blocks and {@value
     * #STONE_NODES} stone node within {@value #STONE_REACH} blocks. A fixed start counts as qualified (it was not
     * chosen here). An unqualified start is the best the area has; an AI there may not be able to build.
     */
    public static Picked pickQualified(
            Ground ground, List<Resource> nodes, List<StartSlot> fixed, int count, float yaw) {
        int sx = ground.sizeX();
        int sz = ground.sizeZ();
        int[] floor = new int[sx * sz];
        for (int x = 0; x < sx; x++) {
            for (int z = 0; z < sz; z++) {
                floor[x * sz + z] = ground.inside(x, z) ? ground.floor(x, z) : NO_FLOOR;
            }
        }
        boolean[] land = new boolean[sx * sz];
        for (int x = 0; x < sx; x++) {
            for (int z = 0; z < sz; z++) {
                land[x * sz + z] = ground.inside(x, z) && ground.land(x, z);
            }
        }
        Cells wood = new Cells(sx, sz);
        Cells stone = new Cells(sx, sz);
        for (Resource r : nodes) {
            if (r.x() >= 0 && r.z() >= 0 && r.x() < sx && r.z() < sz) {
                (r.resource().equals(WOOD) ? wood : stone).add(r.x(), r.z());
            }
        }
        // with no fixed start to stay with, the region of the best window anywhere (not the largest region: the wood
        // may
        // be on a smaller one)
        boolean[] standable = new boolean[sx * sz];
        for (int k = 0; k < standable.length; k++) {
            standable[k] = floor[k] != NO_FLOOR;
        }
        int prefer = -1;
        for (int landMin : new int[] {LAND_WANTED, LAND_MIN}) {
            int[] first = best(windows(ground, floor, land, standable, sx, sz, landMin), List.of(), wood, stone);
            if (first != null) {
                prefer = first[1] * sz + first[2];
                break;
            }
        }
        boolean[] walkable = walkable(floor, sx, sz, fixed, prefer);
        List<StartSlot> out = new ArrayList<>(fixed);
        List<Boolean> qualified = new ArrayList<>(Collections.nCopies(fixed.size(), Boolean.TRUE));
        List<List<int[]>> passes = List.of(
                windows(ground, floor, land, walkable, sx, sz, LAND_WANTED),
                windows(ground, floor, land, walkable, sx, sz, LAND_MIN));
        while (out.size() < count) {
            int[] best = null;
            for (List<int[]> windows : passes) {
                best = best(windows, out, wood, stone);
                if (best != null) {
                    break;
                }
            }
            if (best == null) {
                break;
            }
            boolean wanted = passes.get(0).contains(best); // found by the LAND_WANTED pass
            boolean inReach = wood.within(best[1], best[2], WOOD_REACH) >= WOOD_NODES
                    && stone.within(best[1], best[2], STONE_REACH) >= STONE_NODES;
            out.add(new StartSlot(best[1], floor[best[1] * sz + best[2]], best[2], yaw));
            qualified.add(wanted && inReach);
        }
        return new Picked(out, qualified);
    }

    /**
     * How many windows of the space qualify, wherever they are: {@value #WINDOW} blocks square on the lattice, at least
     * {@value #LAND_WANTED} percent land, {@value #WOOD_NODES} trees within {@value #WOOD_REACH} blocks of the middle and
     * {@value #STONE_NODES} stone node within {@value #STONE_REACH}. Unlike {@link #pickQualified} it ignores the
     * walkable region, the kit's clearing and the distance to other starts: zero proves the terrain has no place for an
     * AI that builds.
     */
    public static int qualifyingWindows(Ground ground, List<Resource> nodes) {
        int sx = ground.sizeX();
        int sz = ground.sizeZ();
        int[] floor = new int[sx * sz];
        boolean[] land = new boolean[sx * sz];
        boolean[] anywhere = new boolean[sx * sz];
        Cells wood = new Cells(sx, sz);
        Cells stone = new Cells(sx, sz);
        for (int x = 0; x < sx; x++) {
            for (int z = 0; z < sz; z++) {
                boolean in = ground.inside(x, z);
                floor[x * sz + z] = in ? ground.floor(x, z) : NO_FLOOR;
                land[x * sz + z] = in && ground.land(x, z);
                anywhere[x * sz + z] = true;
            }
        }
        for (Resource r : nodes) {
            if (r.x() >= 0 && r.z() >= 0 && r.x() < sx && r.z() < sz) {
                (r.resource().equals(WOOD) ? wood : stone).add(r.x(), r.z());
            }
        }
        int n = 0;
        for (int[] w : windows(ground, floor, land, anywhere, sx, sz, LAND_WANTED)) {
            if (wood.within(w[1], w[2], WOOD_REACH) >= WOOD_NODES
                    && stone.within(w[1], w[2], STONE_REACH) >= STONE_NODES) {
                n++;
            }
        }
        return n;
    }

    /**
     * The starts {@link #pickQualified} found, with one flag each: whether it qualifies.
     *
     * @param starts the fixed starts, then the picks
     * @param qualified one flag per start, in the same order
     */
    @CoreApi
    public record Picked(List<StartSlot> starts, List<Boolean> qualified) {}

    private static int @Nullable [] best(List<int[]> windows, List<StartSlot> out, Cells wood, Cells stone) {
        int[] best = null;
        long bestKey = Long.MAX_VALUE;
        for (int[] w : windows) { // {id, cx, cz, span}
            if (!farFromAll(out, w[1], w[2])) {
                continue;
            }
            int woodShort = Math.max(0, WOOD_NODES - wood.within(w[1], w[2], WOOD_REACH));
            int stoneShort = Math.max(0, STONE_NODES - stone.within(w[1], w[2], STONE_REACH));
            int rough = w[4] <= KIT_BAD_OK ? 0 : Math.min(w[4] / KIT_BAD_STEP, 63);
            long cost = w[3] + (long) stoneShort * STONE_COST;
            long reach = woodShort == 0 && stoneShort == 0 ? 0 : 1;
            long key = (reach << 62)
                    | ((long) rough << 56)
                    | ((long) woodShort << 48)
                    | (Math.min(cost, 0xFFFF) << 32)
                    | w[0];
            if (key < bestKey) {
                bestKey = key;
                best = w;
            }
        }
        return best;
    }

    /**
     * How many columns of the clearing of {@value #KIT} blocks round the middle, where the opening's units stand, are
     * not level standable ground: no floor (water, a canopy, a trunk) or a floor that differs from the middle's by more
     * than two blocks. The kit is put down at the start's height, so units over a drop or a pond hover or drown and never
     * move.
     */
    private static int kitBad(int[] floor, int sz, int cx, int cz) {
        int middle = floor[cx * sz + cz];
        int bad = 0;
        for (int x = cx - KIT; x <= cx + KIT; x++) {
            for (int z = cz - KIT; z <= cz + KIT; z++) {
                int f = floor[x * sz + z];
                if (f == NO_FLOOR || Math.abs(f - middle) > 2) {
                    bad++;
                }
            }
        }
        return bad;
    }

    /** The windows that count: {id, middle x, middle z, span}, in id order. */
    private static List<int[]> windows(
            Ground ground, int[] floor, boolean[] land, boolean[] walkable, int sx, int sz, int landMin) {
        List<int[]> out = new ArrayList<>();
        int half = WINDOW / 2;
        int id = 0;
        for (int z0 = 0; z0 + WINDOW <= sz; z0 += STRIDE) {
            for (int x0 = 0; x0 + WINDOW <= sx; x0 += STRIDE, id++) {
                int cx = x0 + half;
                int cz = z0 + half;
                if (!walkable[cx * sz + cz]) {
                    continue;
                }
                int low = Integer.MAX_VALUE;
                int high = Integer.MIN_VALUE;
                int lands = 0;
                boolean inside = true;
                for (int x = x0; x < x0 + WINDOW && inside; x++) {
                    for (int z = z0; z < z0 + WINDOW; z++) {
                        if (!ground.inside(x, z)) {
                            inside = false;
                            break;
                        }
                        int f = floor[x * sz + z];
                        if (land[x * sz + z]) {
                            lands++;
                        }
                        if (f != NO_FLOOR) {
                            low = Math.min(low, f);
                            high = Math.max(high, f);
                        }
                    }
                }
                if (inside && lands * 100 >= WINDOW * WINDOW * landMin) {
                    out.add(new int[] {
                        id, cx, cz, (high - low) * 32 + (WINDOW * WINDOW - lands) / 8, kitBad(floor, sz, cx, cz)
                    });
                }
            }
        }
        return out;
    }

    /**
     * The columns of the walkable region the fixed starts stand in; with none, the region of column {@code prefer} (the best
     * window's middle), else the largest region. Columns
     * join as the AI's walks do: four neighbours, floors a block apart at most.
     */
    private static boolean[] walkable(int[] floor, int sx, int sz, List<StartSlot> fixed, int prefer) {
        int[] label = new int[sx * sz];
        int[] queue = new int[sx * sz];
        List<Integer> sizes = new ArrayList<>();
        sizes.add(0);
        for (int start = 0; start < label.length; start++) {
            if (floor[start] == NO_FLOOR || label[start] != 0) {
                continue;
            }
            int mark = sizes.size();
            int head = 0;
            int tail = 0;
            label[start] = mark;
            queue[tail++] = start;
            while (head < tail) {
                int k = queue[head++];
                int x = k / sz;
                int z = k % sz;
                for (int d = 0; d < 4; d++) {
                    int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0);
                    int nz = z + (d == 2 ? 1 : d == 3 ? -1 : 0);
                    if (nx < 0 || nz < 0 || nx >= sx || nz >= sz) {
                        continue;
                    }
                    int n = nx * sz + nz;
                    if (floor[n] != NO_FLOOR && label[n] == 0 && Math.abs(floor[n] - floor[k]) <= 1) {
                        label[n] = mark;
                        queue[tail++] = n;
                    }
                }
            }
            sizes.add(tail);
        }
        boolean[] keep = new boolean[sizes.size()];
        for (StartSlot s : fixed) {
            if (s.x() >= 0 && s.z() >= 0 && s.x() < sx && s.z() < sz) {
                keep[label[s.x() * sz + s.z()]] = true;
            }
        }
        keep[0] = false;
        if (fixed.isEmpty() || !anyKept(keep)) {
            int largest = prefer >= 0 ? label[prefer] : 0;
            if (largest == 0) {
                for (int m = 1; m < sizes.size(); m++) {
                    if (sizes.get(m) > sizes.get(largest)) {
                        largest = m;
                    }
                }
            }
            Arrays.fill(keep, false);
            keep[largest] = true;
            keep[0] = false;
        }
        boolean[] out = new boolean[sx * sz];
        for (int k = 0; k < out.length; k++) {
            out[k] = keep[label[k]];
        }
        return out;
    }

    private static boolean anyKept(boolean[] keep) {
        for (boolean b : keep) {
            if (b) {
                return true;
            }
        }
        return false;
    }

    private static boolean farFromAll(List<StartSlot> starts, int x, int z) {
        long least = (long) MIN_DISTANCE * MIN_DISTANCE;
        for (StartSlot s : starts) {
            long dx = (long) x - s.x();
            long dz = (long) z - s.z();
            if (dx * dx + dz * dz < least) {
                return false;
            }
        }
        return true;
    }

    /** Resource columns in 16-block buckets, counted within a radius of a point. */
    private static final class Cells {
        private final int bucketsX;
        private final int bucketsZ;
        private final int[][] points; // per bucket: packed x << 16 | z
        private final int[] sizes;

        Cells(int sx, int sz) {
            bucketsX = (sx >> 4) + 1;
            bucketsZ = (sz >> 4) + 1;
            points = new int[bucketsX * bucketsZ][];
            sizes = new int[bucketsX * bucketsZ];
        }

        void add(int x, int z) {
            int b = (x >> 4) * bucketsZ + (z >> 4);
            if (points[b] == null) {
                points[b] = new int[4];
            } else if (sizes[b] == points[b].length) {
                points[b] = Arrays.copyOf(points[b], sizes[b] * 2);
            }
            points[b][sizes[b]++] = (x << 16) | z;
        }

        int within(int cx, int cz, int radius) {
            long r2 = (long) radius * radius;
            int n = 0;
            for (int bx = Math.max(0, (cx - radius) >> 4); bx <= Math.min(bucketsX - 1, (cx + radius) >> 4); bx++) {
                for (int bz = Math.max(0, (cz - radius) >> 4); bz <= Math.min(bucketsZ - 1, (cz + radius) >> 4); bz++) {
                    int b = bx * bucketsZ + bz;
                    for (int k = 0; k < sizes[b]; k++) {
                        int dx = (points[b][k] >>> 16) - cx;
                        int dz = (points[b][k] & 0xFFFF) - cz;
                        if ((long) dx * dx + (long) dz * dz <= r2) {
                            n++;
                        }
                    }
                }
            }
            return n;
        }
    }
}
