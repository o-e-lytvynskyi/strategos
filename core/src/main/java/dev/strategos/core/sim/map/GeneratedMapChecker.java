package dev.strategos.core.sim.map;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.MapObject;
import dev.strategos.core.content.MapWaypoint;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.sim.econ.Amount;
import dev.strategos.core.sim.econ.Deposits;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.econ.NodeDiscovery;
import dev.strategos.core.sim.econ.NodeStore;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.Material;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.NavOverlay;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.SliceMaterials;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.nav.SurfacePage;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.core.sim.nav.WaterCells;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Adapt generated palette voxels and pinned resource definitions to the production navigation and map checker. */
@CoreApi
public final class GeneratedMapChecker {
    private static final String LOG = "minecraft:oak_log";
    private static final String BUSH = "minecraft:sweet_berry_bush";

    private GeneratedMapChecker() {}

    /** The two block maps are keyed by the base ID of each generated palette state. */
    public static MapChecker.Report check(
            GeneratedMap map,
            TemplateSet templates,
            Map<String, Material> blockYields,
            Map<String, Short> blockClasses,
            EconomyRules economy) {
        MapManifest manifest = map.manifest();
        List<String> problems = new ArrayList<>();
        Material log = blockYields.get(LOG);
        Material bush = blockYields.get(BUSH);
        if (log == null
                || log.kind() != MaterialKind.LOG
                || !log.resource().equals("wood")
                || !harvestable(log, economy)) {
            problems.add("missing positive log wood yield for " + LOG);
        }
        if (bush == null
                || bush.kind() != MaterialKind.FORAGE
                || !bush.resource().equals("food")
                || !harvestable(bush, economy)) {
            problems.add("missing positive forage food yield for " + BUSH);
        }
        if (!problems.isEmpty()) {
            return new MapChecker.Report(problems, List.of());
        }

        short[] classesByIndex = new short[manifest.palette().size()];
        List<Material> legend = new ArrayList<>();
        int[] materialByIndex = new int[classesByIndex.length];
        Arrays.fill(materialByIndex, -1);
        for (int i = 0; i < classesByIndex.length; i++) {
            String state = manifest.palette().get(i);
            int properties = state.indexOf('[');
            String block = properties < 0 ? state : state.substring(0, properties);
            Short blockClass = blockClasses.get(block);
            if (blockClass == null) {
                problems.add("no generated navigation class for " + state);
                continue;
            }
            if (BlockClass.is(blockClass, BlockClass.POSITION_DEPENDENT)) {
                problems.add("position-dependent generated navigation class for " + state);
                continue;
            }
            classesByIndex[i] = blockClass;
            Material material = blockYields.get(block);
            if (material != null) {
                int entry = legend.indexOf(material);
                if (entry < 0) {
                    entry = legend.size();
                    legend.add(material);
                }
                materialByIndex[i] = entry;
            }
        }
        if (!problems.isEmpty()) {
            return new MapChecker.Report(problems, List.of());
        }

        List<MapChecker.Site> sites = new ArrayList<>();
        NavOverlay.Builder obstacles = NavOverlay.builder();
        Set<Integer> occupied = new LinkedHashSet<>();
        for (MapObject node : manifest.population().nodes()) {
            UnitTemplate unit = templates.byId(node.template());
            if (unit == null || !Deposits.isDeposit(templates, unit.netIndex())) {
                problems.add("no deposit template " + node.template());
                continue;
            }
            Blueprint blueprint = templates.blueprint(unit.netIndex());
            if (blueprint == null) {
                problems.add("no deposit blueprint for " + node.template());
                continue;
            }
            MapChecker.Site site = MapChecker.depositSite(templates, unit.netIndex(), node.x(), node.z());
            if (economy.indexOf(site.resource()) < 0 || !Double.isFinite(site.amount()) || site.amount() <= 0) {
                problems.add("invalid deposit yield for " + node.template());
                continue;
            }
            if (!placeDeposit(map, node, blueprint, occupied, obstacles)) {
                problems.add("invalid deposit footprint at " + node);
                continue;
            }
            sites.add(site);
        }
        if (!problems.isEmpty()) {
            return new MapChecker.Report(problems, List.of());
        }

        int pagesX = manifest.sizeX() / VoxelSlice.SIDE;
        int pagesZ = manifest.sizeZ() / VoxelSlice.SIDE;
        VoxelSlice[][] slices = new VoxelSlice[pagesX][pagesZ];
        int height = manifest.height();
        int pageVolume = VoxelSlice.SIDE * VoxelSlice.SIDE * height;
        int[] materialVoxels = new int[pageVolume];
        int[] materialEntries = new int[pageVolume];
        for (int px = 0; px < pagesX; px++) {
            for (int pz = 0; pz < pagesZ; pz++) {
                short[] classes = new short[pageVolume];
                int count = 0;
                for (int x = 0; x < VoxelSlice.SIDE; x++) {
                    for (int z = 0; z < VoxelSlice.SIDE; z++) {
                        int localX = px * VoxelSlice.SIDE + x;
                        int localZ = pz * VoxelSlice.SIDE + z;
                        for (int y = 0; y < height; y++) {
                            int index = map.indexAt(localX, y, localZ);
                            int voxel = VoxelSlice.index(x, y, z, height);
                            classes[voxel] = classesByIndex[index];
                            int entry = materialByIndex[index];
                            if (entry >= 0) {
                                materialVoxels[count] = voxel;
                                materialEntries[count++] = entry;
                            }
                        }
                    }
                }
                SliceMaterials materials = count == 0
                        ? SliceMaterials.none()
                        : new SliceMaterials(
                                legend, Arrays.copyOf(materialVoxels, count), Arrays.copyOf(materialEntries, count));
                slices[px][pz] = new VoxelSlice(height, classes, materials);
            }
        }

        NodeStore nodes = new NodeStore();
        NodeDiscovery.discover(nodes, economy, pagesX, pagesZ, manifest.minY(), p -> slices[p % pagesX][p / pagesX]);
        for (int id = 1; id <= nodes.count(); id++) {
            // Node anchors are world-block centres; the checker measures from the centre of each integer start cell.
            sites.add(new MapChecker.Site(
                    economy.resources().get(nodes.resource(id)).id(),
                    nodes.anchorX(id) - 0.5,
                    nodes.anchorZ(id) - 0.5,
                    (double) nodes.amount(id) / Amount.UNIT));
        }

        NavOverlay overlay = obstacles.build();
        Map<MobilityClass, SurfaceGrid> grids = new EnumMap<>(MobilityClass.class);
        List<MapWaypoint> docks = MapChecker.docks(manifest.waypoints());
        List<MobilityClass> built = new ArrayList<>(MobilityClass.land());
        if (!docks.isEmpty()) {
            built.add(MobilityClass.NAVAL); // a map that declares water has its water grid checked (PATH-14)
        }
        for (MobilityClass mobility : built) {
            PageBuilder builder = new PageBuilder(mobility);
            List<SurfacePage> pages = new ArrayList<>(pagesX * pagesZ);
            for (int px = 0; px < pagesX; px++) {
                for (int pz = 0; pz < pagesZ; pz++) {
                    PageCoord coord = new PageCoord(px, pz);
                    pages.add(
                            mobility == MobilityClass.NAVAL
                                    ? builder.buildWater(
                                            slices[px][pz],
                                            overlay,
                                            coord,
                                            (x, z, floor) -> shoreLand(manifest, slices, x, z, floor))
                                    : builder.build(
                                            slices[px][pz],
                                            overlay,
                                            coord,
                                            (x, z, floor, clearance) ->
                                                    support(manifest, slices, overlay, x, z, floor, clearance)));
                }
            }
            grids.put(
                    mobility,
                    SurfaceGrid.empty(manifest.sizeX(), manifest.sizeZ(), mobility)
                            .publishAll(pages));
        }

        MapChecker.Columns columns = new MapChecker.Columns() {
            @Override
            public int groundTop(int x, int z) {
                return map.heightField().groundTop(x, z);
            }

            @Override
            public boolean clear(int x, int z) {
                return !occupied.contains(x * manifest.sizeZ() + z) && emptyAboveGround(map, x, z);
            }
        };
        MapChecker.Report report = MapChecker.check(new MapChecker.Input(
                manifest.startSlots(), grids, columns, sites, List.of(), manifest.terrainJobs(), docks));
        List<String> dockProblems = MapChecker.dockProblems(manifest.waypoints());
        if (dockProblems.isEmpty()) {
            return report;
        }
        List<String> all = new ArrayList<>(report.problems());
        all.addAll(dockProblems);
        return new MapChecker.Report(all, report.measures());
    }

