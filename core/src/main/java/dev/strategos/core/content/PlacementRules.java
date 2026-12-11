package dev.strategos.core.content;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.DetMath;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Where a building may be placed (BLD-02, 04 §11.6, M3 spec §1.6 rows 12–13): one class for the client's prediction
 * and the server's verdict, which differ only in the {@link World} they read. The rules, in the order they are told:
 * every footprint column inside the match space, free of footprints (foundations included), nodes and reserved cells,
 * on land and explored; a floor spread of at most {@value #MAX_SPREAD} blocks ({@value #MAX_SPREAD_LARGE} for a civic
 * centre or a wall, M13 T15; the construction fills the foundation up to the highest floor, nothing is dug); a civic centre at least its spacing from
 * every other, any other building within its reach of one of its faction's civic centres; and the cost paid. The
 * column rules are told per cell, so a ghost colours each; the others fail every cell. A column under a building is
 * told as taken, not as without land, though the server's surfaces have none there.
 */
@CoreApi
public final class PlacementRules {
    /** The most a footprint's floor may rise across its columns, in blocks: houses, fields and the rest. */
    public static final double MAX_SPREAD = 2;

    /** The same for a civic centre and a wall (AI-16): the foundation fills up to the highest floor under it. */
    public static final double MAX_SPREAD_LARGE = 3;

    /** The template class of a wall segment: like a civic centre it may stand on a floor spread of {@link #MAX_SPREAD_LARGE}. */
    public static final String WALL_CLASS = "Wall";

    /** No standing floor in a column: water, or no ground at all. */
    public static final double NO_LAND = Double.NaN;

    /** A world that has no territory grid yet: the territory rule passes (the server, once it has one, decides). */
    public static final int NO_GRID = -2;

    /** {@code Placement/territory}: no territory rule, the builder's own land only, or its own or neutral land. */
    public static final int ANYWHERE = 0;

    public static final int OWN = 1;
    public static final int OWN_OR_NEUTRAL = 2;

    /**
     * The smallest water a shore building's water side may open on: a naval cell outside the footprint, touching it
     * (corners count), must lie in a water component of at least this many cells, so a one-cell inlet or an isolated
     * puddle is no berth. A ship needs a few lengths to turn; 16 is a 4 x 4 pool.
     */
    public static final int MIN_WATER_ROOM = 16;

    /** The rules, in the order a verdict tells the first that fails. */
    public enum Rule {
        INSIDE,
        FREE,
        LAND,
        EXPLORED,
        TERRITORY,
        FLAT,
        SPACING,
        AFFORDABLE;

        /** Where it comes in the order rules are told, 0 first; the declaration order, written out. */
        public int rank() {
            return switch (this) {
                case INSIDE -> 0;
                case FREE -> 1;
                case LAND -> 2;
                case EXPLORED -> 3;
                case TERRITORY -> 4;
                case FLAT -> 5;
                case SPACING -> 6;
                case AFFORDABLE -> 7;
            };
        }

        /** Whether the rule is judged per footprint column. */
        public boolean perCell() {
            return this == INSIDE || this == LAND || this == FREE || this == EXPLORED || this == TERRITORY;
        }
    }

    /** A civic centre that stands or is being built, and its faction. */
    public record Centre(Footprint at, int faction) {}

    /** What the rules read of the world. */
    public interface World {
        int sizeX();

        int sizeZ();

        /** The height a unit stands at in column (x, z), in blocks, or {@link #NO_LAND}. */
        double floor(int x, int z);

        /** Whether a footprint (a foundation's too), a node's block or a reserved cell takes column (x, z). */
        boolean occupied(int x, int z);

        boolean explored(int x, int z);

        /** Every civic centre of the match, foundations included. */
        List<Centre> civicCentres();

        /** The faction owning column (x, z)'s territory tile, -1 for neutral, {@link #NO_GRID} without a grid (TERR-02). */
        default int territory(int x, int z) {
            return NO_GRID;
        }

        /**
         * The height a ship floats at in column (x, z) when it is a water cell beside standable land (PATH-14's SHORE),
         * in blocks, or {@link #NO_LAND}: what a template with {@link Params#shore()} may stand its water side on.
         */
        default double shoreFloor(int x, int z) {
            return NO_LAND;
        }

        /**
         * Whether column (x, z) holds a naval cell in a water component of at least {@link #MIN_WATER_ROOM} cells: the
         * room a shore building's water side must open on. A world that cannot tell has none.
         */
        default boolean roomyWater(int x, int z) {
            return false;
        }
    }

    /**
     * What the template being placed asks: whether it is a civic centre, the spacing civic centres keep between their
     * centres, where it may stand ({@link #ANYWHERE}, {@link #OWN} or {@link #OWN_OR_NEUTRAL} territory, TERR-02), and
     * whether its faction can pay for it, the floor spread it may stand on ({@link #MAX_SPREAD} unless given), and
     * whether it is a shore building ({@code Placement/shore}, the dock): its footprint then stands on land and on
     * {@link World#shoreFloor shore} water, at least one column of each.
     */
    public record Params(
            boolean civicCentre, double spacing, int territory, boolean affordable, double maxSpread, boolean shore) {
        public Params(boolean civicCentre, double spacing, int territory, boolean affordable, double maxSpread) {
            this(civicCentre, spacing, territory, affordable, maxSpread, false);
        }

        public Params(boolean civicCentre, double spacing, int territory, boolean affordable) {
            this(civicCentre, spacing, territory, affordable, MAX_SPREAD, false);
        }
    }

    /**
     * A verdict: the first rule that fails, null for a placement that may go ahead, and per footprint column ({@code
     * cells}, each {@code x << 16 | z}, ascending) the first rule that fails there, null where none does.
     */
    public record Verdict(@Nullable Rule failed, List<Integer> cells, List<@Nullable Rule> perCell) {
        public Verdict {
            cells = List.copyOf(cells);
            perCell = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(perCell));
        }

