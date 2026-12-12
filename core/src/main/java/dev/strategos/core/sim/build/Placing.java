package dev.strategos.core.sim.build;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.PlacementRules;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.TerritoryGrid;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.econ.NodeStore;
import dev.strategos.core.sim.nav.Dir;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.nav.SurfacePage;
import dev.strategos.core.sim.replicate.BuildingMemories;
import dev.strategos.core.sim.replicate.BuildingMemory;
import dev.strategos.core.sim.territory.TerritorySources;
import dev.strategos.core.sim.territory.TerritorySystem;
import dev.strategos.core.sim.vision.VisionGrid;
import dev.strategos.core.sim.vision.VisionSystem;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The server's side of placement (BLD-02): the match as {@link PlacementRules.World} reads it (the surface grid's top
 * floors, water no land; known footprints and visible standing node blocks taken), a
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
        List<PlacementRules.Centre> centres = new ArrayList<>();
        BuildingStore buildings = s.buildings();
        PlayRules play = s.config().rules().play();
        boolean legacy = s.legacyReplay();
        VisionGrid visionGrid = legacy && play.explored() ? null : placementVision(s, faction);
        BitSet maskedFloor = legacy && visionGrid != null ? new BitSet() : null;
        for (int handle : buildings.handles()) {
            Footprint at = s.footprintOf(handle);
            int owner = buildings.faction(handle);
            Blueprint blueprint = s.blueprintOf(handle);
            if (visionGrid != null && !knownOwner(s, faction, owner)) {
                if (maskedFloor != null && !anyExplored(visionGrid, at, blueprint)) {
                    for (int column : at.columns(blueprint)) {
                        int x = column >>> 16;
                        int z = column & 0xFFFF;
                        if (bounds.contains(x, z)) maskedFloor.set(x * bounds.sizeZ() + z);
                    }
                    continue;
                }
                if (!legacy && !anyVisible(visionGrid, at)) continue;
            }
            include(s, bounds, taken, centres, buildings.template(handle), owner, at, blueprint);
        }
        if (!legacy && visionGrid != null) {
            for (var seen : s.buildingMemories().get(new FactionSlot(faction)).buildings()) {
                if (knownOwner(s, faction, seen.owner())) continue;
                UnitTemplate template = s.templates().byId(seen.template());
                if (template == null) continue;
                Blueprint blueprint = s.templates().blueprint(template.netIndex());
                if (blueprint == null) continue;
                Footprint at = Footprint.of(blueprint, seen.x(), seen.z(), seen.rotation());
                // Memory is cleared by positive scouting. A visible current footprint supersedes its old
                // location.
                int handle = seen.handle();
                if (buildings.alive(handle) && anyVisible(visionGrid, s.footprintOf(handle))) continue;
                if (allVisible(visionGrid, at, blueprint)) continue;
                include(s, bounds, taken, centres, template.netIndex(), seen.owner(), at, blueprint);
            }
        }
        for (int id = 1; id <= s.nodes().count(); id++) {
            long[] blocks = s.nodes().blocks(id);
            for (int k = s.nodes().gone(id); k < blocks.length; k++) {
                int x = NodeStore.x(blocks[k]);
                int z = NodeStore.z(blocks[k]);
                if (x < bounds.sizeX()
                        && z < bounds.sizeZ()
                        && (legacy || visionGrid == null || visible(visionGrid, x, z))) {
                    taken.set(x * bounds.sizeZ() + z);
                }
            }
        }
        SurfaceGrid grid = s.surfaces();
        List<PlacementRules.Centre> civic = List.copyOf(centres);
        // the water grid is built by the first shore question, not by every placement
        @Nullable SurfaceGrid[] water = new SurfaceGrid[1];
        TerritorySystem territorySystem = s.play().territorySystem();
        TerritoryGrid land =
                territorySystem == null || territorySystem.recomputes() == 0 ? null : territorySystem.grid();
        KnownTerritory known =
                legacy || visionGrid == null ? KnownTerritory.NONE : knownTerritory(s, faction, visionGrid, buildings);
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
                if (maskedFloor != null && bounds.contains(x, z) && maskedFloor.get(x * bounds.sizeZ() + z)) {
                    return bounds.flatFloorY();
                }
                if (!legacy && visionGrid != null && !visible(visionGrid, x, z)) {
                    return s.baselineFloor(x, z);
                }
                return Placing.floor(grid, bounds, x, z);
            }

            private SurfaceGrid naval() {
                SurfaceGrid naval = water[0];
                if (naval == null) {
                    naval = s.surfaces(MobilityClass.NAVAL);
                    water[0] = naval;
                }
                return naval;
            }

            @Override
            public double shoreFloor(int x, int z) {
                if (!bounds.contains(x, z)) return PlacementRules.NO_LAND;
                SurfaceGrid naval = naval();
                if (legacy || visionGrid == null) return Placing.shoreFloor(naval, bounds, x, z);

                boolean shoreInSight = visible(visionGrid, x, z);
                for (int dir = 0; dir < Dir.COUNT && shoreInSight; dir += 2) {
                    int nx = x + Dir.dx(dir);
                    int nz = z + Dir.dz(dir);
                    shoreInSight = !bounds.contains(nx, nz) || visible(visionGrid, nx, nz);
                }
                if (shoreInSight) return Placing.shoreFloor(naval, bounds, x, z);

                double waterFloor = knownWaterFloor(x, z);
                if (Double.isNaN(waterFloor)) return PlacementRules.NO_LAND;
                for (int dir = 0; dir < Dir.COUNT; dir += 2) {
                    int nx = x + Dir.dx(dir);
                    int nz = z + Dir.dz(dir);
                    if (!bounds.contains(nx, nz) || !explored(nx, nz)) continue;
                    double landFloor;
                    if (visible(visionGrid, nx, nz)) {
                        if (s.footprintAt(nx, nz)) continue;
                        landFloor = standFloor(grid, bounds, nx, nz);
                    } else {
                        if (occupied(nx, nz)) continue;
                        landFloor = s.baselineFloor(nx, nz);
                    }
                    if (Math.abs(waterFloor - landFloor) <= 1) return waterFloor;
                }
                return PlacementRules.NO_LAND;
            }

            @Override
            public boolean roomyWater(int x, int z) {
                if (!bounds.contains(x, z)) return false;
                if (legacy || visionGrid == null) return Placing.roomyWater(naval(), x, z);

                double level = knownWaterFloor(x, z);
                if (Double.isNaN(level)) return false;
                // Naval links stay at one level, and diagonals require their orthogonal neighbours.
                // Flood only within the viewer's knowledge, even when the starting column is visible.
                int limit = PlacementRules.MIN_WATER_ROOM;
                int[] cells = new int[limit];
                cells[0] = (x << 16) | z;
                int found = 1;
                for (int head = 0; head < found && found < limit; head++) {
                    for (int dir = 0; dir < Dir.COUNT && found < limit; dir += 2) {
                        int nx = (cells[head] >>> 16) + Dir.dx(dir);
                        int nz = (cells[head] & 0xFFFF) + Dir.dz(dir);
                        if (!bounds.contains(nx, nz) || !waterAtLevel(nx, nz, level, visionGrid)) continue;
                        int cell = (nx << 16) | nz;
                        int seen = 0;
                        while (seen < found && cells[seen] != cell) seen++;
                        if (seen == found) cells[found++] = cell;
                    }
                }
                return found == limit;
            }

            private double knownWaterFloor(int x, int z) {
                if (visionGrid == null || visible(visionGrid, x, z)) {
                    SurfaceGrid naval = naval();
                    int count = naval.count(x, z);
                    return count == 0 ? PlacementRules.NO_LAND : bounds.minY() + naval.absFloor(x, z, count - 1) / 16.0;
                }
                return explored(x, z) && !occupied(x, z) ? s.baselineWaterFloor(x, z) : PlacementRules.NO_LAND;
            }

            private boolean waterAtLevel(int x, int z, double level, VisionGrid viewer) {
                if (!visible(viewer, x, z)) return knownWaterFloor(x, z) == level;
                SurfaceGrid naval = naval();
                for (int layer = naval.count(x, z) - 1; layer >= 0; layer--) {
                    if (bounds.minY() + naval.absFloor(x, z, layer) / 16.0 == level) return true;
                }
                return false;
            }

            @Override
            public boolean occupied(int x, int z) {
                return taken.get(x * bounds.sizeZ() + z)
                        || ((legacy ? explored(x, z) : visionGrid == null || visible(visionGrid, x, z))
                                && s.play().treasures().occupied(x, z))
                        || s.play().relics().groundAt(x, z)
                        || s.play().sites().occupies(x, z);
            }

            @Override
            public boolean explored(int x, int z) {
                return visionGrid == null
                        || play.explored()
                        || visionGrid.isExplored(VisionGrid.cellOf(x), VisionGrid.cellOf(z));
            }

            @Override
            public List<PlacementRules.Centre> civicCentres() {
                return civic;
            }

            @Override
            public int territory(int x, int z) {
                if (land == null) {
                    return PlacementRules.NO_GRID;
                }
                if (legacy || visionGrid == null || visible(visionGrid, x, z)) {
                    return land.ownerAt(x, z);
                }
                // Explored but not visible: the live grid would tell of a hidden enemy centre that
                // encroached on
                // the viewer's land, so only the territory its own known sources claim is told here.
                return known.ownerAt(x, z);
            }
        };
    }

    private static boolean anyExplored(VisionGrid grid, Footprint at, Blueprint blueprint) {
        for (int column : at.columns(blueprint)) {
            if (grid.isExplored(VisionGrid.cellOf(column >>> 16), VisionGrid.cellOf(column & 0xFFFF))) return true;
        }
        return false;
    }

    /**
     * The territory sources of faction {@code viewer}'s match as it knows them: its own and its allies' complete
     * buildings, the enemy buildings it can see, and the ones its {@link BuildingMemory} remembers (the pair the
     * placement rules' {@link PlacementRules.World#civicCentres()} is made of), each at the values
     * {@code TerritorySystem} recomputes the grid from. A hidden enemy building's source never enters it.
     */
    private static KnownTerritory knownTerritory(
            MatchState s, int viewer, VisionGrid visionGrid, BuildingStore buildings) {
        int radiusPath = s.stats().path(CorePaths.TERRITORY_RADIUS);
        int weightPath = s.stats().path(CorePaths.TERRITORY_WEIGHT);
        List<KnownTerritory.Source> sources = new ArrayList<>();
        var observed = new IntOpenHashSet();
        if (radiusPath >= 0) {
            for (int handle : buildings.handles()) {
                int owner = buildings.faction(handle);
                if (owner < 0 || owner >= s.gaia()) continue;
                Footprint at = s.footprintOf(handle);
                if ((knownOwner(s, viewer, owner) || anyVisible(visionGrid, at))
                        && buildings.state(handle) == BuildingStore.COMPLETE) {
                    addSource(s, sources, buildings.template(handle), owner, at, radiusPath, weightPath);
                    observed.add(handle);
                }
            }
        }
        for (var seen : s.buildingMemories().get(new FactionSlot(viewer)).buildings()) {
            int owner = seen.owner();
            if (!seen.complete() || seen.influence().radius() == 0 || owner >= s.gaia() || knownOwner(s, viewer, owner))
                continue;
            if (observed.contains(seen.handle()) || BuildingMemories.fullyVisible(visionGrid, seen)) continue;
            sources.add(new KnownTerritory.Source(
                    owner,
                    2 * seen.x() + seen.spanX(),
                    2 * seen.z() + seen.spanZ(),
                    seen.influence().weight(),
                    seen.influence().radius()));
        }
        return new KnownTerritory(sources); // a recorded memory is a fresh observation: it may tell an enemy's land
    }

    /**
     * Adds the territory source of a complete building of {@code template} at {@code at}, if its template has a
     * territory radius.
     */
    private static void addSource(
            MatchState s,
            List<KnownTerritory.Source> out,
            int template,
            int owner,
            Footprint at,
            int radiusPath,
            int weightPath) {
        // TerritorySystem gathers complete buildings of a playing faction only, at the values it
        // recomputes the grid
        // from, so a source added here claims exactly the land the same building claims on the live
        // grid.
        double radius = s.stats().blockValue(template, owner, radiusPath);
        if (Double.isNaN(radius) || radius < 1) {
            return;
        }
        double weight = weightPath < 0 ? Double.NaN : s.stats().blockValue(template, owner, weightPath);
        out.add(new KnownTerritory.Source(
                owner,
                2 * at.anchorX() + at.spanX(),
                2 * at.anchorZ() + at.spanZ(),
                Double.isNaN(weight) ? 1 : (int) Math.round(weight),
                (int) Math.round(radius)));
    }

    private static @Nullable VisionGrid placementVision(MatchState s, int faction) {
        VisionSystem vision = s.visionSystem();
        return faction < 0
                        || faction >= s.config().factions()
                        || s.config().rules().play().revealMap()
                        || vision == null
                ? null
                : vision.grid(faction);
    }

    private static boolean knownOwner(MatchState s, int viewer, int owner) {
        return viewer == owner || (s.diplomacy().teamPlay() && s.diplomacy().alliedFactions(viewer, owner));
    }

    private static void include(
            MatchState s,
            MatchBounds bounds,
            BitSet taken,
            List<PlacementRules.Centre> centres,
            int template,
            int owner,
            Footprint at,
            Blueprint blueprint) {
        for (int i = 0; i < blueprint.count(); i++) {
            int x = at.worldX(blueprint.x(i), blueprint.z(i));
            int z = at.worldZ(blueprint.x(i), blueprint.z(i));
            if (bounds.contains(x, z)) {
                taken.set(x * bounds.sizeZ() + z);
            }
        }
        if (s.templates().byIndex(template).classes().contains(s.civs().centreClass(owner))) {
            centres.add(new PlacementRules.Centre(at, owner));
        }
    }

    private static boolean visible(VisionGrid grid, int x, int z) {
        return grid.count(VisionGrid.cellOf(x), VisionGrid.cellOf(z)) > 0;
    }

    private static boolean anyVisible(VisionGrid grid, Footprint at) {
        for (int x = at.anchorX(); x < at.anchorX() + at.spanX(); x++) {
            for (int z = at.anchorZ(); z < at.anchorZ() + at.spanZ(); z++) {
                if (visible(grid, x, z)) return true;
            }
        }
        return false;
    }

    private static boolean allVisible(VisionGrid grid, Footprint at, Blueprint blueprint) {
        for (int x = 0; x < blueprint.sizeX(); x++) {
            for (int z = 0; z < blueprint.sizeZ(); z++) {
                if (blueprint.covers(x, z) && !visible(grid, at.worldX(x, z), at.worldZ(x, z))) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Whether the faction currently sees every occupied column of this footprint. */
    public static boolean hasPlacementSight(MatchState s, int faction, Footprint at, Blueprint blueprint) {
        VisionGrid vision = placementVision(s, faction);
        return vision == null || allVisible(vision, at, blueprint);
    }

    /** Nearest unseen covered column the builder has yet to scout, with ties in blueprint order. */
    public static @Nullable Vec2d nextScoutPoint(MatchState s, int site, int unit) {
        VisionGrid vision = placementVision(s, s.buildings().faction(site));
        if (vision == null) return null;
        Footprint at = s.footprintOf(site);
        Blueprint blueprint = s.blueprintOf(site);
        var orders = s.orders();
        double startX = s.motion().x(unit);
        double startZ = s.motion().z(unit);
        double bestDistance = Double.POSITIVE_INFINITY;
        @Nullable Vec2d best = null;
        for (int x = 0; x < blueprint.sizeX(); x++) {
            for (int z = 0; z < blueprint.sizeZ(); z++) {
                if (!blueprint.covers(x, z)) continue;
                int wx = at.worldX(x, z);
                int wz = at.worldZ(x, z);
                if (visible(vision, wx, wz)) continue;
                double dx = wx + 0.5 - startX;
                double dz = wz + 0.5 - startZ;
                double distance = dx * dx + dz * dz;
                if (distance >= bestDistance) continue;
                Vec2d point = new Vec2d(wx + 0.5, wz + 0.5);
                int checked = 0;
                while (checked < orders.anchorCount(unit) && !point.equals(orders.anchor(unit, checked))) checked++;
                if (checked == orders.anchorCount(unit)) {
                    bestDistance = distance;
                    best = point;
                }
            }
        }
        return best;
    }

    /** Checks coordinates before consulting the viewer's sight or live placement state. */
    public static boolean inside(MatchBounds bounds, Footprint at, Blueprint blueprint) {
        if (!bounds.contains(at.anchorX(), at.anchorZ())) return false;
        if (at.anchorX() + at.spanX() <= bounds.sizeX() && at.anchorZ() + at.spanZ() <= bounds.sizeZ()) {
            return true;
        }
        for (int i = 0; i < blueprint.count(); i++) {
            int x = blueprint.x(i);
            int z = blueprint.z(i);
            if (!bounds.contains(at.worldX(x, z), at.worldZ(x, z))) return false;
        }
        return true;
    }

    /**
     * Whether every column of {@code blueprint} at {@code at} has been explored by {@code faction} (zero allocation).
     * Unexplored ground must refuse before inspecting live occupancy, terrain, or territory.
     */
    public static boolean allExplored(MatchState s, int faction, Footprint at, Blueprint blueprint) {
        if (s.config().rules().play().explored()) {
            return true;
        }
        VisionGrid vision = placementVision(s, faction);
        if (vision == null) {
            return true;
        }
        for (int x = 0; x < blueprint.sizeX(); x++) {
            for (int z = 0; z < blueprint.sizeZ(); z++) {
                if (blueprint.covers(x, z)
                        && !vision.isExplored(VisionGrid.cellOf(at.worldX(x, z)), VisionGrid.cellOf(at.worldZ(x, z)))) {
                    return false;
                }
            }
        }
        return true;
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

    /** The height a unit stands at on {@code page}'s column (x, z), or no land under water or with no surface. */
    public static double floor(SurfacePage page, MatchBounds bounds, int x, int z) {
        int col = SurfacePage.column(x & 15, z & 15);
        int n = page.count(col);
        if (n == 0) {
            return PlacementRules.NO_LAND;
        }
        int top = page.surface(col, n - 1);
        int kind = Surface.kind(top);
        if (kind == Surface.SHALLOW_WATER || kind == Surface.DEEP_WATER) {
            return PlacementRules.NO_LAND;
        }
        return bounds.minY() + page.absFloor(col, n - 1) / 16.0;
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
        return new PlacementRules.Params(
                centre,
                value(s, template, faction, SPACING),
                (int) Math.round(value(s, template, faction, TERRITORY)),
                s.treasury().missing(faction, cost) == null,
                maxSpread(t, centre),
                shore(s, template, faction));
    }

    static boolean shore(MatchState s, int template, int faction) {
        return value(s, template, faction, SHORE) > 0;
    }

    static double maxSpread(UnitTemplate template, boolean civicCentre) {
        return civicCentre || template.classes().contains(PlacementRules.WALL_CLASS)
                ? PlacementRules.MAX_SPREAD_LARGE
                : PlacementRules.MAX_SPREAD;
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
        if (!s.civs()
                .rules(faction)
                .phase()
                .mayBuild(s, faction, s.templates().byIndex(template).id())) {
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

    /** Whether the template becomes a gate when completed. */
    public static boolean isGate(MatchState s, int template, int faction) {
        return value(s, template, faction, WallGates.GATE) > 0;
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
     * Viewer-safe variant of {@link #baseY(MatchState, Blueprint, Footprint)} reading floors from {@code world}.
     */
    public static int baseY(PlacementRules.World world, MatchBounds bounds, Blueprint b, Footprint at) {
        double stand = Double.NEGATIVE_INFINITY;
        for (int cell : at.columns(b)) {
            double f = world.floor(cell >>> 16, cell & 0xFFFF);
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

    /**
     * The territory the viewer's known sources claim (TERR-02), for the column (x, z) whose live grid owner the viewer
     * cannot see: the sum of every source's influence on the tile under the column, by faction, at the integers
     * {@code TerritoryKernel} recomputes the live grid with, so a cell both know is claimed by the same faction. A tie
     * at the top, or no source at all, is nobody's. Which faction is told from it is the caller's.
     */
    private static final class KnownTerritory {
        static final KnownTerritory NONE = new KnownTerritory(List.of());

        /** The half-width of a tile's centre offset from its corner: {@code TerritoryGrid.TILE} half-blocks. */
        private static final int TILE2 = 2 * TerritoryGrid.TILE;

        /** One claiming building, as {@link TerritorySystem} gathers them: centre in half-blocks, radius in blocks. */
        private record Source(int faction, int centreX2, int centreZ2, int weight, int radius) {}

        private final int[] faction;
        private final int[] centreX2;
        private final int[] centreZ2;
        private final int[] weight;
        private final int[] radius;
        private final long[] sums; // by faction, reused: the column is asked for many times

        KnownTerritory(List<Source> sources) {
            faction = new int[sources.size()];
            centreX2 = new int[sources.size()];
            centreZ2 = new int[sources.size()];
            weight = new int[sources.size()];
            radius = new int[sources.size()];
            int factions = 0;
            for (int i = 0; i < faction.length; i++) {
                Source source = sources.get(i);
                faction[i] = source.faction();
                centreX2[i] = source.centreX2();
                centreZ2[i] = source.centreZ2();
                weight[i] = source.weight();
                radius[i] = source.radius();
                factions = Math.max(factions, faction[i] + 1);
            }
            sums = new long[factions];
        }

        /** The owner of the tile under column (x, z), or -1 for neutral. */
        int ownerAt(int x, int z) {
            if (faction.length == 0) {
                return -1;
            }
            int tileX2 = TILE2 * Math.floorDiv(x, TerritoryGrid.TILE) + TerritoryGrid.TILE;
            int tileZ2 = TILE2 * Math.floorDiv(z, TerritoryGrid.TILE) + TerritoryGrid.TILE;
            Arrays.fill(sums, 0L);
            for (int i = 0; i < faction.length; i++) {
                long dx = (long) tileX2 - centreX2[i];
                long dz = (long) tileZ2 - centreZ2[i];
                long v = TerritorySources.influence(weight[i], radius[i], dx * dx + dz * dz);
                if (v > 0) {
                    sums[faction[i]] += v;
                }
            }
            long best = 0;
            int owner = -1;
            for (int f = 0; f < sums.length; f++) {
                long v = sums[f];
                if (v > best) {
                    best = v;
                    owner = f;
                } else if (v == best && v > 0) {
                    owner = -1; // a tie at the top is nobody's
                }
            }
            return owner;
        }
    }
}
