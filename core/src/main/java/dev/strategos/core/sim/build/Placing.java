package dev.strategos.core.sim.build;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.PlacementRules;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.TerritoryGrid;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.econ.NodeStore;
import dev.strategos.core.sim.nav.Dir;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.territory.TerritorySystem;
import dev.strategos.core.sim.vision.VisionGrid;
import dev.strategos.core.sim.vision.VisionSystem;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/**
 * The server's side of placement (BLD-02): the match as {@link PlacementRules.World} reads it (the surface grid's top
 * floors, water no land; every building's footprint, foundations included, and every standing node block taken), a
 * template's {@link PlacementRules.Params}, the height a building's floor layer takes, and its builder slots.
 */
@CoreApi
public final class Placing {
    public static final String SPACING = "Placement/spacing";
    /** Where a template may stand (TERR-02): {@link PlacementRules#OWN} by default, a civic centre own or neutral. */
    public static final String TERRITORY = "Placement/territory";

    /** Non-zero for a shore building (the dock, PATH-14): half on land, half on water beside it. */
    public static final String SHORE = "Placement/shore";

    /** The token path of the buildings a worker may place: its build list (BLD-17, CMB-09). */
    public static final String BUILD_LIST = "Builder/buildings";

    private Placing() {}

    /** Whether any building covers this column, including a foundation or a passable field. */
    public static boolean buildingAt(MatchState state, int x, int z) {
        var buildings = state.buildings();
        for (int i = 0; i < buildings.capacity(); i++) {
            int handle = buildings.handleAt(i);
            if (handle == 0) continue;
            Footprint at = state.footprintOf(handle);
            if (x < at.anchorX()
                    || z < at.anchorZ()
                    || x >= at.anchorX() + at.spanX()
                    || z >= at.anchorZ() + at.spanZ()) continue;
            Blueprint b = state.blueprintOf(handle);
            for (int j = 0; j < b.count(); j++) {
                if (at.worldX(b.x(j), b.z(j)) == x && at.worldZ(b.x(j), b.z(j)) == z) return true;
            }
        }
        return false;
    }

    /** The match as the rules read it, taken now; {@code faction} &lt; 0 means observer (everything explored). */
    public static PlacementRules.World world(MatchState s, int faction) {
        MatchBounds bounds = s.config().bounds();
        BitSet taken = new BitSet(bounds.sizeX() * bounds.sizeZ());
        BitSet maskedFloor = null;
        List<PlacementRules.Centre> centres = new ArrayList<>();
        BuildingStore buildings = s.buildings();
        PlayRules play = s.config().rules().play();
        VisionSystem vision = s.visionSystem();
        VisionGrid visionGrid = faction >= 0
                        && faction < s.config().factions()
                        && !play.revealMap()
                        && !play.explored()
                        && vision != null
                ? vision.grid(faction)
                : null;
        for (int handle : buildings.handles()) {
            Footprint at = s.footprintOf(handle);
            Blueprint b = s.blueprintOf(handle);
            int owner = buildings.faction(handle);
            int[] columns = at.columns(b);
            if (visionGrid != null
                    && owner != faction
                    && !(s.diplomacy().teamPlay() && s.diplomacy().alliedFactions(faction, owner))
                    && !anyExplored(visionGrid, columns)) {
                if (maskedFloor == null) {
                    maskedFloor = new BitSet(bounds.sizeX() * bounds.sizeZ());
                }
                for (int cell : columns) {
                    int x = cell >>> 16;
                    int z = cell & 0xFFFF;
                    if (x < bounds.sizeX() && z < bounds.sizeZ()) {
                        maskedFloor.set(x * bounds.sizeZ() + z);
                    }
                }
                continue;
            }
            for (int cell : columns) {
                int x = cell >>> 16;
                int z = cell & 0xFFFF;
                if (x < bounds.sizeX() && z < bounds.sizeZ()) {
                    taken.set(x * bounds.sizeZ() + z);
                }
            }
            if (s.templates()
                    .byIndex(buildings.template(handle))
                    .classes()
                    .contains(s.civs().centreClass(owner))) {
                centres.add(new PlacementRules.Centre(at, owner));
            }
        }
        for (int id = 1; id <= s.nodes().count(); id++) {
            long[] blocks = s.nodes().blocks(id);
            for (int k = s.nodes().gone(id); k < blocks.length; k++) {
                int x = NodeStore.x(blocks[k]);
                int z = NodeStore.z(blocks[k]);
                if (x < bounds.sizeX() && z < bounds.sizeZ()) {
                    taken.set(x * bounds.sizeZ() + z);
                }
            }
        }
        SurfaceGrid grid = s.surfaces();
        List<PlacementRules.Centre> civic = List.copyOf(centres);
        BitSet masked = maskedFloor;
        // the water grid is built by the first shore question, not by every placement
        SurfaceGrid[] water = new SurfaceGrid[1];
        TerritorySystem territorySystem = s.play().territorySystem();
        TerritoryGrid land =
                territorySystem == null || territorySystem.recomputes() == 0 ? null : territorySystem.grid();
        return new PlacementRules.World() {
            @Override
            public int sizeX() {
                return bounds.sizeX();
            }

            @Override
            public int sizeZ() {
                return bounds.sizeZ();
            }

            @Override
            public double floor(int x, int z) {
                if (masked != null
                        && x >= 0
                        && z >= 0
                        && x < bounds.sizeX()
                        && z < bounds.sizeZ()
                        && masked.get(x * bounds.sizeZ() + z)) {
                    return bounds.flatFloorY();
                }
                return Placing.floor(grid, bounds, x, z);
            }

            @Override
            public double shoreFloor(int x, int z) {
                if (x < 0 || z < 0 || x >= bounds.sizeX() || z >= bounds.sizeZ()) {
                    return PlacementRules.NO_LAND;
                }
                if (water[0] == null) {
                    water[0] = s.surfaces(MobilityClass.NAVAL);
                }
                return Placing.shoreFloor(water[0], bounds, x, z);
            }

            @Override
            public boolean roomyWater(int x, int z) {
                if (x < 0 || z < 0 || x >= bounds.sizeX() || z >= bounds.sizeZ()) {
                    return false;
                }
                if (water[0] == null) {
                    water[0] = s.surfaces(MobilityClass.NAVAL);
                }
                return Placing.roomyWater(water[0], x, z);
            }

            @Override
            public boolean occupied(int x, int z) {
                return taken.get(x * bounds.sizeZ() + z)
                        || (s.play().treasures().occupied(x, z) && explored(x, z))
                        || s.play().relics().groundAt(x, z) // a relic on the ground is no one's to build over
                        || s.play().sites().occupies(x, z); // nor a sacred site's pad
            }

            @Override
            public boolean explored(int x, int z) {
                return visionGrid == null || visionGrid.isExplored(VisionGrid.cellOf(x), VisionGrid.cellOf(z));
            }

            @Override
            public List<PlacementRules.Centre> civicCentres() {
                return civic;
            }

            @Override
            public int territory(int x, int z) {
                return land == null ? PlacementRules.NO_GRID : land.ownerAt(x, z);
            }
        };
    }