        public boolean ok() {
            return failed == null;
        }
    }

    private PlacementRules() {}

    /** The verdict of {@code rule}, a civilisation's placement rule (CIV-05), for blueprint {@code b} at {@code at}. */
    public static Verdict check(
            PlacementRule rule, World world, Blueprint b, Footprint at, int faction, Params params) {
        return rule.check(world, b, at, faction, params);
    }

    /** Today's checks, the placement seam's default ({@link PlacementRule#DEFAULT}). */
    public static Verdict standard(World world, Blueprint b, Footprint at, int faction, Params params) {
        if (at.anchorX() < 0 || at.anchorZ() < 0) {
            return new Verdict(Rule.INSIDE, List.of(), List.of()); // columns are packed unsigned: none to tell
        }
        int[] cells = at.columns(b);
        Rule[] rules = new Rule[cells.length];
        double low = Double.POSITIVE_INFINITY;
        double high = Double.NEGATIVE_INFINITY;
        int dry = 0;
        int wet = 0;
        for (int k = 0; k < cells.length; k++) {
            int x = cells[k] >> 16;
            int z = cells[k] & 0xFFFF;
            if (x >= world.sizeX() || z >= world.sizeZ()) {
                rules[k] = Rule.INSIDE;
                continue;
            }
            if (world.occupied(x, z)) {
                rules[k] = Rule.FREE;
                continue;
            }
            double floor = world.floor(x, z);
            if (Double.isNaN(floor) && params.shore()) {
                floor = world.shoreFloor(x, z);
                wet += Double.isNaN(floor) ? 0 : 1;
            } else {
                dry++;
            }
            if (Double.isNaN(floor)) {
                rules[k] = Rule.LAND;
                continue;
            }
            low = Math.min(low, floor);
            high = Math.max(high, floor);
            if (!world.explored(x, z)) {
                rules[k] = Rule.EXPLORED;
            } else if (outside(world.territory(x, z), faction, params.territory())) {
                rules[k] = Rule.TERRITORY;
            }
        }
        if (params.shore() && (dry == 0 || wet == 0 || !opensOnRoomyWater(world, at, cells))) {
            // a shore building needs both its sides: all land is inland, all water has no land side
            for (int k = 0; k < rules.length; k++) {
                if (rules[k] == null || Rule.LAND.rank() < rules[k].rank()) {
                    rules[k] = Rule.LAND;
                }
            }
        }
        Rule failed = null;
        for (Rule r : rules) {
            if (r != null && (failed == null || r.rank() < failed.rank())) {
                failed = r;
            }
        }
        Rule whole = null;
        if (high - low > params.maxSpread() + 1e-9) {
            whole = Rule.FLAT;
        } else if (params.civicCentre() && tooClose(world, at, params.spacing())) {
            whole = Rule.SPACING;
        } else if (!params.affordable()) {
            whole = Rule.AFFORDABLE;
        }
        if (whole != null && (failed == null || whole.rank() < failed.rank())) {
            failed = whole;
        }
        if (whole != null) {
            for (int k = 0; k < rules.length; k++) {
                if (rules[k] == null || whole.rank() < rules[k].rank()) {
                    rules[k] = whole;
                }
            }
        }
        List<Integer> cellList = Arrays.stream(cells).boxed().toList();
        return new Verdict(failed, cellList, Arrays.asList(rules));
    }

    /** Whether a cell next to the footprint (diagonals too) and outside it is roomy water. */
    private static boolean opensOnRoomyWater(World world, Footprint at, int[] cells) {
        for (int x = at.anchorX() - 1; x <= at.anchorX() + at.spanX(); x++) {
            for (int z = at.anchorZ() - 1; z <= at.anchorZ() + at.spanZ(); z++) {
                if (x < 0 || z < 0 || x >= world.sizeX() || z >= world.sizeZ() || inside(cells, x, z)) {
                    continue;
                }
                if (world.roomyWater(x, z)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean inside(int[] cells, int x, int z) {
        int packed = (x << 16) | z;
        for (int cell : cells) {
            if (cell == packed) {
                return true;
            }
        }
        return false;
    }

    /** Whether another civic centre's centre is nearer than {@code spacing} to this footprint's. */
    private static boolean tooClose(World world, Footprint at, double spacing) {
        for (Centre c : world.civicCentres()) {
            double dx = centreX(c.at()) - centreX(at);
            double dz = centreZ(c.at()) - centreZ(at);
            if (DetMath.length(dx, dz) < spacing) {
                return true;
            }
        }
        return false;
    }

    /** Whether a column whose tile {@code owner} holds is outside where {@code mode} lets {@code faction} build. */
    static boolean outside(int owner, int faction, int mode) {
        if (owner == NO_GRID || mode == ANYWHERE) {
            return false;
        }
        return owner != faction && !(mode == OWN_OR_NEUTRAL && owner < 0);
    }

    /** The distance between two footprints' edges, 0 where they touch or overlap. */
    public static double gap(Footprint a, Footprint b) {
        double dx =
                Math.max(0, Math.max(a.anchorX() - (b.anchorX() + b.spanX()), b.anchorX() - (a.anchorX() + a.spanX())));
        double dz =
                Math.max(0, Math.max(a.anchorZ() - (b.anchorZ() + b.spanZ()), b.anchorZ() - (a.anchorZ() + a.spanZ())));
        return DetMath.length(dx, dz);
    }

    private static double centreX(Footprint f) {
        return f.anchorX() + f.spanX() / 2.0;
    }

    private static double centreZ(Footprint f) {
        return f.anchorZ() + f.spanZ() / 2.0;
    }
}
