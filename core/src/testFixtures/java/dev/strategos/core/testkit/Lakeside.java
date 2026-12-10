package dev.strategos.core.testkit;

import dev.strategos.core.content.MapWaypoint;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TerrainHash;
import dev.strategos.core.content.TerrainJob;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.sim.map.MapChecker;
import dev.strategos.core.sim.nav.Material;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.NavOverlay;
import dev.strategos.core.sim.nav.SurfaceGrid;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * The lake map {@code strategos:lakeside} (PATH-14, M14 T21): 384², 64 high, a central lake with two islands, the
 * naval content's map. The terrain is a quarter turn's symmetry about its centre ((x, z) to (383 - z, x)) apart from the
 * islands, which are a half turn's: the four starts, one on each side of the lake, stand on equal terms.
 *
 * <p>The lake is round with four lobes towards the starts; its water is two deep (the bed at 9, so a ship floats) up to
 * the bank on the four sides facing a start, where a dock goes, and has a wading fringe (one deep, bed at 10) of up to
 * six blocks on the diagonals, which a unit walks across. Two islands, each 22 across at its centre and 5 high at its
 * top, stand in deep water with no fringe: they are reached by water only. Each start, a level pad at 15 with its
 * civic centre, its two groves of nine oaks, eight berry bushes and the room for six fields, lies 35 blocks from the
 * shore, with a {@code dock_<n>} site on the water at the shore and two {@code shoal_<n>} sites in the lake for the
 * fishing boats' shoals (T22). {@code n} is the start's slot: slots 0 and 1 are across the lake from each other, as are
 * 2 and 3, so a two-player match takes the pair.
 *
 * <p>It is the source of truth: {@code MapgenDriver} writes the package from it, and L1 checks it ({@link
 * #checkerInput}). As {@link FirstSkirmish}'s, heights change by at most one block between neighbouring columns and
 * grass is never under another block.
 */
public final class Lakeside {
    public static final int SIZE = 384;
    public static final int HEIGHT = 64;
    public static final int TILE = 32;
    public static final int VERSION = 1;
    public static final String ID = "strategos:lakeside";

    public static final int WATER_TOP = 11;
    public static final int BASE = 15;
    public static final int DEEP_BED = 9;
    public static final int SHALLOW_BED = 10;

    /** The first start; the others are its quarter turns. */
    public static final int START_X = 62;

    public static final int START_Z = 200;

    /** The slot order of the four quarter turns: slot n holds turn {@code TURNS[n]}, so 0 and 1, 2 and 3 are opposite. */
    private static final int[] TURNS = {0, 2, 1, 3};

    private static final int[] PAD = {44, 170, 80, 230};
    private static final int[] ROOM = {52, 206, 77, 226};
    /** The first island's centre and radius; the second is its half turn. */
    public static final int ISLAND_X = 150;

    public static final int ISLAND_Z = 196;

    public static final int ISLAND_RADIUS = 22;

    private static final String[] KINDS = {"wood", "stone", "iron", "food"};
    /** Where each dropsite waypoint lies from the first start. */
    private static final int[][] DROPSITE = {{-20, -6}, {-8, -14}, {8, -18}, {-12, 12}};

    private final byte[] blocks = new byte[SIZE * SIZE * HEIGHT];
    private final int[] ground = new int[SIZE * SIZE];
    private final int[] top = new int[SIZE * SIZE];
    private final Map<String, MapWaypoint> waypoints = new TreeMap<>();
    private final List<StartSlot> startSlots;

    private Lakeside() {
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                terrain(x, z);
            }
        }
        for (int turn = 0; turn < 4; turn++) {
            groves(turn);
        }
        noGrassUnderBlocks();
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                int y = HEIGHT - 1;
                while (y > 0 && block(x, y, z) == FirstSkirmish.AIR) {
                    y--;
                }
                top[x * SIZE + z] = y;
            }
        }
        List<StartSlot> starts = new ArrayList<>();
        for (int slot = 0; slot < 4; slot++) {
            int turn = TURNS[slot];
            int[] at = turned(START_X, START_Z, turn);
            starts.add(new StartSlot(at[0], floor(at[0], at[1]), at[1], (270 + 90 * turn) % 360));
            for (int k = 0; k < KINDS.length; k++) {
                int[] offset = rotated(DROPSITE[k][0], DROPSITE[k][1], turn);
                int x = at[0] + offset[0];
                int z = at[1] + offset[1];
                waypoints.put("dropsite_" + KINDS[k] + "_" + slot, new MapWaypoint(x, floor(x, z), z));
            }
            int[] dock = turned(dockX(), START_Z, turn);
            waypoints.put(MapChecker.DOCK_PREFIX + slot, new MapWaypoint(dock[0], WATER_TOP + 1, dock[1]));
        }
        startSlots = List.copyOf(starts);
        waypoints.put("shoal_0", new MapWaypoint(150, WATER_TOP + 1, 150));
        waypoints.put("shoal_1", new MapWaypoint(mirror(150), WATER_TOP + 1, mirror(150)));
    }

    public static Lakeside generate() {
        return new Lakeside();
    }

    public static int mirror(int c) {
        return SIZE - 1 - c;
    }

    public byte block(int x, int y, int z) {
        return blocks[(x * SIZE + z) * HEIGHT + y];
    }

    /** The highest block of a column that is not air. */
    public int top(int x, int z) {
        return top[x * SIZE + z];
    }

    /** The ground's top block (a lake's bed), under any tree or bush. */
    public int groundTop(int x, int z) {
        return ground[x * SIZE + z];
    }

    /** The lowest block a tile stores for a column: the lowest that is not stone (as {@link FirstSkirmish}'s). */
    public int lowestStored(int x, int z) {
        int highest = top(x, z);
        for (int y = 0; y < highest; y++) {
            if (block(x, y, z) != FirstSkirmish.STONE) {
                return block(x, y, z) == FirstSkirmish.AIR ? y - 1 : y;
            }
        }
        return highest;
    }

    public List<StartSlot> startSlots() {
        return startSlots;
    }

    public Map<String, MapWaypoint> waypoints() {
        return Map.copyOf(waypoints);
    }

    public String terrainHash() {
        return TerrainHash.of(SIZE, SIZE, HEIGHT, (x, y, z) -> block(x, y, z) & 0xFF);
    }

    /** Whether the column holds water: a lake's bed. */
    public boolean wet(int x, int z) {
        return block(x, WATER_TOP, z) == FirstSkirmish.WATER;
    }

    /** The jobs the manifest documents and the checker verifies: each start's deposits and the room for its fields. */
    public List<TerrainJob> terrainJobs() {
        List<TerrainJob> jobs = new ArrayList<>();
        for (StartSlot start : startSlots) {
            jobs.add(TerrainJob.resource("wood", start.x(), start.z(), MapChecker.RESOURCE_RADIUS, 1_000));
            jobs.add(TerrainJob.resource("food", start.x(), start.z(), MapChecker.RESOURCE_RADIUS, 600));
            jobs.add(TerrainJob.resource("stone", start.x(), start.z(), MapChecker.RESOURCE_RADIUS, 1_000));
            jobs.add(TerrainJob.resource("iron", start.x(), start.z(), MapChecker.RESOURCE_RADIUS, 1_000));
        }
        for (int turn : TURNS) {
            int[] a = turned(ROOM[0], ROOM[1], turn);
            int[] b = turned(ROOM[2], ROOM[3], turn);
            jobs.add(TerrainJob.room(
                    Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[0], b[0]), Math.max(a[1], b[1]), 6, 9));
        }
        return jobs;
    }

    /** The terrain as block classes, as the mod's table classifies these blocks: for L1. */
    public VoxelWorld voxels() {
        VoxelWorld world = new VoxelWorld(SIZE, HEIGHT, SIZE);
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                for (int y = 0; y <= top(x, z); y++) {
                    byte b = block(x, y, z);
                    if (b != FirstSkirmish.AIR) {
                        world.set(x, y, z, classOf(b));
                    }
                    Material m = materialOf(b);
                    if (m != null) {
                        world.material(x, y, z, m);
                    }
                }
            }
        }
        return world;
    }

    /**
     * The checker's reading of this map: the surfaces for every mobility class (the naval one as a match builds it), the
     * ground, the terrain's logs and bushes with {@code extra} (the scenario's deposits and animals), the dropsite
     * sites, the jobs and the dock sites.
     */
    public MapChecker.Input checkerInput(List<MapChecker.Site> extra) {
        VoxelWorld world = voxels();
        Map<MobilityClass, SurfaceGrid> grids = new EnumMap<>(MobilityClass.class);
        for (MobilityClass mobility : MobilityClass.land()) {
            grids.put(mobility, world.grid(mobility, NavOverlay.EMPTY));
        }
        grids.put(MobilityClass.NAVAL, world.waterGrid(NavOverlay.EMPTY));
        List<MapChecker.Site> resources = new ArrayList<>(extra);
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                int logs = 0;
                for (int y = groundTop(x, z) + 1; y <= top(x, z); y++) {
                    byte b = block(x, y, z);
                    if (b == FirstSkirmish.LOG) {
                        logs++;
                    } else if (b == FirstSkirmish.BUSH) {
                        resources.add(new MapChecker.Site("food", x, z, FirstSkirmish.BUSH_FOOD));
                    }
                }
                if (logs > 0) {
                    resources.add(new MapChecker.Site("wood", x, z, (double) logs * FirstSkirmish.LOG_WOOD));
                }
            }
        }
        List<Map<String, MapWaypoint>> dropsites = new ArrayList<>();
        for (int slot = 0; slot < startSlots.size(); slot++) {
            Map<String, MapWaypoint> sites = new TreeMap<>();
            for (String kind : KINDS) {
                sites.put(kind, waypoints.get("dropsite_" + kind + "_" + slot));
            }
            dropsites.add(sites);
        }
        MapChecker.Columns columns = new MapChecker.Columns() {
            @Override
            public int groundTop(int x, int z) {
                return Lakeside.this.groundTop(x, z);
            }

            @Override
            public boolean clear(int x, int z) {
                return top(x, z) == groundTop(x, z);
            }
        };
        return new MapChecker.Input(
                startSlots, grids, columns, resources, dropsites, terrainJobs(), MapChecker.docks(waypoints));
    }

    private static short classOf(byte b) {
        return switch (b) {
            case FirstSkirmish.WATER -> VoxelFixtures.WATER;
            case FirstSkirmish.LEAVES -> VoxelFixtures.LEAVES;
            case FirstSkirmish.BUSH -> VoxelFixtures.BUSH;
            case FirstSkirmish.AIR -> VoxelFixtures.AIR;
            default -> VoxelFixtures.SOLID;
        };
    }

    private static @Nullable Material materialOf(byte b) {
        return switch (b) {
            case FirstSkirmish.LOG -> ProvingGround.LOG_MATERIAL;
            case FirstSkirmish.LEAVES -> ProvingGround.LEAF_MATERIAL;
            case FirstSkirmish.BUSH -> ProvingGround.BUSH_MATERIAL;
            default -> null;
        };
    }

    /** The column's blocks: stone, the ground's top (grass, or sand for a bed), and a lake's water up to {@code WATER_TOP}. */
    private void terrain(int x, int z) {
        int bed = bed(x, z);
        int g = bed > 0 ? bed : ground(x, z);
        ground[x * SIZE + z] = g;
        for (int y = 0; y < g; y++) {
            set(x, y, z, FirstSkirmish.STONE);
        }
        if (bed > 0) {
            set(x, g, z, FirstSkirmish.SAND);
            for (int y = g + 1; y <= WATER_TOP; y++) {
                set(x, y, z, FirstSkirmish.WATER);
            }
        } else {
            set(x, g, z, FirstSkirmish.GRASS);
        }
    }

    /** The bed of a lake column (9 deep, 10 in the fringe), 0 for a column of land (an island's included). */
    private static int bed(int x, int z) {
        if (onIsland(x, z)) {
            return 0;
        }
        double edge = edgeDistance(x, z);
        if (edge >= 0) {
            return 0;
        }
        return edge >= -fringe(x, z) ? SHALLOW_BED : DEEP_BED;
    }

    private static boolean onIsland(int x, int z) {
        return islandDistance(x, z) <= ISLAND_RADIUS * ISLAND_RADIUS;
    }

    /** The squared distance to the nearer island's centre; the second island is the first turned a half turn. */
    private static int islandDistance(int x, int z) {
        int a = (x - ISLAND_X) * (x - ISLAND_X) + (z - ISLAND_Z) * (z - ISLAND_Z);
        int b = (x - mirror(ISLAND_X)) * (x - mirror(ISLAND_X)) + (z - mirror(ISLAND_Z)) * (z - mirror(ISLAND_Z));
        return Math.min(a, b);
    }

    /**
     * The signed distance of a column from the lake's shore, negative in the lake: its radius from the centre less the
     * shore's, 90 blocks, 95 towards a start and 85 between two. Computed from the doubled offsets from the centre, whole
     * numbers, so a quarter turn gives the very same value.
     */
    private static double edgeDistance(int x, int z) {
        long a = square(2L * x - (SIZE - 1));
        long b = square(2L * z - (SIZE - 1));
        double radius = Math.sqrt((double) (a + b)) / 2;
        return radius - (90 + 5 * lobes(a, b));
    }

    /** The cosine of four times the angle about the centre of the offsets whose squares are {@code a} and {@code b}. */
    private static double lobes(long a, long b) {
        return (double) (a * a - 6 * a * b + b * b) / (double) ((a + b) * (a + b));
    }

    /** The wading fringe's width: none towards a start, six between two. */
    private static int fringe(int x, int z) {
        long a = square(2L * x - (SIZE - 1));
        long b = square(2L * z - (SIZE - 1));
        return (int) Math.round(3 * (1 - lobes(a, b)));
    }

    private static long square(long v) {
        return v * v;
    }

    /**
     * The ground's top on land: quarter-turn-symmetric low hills, the start pads level at 15, an island's hill, and the
     * banks, which climb one block per two blocks from the lake's level.
     */
    private static int ground(int x, int z) {
        if (onIsland(x, z)) {
            int d = (int) Math.floor(Math.sqrt(islandDistance(x, z)));
            return Math.max(WATER_TOP, Math.min(WATER_TOP + 5, WATER_TOP + (ISLAND_RADIUS - d) / 2));
        }
        double hills = 0;
        int padDistance = Integer.MAX_VALUE;
        for (int turn = 0; turn < 4; turn++) {
            int[] p = turned(x, z, turn);
            hills += 0.45 * DetMath.sin(2 * Math.PI * p[0] / 89 + 0.4)
                    + 0.45 * DetMath.sin(2 * Math.PI * p[1] / 67 + 1.1)
                    + 0.3 * DetMath.sin(2 * Math.PI * (p[0] + p[1]) / 53 + 2.1);
            padDistance = Math.min(padDistance, distance(p[0], p[1], PAD[0], PAD[1], PAD[2], PAD[3]));
        }
        int g = BASE + (int) Math.round(0.5 * hills);
        g = Math.max(BASE - padDistance, Math.min(g, BASE + padDistance));
        int bank = WATER_TOP + Math.floorDiv((int) Math.floor(edgeDistance(x, z)), 2);
        return Math.max(WATER_TOP, Math.min(g, bank));
    }

    /** The block (x, z) is turned a quarter turn {@code turn} times: (x, z) to (383 - z, x) each time. */
    static int[] turned(int x, int z, int turn) {
        int px = x;
        int pz = z;
        for (int k = 0; k < turn; k++) {
            int next = mirror(pz);
            pz = px;
            px = next;
        }
        return new int[] {px, pz};
    }

    /** The offset (dx, dz) turned {@code turn} quarter turns: (dx, dz) to (-dz, dx) each time. */
    private static int[] rotated(int dx, int dz, int turn) {
        int px = dx;
        int pz = dz;
        for (int k = 0; k < turn; k++) {
            int next = -pz;
            pz = px;
            px = next;
        }
        return new int[] {px, pz};
    }

    /** The first start's row's first deep water column: where its dock's water side lies. */
    private int dockX() {
        int x = START_X;
        while (bed(x, START_Z) != DEEP_BED) {
            x++;
        }
        return x;
    }

    /**
     * Near each start two groves of nine oaks, 6 apart, west of its pad's centre, and eight berry bushes by the room for
     * its fields; all within 48 blocks, clear of the scenario's deposits and animals.
     */
    private void groves(int turn) {
        for (int cx = 0; cx < 3; cx++) {
            for (int cz = 0; cz < 3; cz++) {
                int trunk = 4 + (cx + cz) % 2;
                oak(turned(START_X - 34 + cx * 6, START_Z - 24 + cz * 6, turn), trunk);
                oak(turned(START_X - 34 + cx * 6, START_Z + 18 + cz * 6, turn), trunk);
            }
        }
        for (int dx : new int[] {-17, -14}) {
            for (int dz : new int[] {6, 9, 12, 15}) {
                int[] at = turned(START_X + dx, START_Z + dz, turn);
                set(at[0], groundTop(at[0], at[1]) + 1, at[1], FirstSkirmish.BUSH);
            }
        }
    }

    /** An oak as {@link FirstSkirmish}'s: a trunk, a 5 x 5 canopy two deep without its corners, 3 x 3, a cross. */
    private void oak(int[] at, int trunk) {
        int x = at[0];
        int z = at[1];
        int g = groundTop(x, z);
        int crown = g + trunk;
        for (int y = g + 1; y <= crown; y++) {
            set(x, y, z, FirstSkirmish.LOG);
        }
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                boolean corner = Math.abs(dx) == 2 && Math.abs(dz) == 2;
                if (!corner) {
                    leaf(x + dx, crown - 1, z + dz);
                    leaf(x + dx, crown, z + dz);
                }
                if (Math.abs(dx) <= 1 && Math.abs(dz) <= 1) {
                    leaf(x + dx, crown + 1, z + dz);
                }
                if (Math.abs(dx) + Math.abs(dz) <= 1) {
                    leaf(x + dx, crown + 2, z + dz);
                }
            }
        }
    }

    private void leaf(int x, int y, int z) {
        if (block(x, y, z) == FirstSkirmish.AIR) {
            set(x, y, z, FirstSkirmish.LEAVES);
        }
    }

    /** Grass with a block on it would turn to dirt on a random tick, so it is dirt from the start. */
    private void noGrassUnderBlocks() {
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                int g = groundTop(x, z);
                if (block(x, g, z) == FirstSkirmish.GRASS && block(x, g + 1, z) != FirstSkirmish.AIR) {
                    set(x, g, z, FirstSkirmish.DIRT);
                }
            }
        }
    }

    /** The Chebyshev distance from a column to a rectangle, 0 inside. */
    private static int distance(int x, int z, int x0, int z0, int x1, int z1) {
        int dx = Math.max(0, Math.max(x0 - x, x - x1));
        int dz = Math.max(0, Math.max(z0 - z, z - z1));
        return Math.max(dx, dz);
    }

    /** The block a unit stands in at a column: above its top. */
    private int floor(int x, int z) {
        return top(x, z) + 1;
    }

    private void set(int x, int y, int z, byte b) {
        blocks[(x * SIZE + z) * HEIGHT + y] = b;
    }
}