    private static boolean harvestable(Material material, EconomyRules economy) {
        int resource = economy.indexOf(material.resource());
        return material.amount() > 0
                && resource >= 0
                && economy.resources().get(resource).subtypes().contains(material.subtype());
    }

    private static boolean placeDeposit(
            GeneratedMap map, MapObject node, Blueprint blueprint, Set<Integer> occupied, NavOverlay.Builder overlay) {
        Footprint probe = Footprint.of(blueprint, 0, 0, 0);
        Footprint at = Footprint.of(blueprint, node.x() - probe.spanX() / 2, node.z() - probe.spanZ() / 2, 0);
        MapManifest manifest = map.manifest();
        if (at.anchorX() < 0
                || at.anchorZ() < 0
                || at.anchorX() + at.spanX() > manifest.sizeX()
                || at.anchorZ() + at.spanZ() > manifest.sizeZ()
                || node.y() + blueprint.sizeY() > manifest.height()) {
            return false;
        }
        for (int cell : at.columns(blueprint)) {
            int x = cell >>> 16;
            int z = cell & 0xffff;
            if (map.heightField().groundTop(x, z) + 1 != node.y()
                    || !emptyAboveGround(map, x, z)
                    || !occupied.add(x * manifest.sizeZ() + z)) {
                return false;
            }
            overlay.block(x, z);
        }
        return true;
    }