    private static boolean anyExplored(VisionGrid grid, int[] columns) {
        for (int cell : columns) {
            if (grid.isExplored(VisionGrid.cellOf(cell >>> 16), VisionGrid.cellOf(cell & 0xFFFF))) {
                return true;
            }
        }
        return false;
    }

    /** Whether a building of {@code template} blocks units on its columns: {@code Footprint/obstructs}, yes unless 0. */
    public static boolean obstructs(MatchState s, int template, int faction) {
        int p = s.stats().path("Footprint/obstructs");
        double v = p < 0 ? Double.NaN : s.stats().blockValue(template, faction, p);
        return !Double.isFinite(v) || v != 0;
    }

    /** The height a unit stands at on column (x, z)'s top surface, or no land under water or with no surface. */
    public static double floor(SurfaceGrid grid, MatchBounds bounds, int x, int z) {
        if (grid.version() == 0) {
            return bounds.flatFloorY(); // a match without terrain is flat ground everywhere
        }
        int n = grid.count(x, z);
        if (n == 0) {
            return PlacementRules.NO_LAND;
        }
        int top = grid.surface(x, z, n - 1);
        int kind = Surface.kind(top);
        if (kind == Surface.SHALLOW_WATER || kind == Surface.DEEP_WATER) {
            return PlacementRules.NO_LAND;
        }
        return bounds.minY() + grid.absFloor(x, z, n - 1) / 16.0;
    }

    /**
     * The height of the water's surface at column (x, z) when the water grid has a SHORE cell there (a water cell beside
     * standable land, PATH-14), or no land: where a shore building may put its water side.
     */
    public static double shoreFloor(SurfaceGrid water, MatchBounds bounds, int x, int z) {
        for (int layer = water.count(x, z) - 1; layer >= 0; layer--) {
            if (Surface.kind(water.surface(x, z, layer)) == Surface.SHORE) {
                return bounds.minY() + water.absFloor(x, z, layer) / 16.0;
            }
        }
        return PlacementRules.NO_LAND;
    }

    /**
     * Whether column ({@code x}, {@code z}) has a naval cell whose water component holds at least {@link
     * PlacementRules#MIN_WATER_ROOM} cells: a flood over the grid's links that stops at that many.
     */
    public static boolean roomyWater(SurfaceGrid water, int x, int z) {
        int count = water.count(x, z);
        if (count == 0) {
            return false;
        }
        int limit = PlacementRules.MIN_WATER_ROOM;
        int[] seen = new int[limit];
        int[] layers = new int[limit];
        int found = 0;
        seen[found] = water.node(x, z, count - 1);
        layers[found++] = count - 1;
        for (int head = 0; head < found && found < limit; head++) {
            int cx = water.nodeX(seen[head]);
            int cz = water.nodeZ(seen[head]);
            for (int dir = 0; dir < Dir.COUNT && found < limit; dir++) {
                int layer = water.neighbour(cx, cz, layers[head], dir);
                if (layer < 0) {
                    continue;
                }
                int node = water.node(cx + Dir.dx(dir), cz + Dir.dz(dir), layer);
                boolean known = false;
                for (int k = 0; k < found && !known; k++) {
                    known = seen[k] == node;
                }
                if (!known) {
                    seen[found] = node;
                    layers[found++] = layer;
                }
            }
        }
        return found >= limit;
    }

    /**
     * As {@link #floor}, but no land where a unit cannot stand: a top surface it never enters, such as a berry bush's
     * or lava's, is ground to the placement rules and none to walk on.
     */
    public static double standFloor(SurfaceGrid grid, MatchBounds bounds, int x, int z) {
        double f = floor(grid, bounds, x, z);
        if (Double.isNaN(f) || grid.version() == 0 || Surface.passable(grid.surface(x, z, grid.count(x, z) - 1))) {
            return f;
        }
        return PlacementRules.NO_LAND;
    }

    /** What template {@code template} asks of a placement for {@code faction}, its cost against the treasury. */
    public static PlacementRules.Params params(MatchState s, int template, int faction) {
        UnitTemplate t = s.templates().byIndex(template);
        long[] cost = s.costs().of(s.stats(), template, faction);
        boolean centre =
                t.classes().contains(s.civs().centreClass(faction)); // its civilisation's centre class (CIV-01)
        boolean large = centre || t.classes().contains(PlacementRules.WALL_CLASS);
        return new PlacementRules.Params(
                centre,
                value(s, template, faction, SPACING),
                (int) Math.round(value(s, template, faction, TERRITORY)),
                s.treasury().missing(faction, cost) == null,
                large ? PlacementRules.MAX_SPREAD_LARGE : PlacementRules.MAX_SPREAD,
                value(s, template, faction, SHORE) > 0);
    }

    private static double value(MatchState s, int template, int faction, String path) {
        int p = s.stats().path(path);
        double v = p < 0 ? Double.NaN : s.stats().blockValue(template, faction, p);
        return Double.isFinite(v) ? Math.max(0, v) : 0;
    }

    /** The most buildings of {@code template} faction {@code faction} may have, its {@code Limit/count}; 0 for no limit. */
    public static int limit(MatchState s, int template, int faction) {
        int p = s.stats().path("Limit/count");
        double v = p < 0 ? Double.NaN : s.stats().blockValue(template, faction, p);
        return Double.isFinite(v) && v > 0 ? (int) Math.round(v) : 0;
    }

    /**
     * Whether {@code faction} may place building {@code template}: the effective {@code Builder/buildings} of one of its
     * builder templates names it, as the phase it has reached adds to it, and its civilisation's roster has it. A set with no build list gates nothing.
     */
    public static boolean listed(MatchState s, int template, int faction) {
        if (!s.civs().hasTemplate(faction, template)) { // outside the faction's civilisation's roster (CIV-01)
            return false;
        }
        int path = s.stats().tokenPath(BUILD_LIST);
        if (path < 0) {
            return true;
        }
        String id = s.templates().byIndex(template).id().value();
        for (UnitTemplate t : s.templates().all()) {
            if (!t.isBuilding() && t.classes().contains("Builder")) {
                List<String> list = s.stats().blockTokens(t.netIndex(), faction, path);
                if (list != null && list.contains(id)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** How many buildings of {@code template} faction {@code faction} has, foundations and sites among them. */
    public static int owned(MatchState s, int template, int faction) {
        BuildingStore b = s.buildings();
        int n = 0;
        for (int handle : b.handles()) {
            n += b.template(handle) == template && b.faction(handle) == faction ? 1 : 0;
        }
        return n;
    }

    /**
     * The height of a building's floor layer at {@code at}: it replaces the ground's top block, at the highest
     * standing height under its columns, or the flat floor's in a match without terrain.
     */
    public static int baseY(MatchState s, Blueprint b, Footprint at) {
        MatchBounds bounds = s.config().bounds();
        double stand = Double.NEGATIVE_INFINITY;
        for (int cell : at.columns(b)) {
            double f = floor(s.surfaces(), bounds, cell >>> 16, cell & 0xFFFF);
            if (!Double.isNaN(f)) {
                stand = Math.max(stand, f);
            }
        }
        if (stand == Double.NEGATIVE_INFINITY) {
            stand = bounds.flatFloorY();
        }
        return (int) Math.round(stand) - 1;
    }

    /**
     * The builder slots of a footprint: the cells just outside it that touch it along an edge or at a corner, inside
     * the match, ascending; whether a unit can stand there is the builder's check.
     */
    public static int[] slots(MatchState s, Footprint at) {
        MatchBounds bounds = s.config().bounds();
        List<Integer> out = new ArrayList<>();
        for (int x = at.anchorX() - 1; x <= at.anchorX() + at.spanX(); x++) {
            for (int z = at.anchorZ() - 1; z <= at.anchorZ() + at.spanZ(); z++) {
                boolean inside = x >= at.anchorX()
                        && x < at.anchorX() + at.spanX()
                        && z >= at.anchorZ()
                        && z < at.anchorZ() + at.spanZ();
                if (!inside && x >= 0 && z >= 0 && x < bounds.sizeX() && z < bounds.sizeZ()) {
                    out.add((x << 16) | z);
                }
            }
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }
}