    private static boolean emptyAboveGround(GeneratedMap map, int x, int z) {
        for (int y = map.heightField().groundTop(x, z) + 1; y < map.manifest().height(); y++) {
            if (map.indexAt(x, y, z) != 0) {
                return false;
            }
        }
        return true;
    }

    /** Whether land within a rise of the water floor stands at ({@code x}, {@code z}): the water mode's shore read. */
    private static boolean shoreLand(MapManifest manifest, VoxelSlice[][] slices, int x, int z, int waterFloor) {
        if (x < 0 || z < 0 || x >= manifest.sizeX() || z >= manifest.sizeZ()) {
            return false;
        }
        return WaterCells.landFloor(
                        slices[x >> 4][z >> 4], x & (VoxelSlice.SIDE - 1), z & (VoxelSlice.SIDE - 1), waterFloor)
                >= 0;
    }

    private static int support(
            MapManifest manifest, VoxelSlice[][] slices, NavOverlay overlay, int x, int z, int floor, int clearance) {
        if (x < 0 || z < 0 || x >= manifest.sizeX() || z >= manifest.sizeZ()) {
            return -1;
        }
        PageCoord page = PageCoord.of(x, z);
        int xx = x & (VoxelSlice.SIDE - 1);
        int zz = z & (VoxelSlice.SIDE - 1);
        if (overlay.blocked(page, SurfacePage.column(xx, zz))) {
            return -1;
        }
        return PageBuilder.supportingFloor(slices[page.x()][page.z()], xx, zz, floor, clearance);
    }
}
