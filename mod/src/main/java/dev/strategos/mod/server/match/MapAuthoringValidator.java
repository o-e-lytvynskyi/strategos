package dev.strategos.mod.server.match;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.MapObject;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.content.ValuePath;
import dev.strategos.core.port.JobExecutor;
import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.econ.Amount;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.econ.NodeDiscovery;
import dev.strategos.core.sim.econ.NodeStore;
import dev.strategos.core.sim.econ.TreasureTemplate;
import dev.strategos.core.sim.map.MapAuthoring;
import dev.strategos.core.sim.map.MapChecker;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.Material;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.NavOverlay;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.SliceMaterials;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.nav.SurfacePage;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.mod.server.world.BlockClassTable;
import dev.strategos.mod.server.world.MaterialTable;
import dev.strategos.mod.server.world.PageJob;
import dev.strategos.mod.server.world.SliceCapture;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Validates an authored {@link MapAuthoring} draft directly against loaded blocks in a {@link ServerLevel} using the
 * production {@link SliceCapture}, {@link NodeDiscovery}, {@link PageBuilder}, and {@link MapChecker} pipeline.
 */
public final class MapAuthoringValidator {
    private MapAuthoringValidator() {}

    public static MapChecker.Report validate(
            ServerLevel level,
            MapAuthoring draft,
            TemplateSet templates,
            BlockClassTable classes,
            MaterialTable materials,
            EconomyRules economy) {
        MapAuthoring.Bounds bounds = draft.bounds();
        List<String> problems = new ArrayList<>();

        int minBuildY = level.getMinBuildHeight();
        int maxBuildY = level.getMaxBuildHeight() - 1;
        if (bounds.minY() < minBuildY || bounds.maxY() > maxBuildY) {
            problems.add("authoring Y band "
                    + bounds.minY()
                    + ".."
                    + bounds.maxY()
                    + " lies outside level build height "
                    + minBuildY
                    + ".."
                    + maxBuildY);
        }

        int pagesX = (bounds.width() + VoxelSlice.SIDE - 1) / VoxelSlice.SIDE;
        int pagesZ = (bounds.depth() + VoxelSlice.SIDE - 1) / VoxelSlice.SIDE;
        int captureMaxX = bounds.minX() + pagesX * VoxelSlice.SIDE - 1;
        int captureMaxZ = bounds.minZ() + pagesZ * VoxelSlice.SIDE - 1;
        int minChunkX = (int) Math.floorDiv((long) bounds.minX() - 1L, 16L);
        int maxChunkX = (int) Math.floorDiv(Math.max((long) bounds.maxX() + 1L, (long) captureMaxX + 1L), 16L);
        int minChunkZ = (int) Math.floorDiv((long) bounds.minZ() - 1L, 16L);
        int maxChunkZ = (int) Math.floorDiv(Math.max((long) bounds.maxZ() + 1L, (long) captureMaxZ + 1L), 16L);
        int unloaded = 0;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                if (!level.hasChunk(cx, cz) || level.getChunkSource().getChunkNow(cx, cz) == null) {
                    unloaded++;
                }
            }
        }
        if (unloaded > 0) {
            problems.add(unloaded + " required chunks are not loaded");
        }
        if (!problems.isEmpty()) {
            return new MapChecker.Report(problems, List.of());
        }

        if (draft.starts().size() < 2) {
            problems.add("fewer than two starts");
        }

        MatchSpace space = new MatchSpace(
                level.dimension(),
                new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ()),
                bounds.width(),
                bounds.depth(),
                bounds.minY(),
                bounds.maxY());
        VoxelSlice[][] slices = new VoxelSlice[pagesX][pagesZ];
        JobExecutor inline = JobExecutor.inline();
        for (int px = 0; px < pagesX; px++) {
            for (int pz = 0; pz < pagesZ; pz++) {
                PageJob job = SliceCapture.capture(
                        level, space, new PageCoord(px, pz), classes, materials, Map.of(), TerrainPage.UNKNOWN);
                if (job == null) { // a capture never loads a chunk (M13 §2.5): the author stands too far
                    problems.add(
                            "page " + px + ", " + pz + " has chunks that are not loaded; move closer and check again");
                    return new MapChecker.Report(problems, List.of());
                }
                TerrainPage page = inline.submit(job).join();
                slices[px][pz] = clipSlice(VoxelSlice.decode(page.slice()), px, pz, bounds.width(), bounds.depth());
            }
        }

        List<MapChecker.Site> sites = new ArrayList<>();
        NavOverlay.Builder obstacles = NavOverlay.builder();
        Set<Integer> occupied = new LinkedHashSet<>();
        for (MapObject node : draft.population().nodes()) {
            UnitTemplate unit = templates.byId(node.template());
            if (unit == null || !isDeposit(templates, unit)) {
                problems.add("no deposit template " + node.template());
                continue;
            }
            Blueprint blueprint = templates.blueprint(unit.netIndex());
            if (blueprint == null) {
                problems.add("no deposit blueprint for " + node.template());
                continue;
            }
            MapChecker.Site site = depositSite(templates, unit.netIndex(), node.x(), node.z());
            if (economy.indexOf(site.resource()) < 0 || !Double.isFinite(site.amount()) || site.amount() <= 0) {
                problems.add("invalid deposit yield for " + node.template());
                continue;
            }
            if (!placeDeposit(bounds, slices, node, blueprint, occupied, obstacles)) {
                problems.add("invalid deposit footprint at " + node);
                continue;
            }
            sites.add(site);
        }

        for (MapObject treasure : draft.population().treasures()) {
            TreasureTemplate.Definition definition = TreasureTemplate.resolve(templates, economy, treasure.template());
            if (definition == null) {
                problems.add("invalid treasure template " + treasure.template());
                continue;
            }
            if (!occupied.add(treasure.x() * bounds.depth() + treasure.z())) {
                problems.add("treasure overlaps another object at " + treasure);
                continue;
            }
            if (!supportsMarker(
                    slices,
                    bounds.width(),
                    bounds.depth(),
                    bounds.height(),
                    treasure.x(),
                    treasure.y(),
                    treasure.z())) {
                problems.add("treasure lacks valid support at " + treasure);
            }
        }

        if (!problems.isEmpty()) {
            return new MapChecker.Report(problems, List.of());
        }

        NodeStore nodes = new NodeStore();
        NodeDiscovery.discover(nodes, economy, pagesX, pagesZ, bounds.minY(), p -> slices[p % pagesX][p / pagesX]);
        for (int id = 1; id <= nodes.count(); id++) {
            sites.add(new MapChecker.Site(
                    economy.resources().get(nodes.resource(id)).id(),
                    nodes.anchorX(id) - 0.5,
                    nodes.anchorZ(id) - 0.5,
                    (double) nodes.amount(id) / Amount.UNIT));
        }

        NavOverlay overlay = obstacles.build();
        Map<MobilityClass, SurfaceGrid> grids = new EnumMap<>(MobilityClass.class);
        for (MobilityClass mobility : MobilityClass.values()) {
            PageBuilder builder = new PageBuilder(mobility);
            List<SurfacePage> pages = new ArrayList<>(pagesX * pagesZ);
            for (int px = 0; px < pagesX; px++) {
                for (int pz = 0; pz < pagesZ; pz++) {
                    pages.add(builder.build(
                            slices[px][pz],
                            overlay,
                            new PageCoord(px, pz),
                            (x, z, floor, clearance) ->
                                    support(bounds.width(), bounds.depth(), slices, overlay, x, z, floor, clearance)));
                }
            }
            grids.put(
                    mobility,
                    SurfaceGrid.empty(bounds.width(), bounds.depth(), mobility).publishAll(pages));
        }

        MapChecker.Columns columns = new MapChecker.Columns() {
            @Override
            public int groundTop(int x, int z) {
                return MapAuthoringValidator.groundTop(slices, x, z);
            }

            @Override
            public boolean clear(int x, int z) {
                return !occupied.contains(x * bounds.depth() + z) && emptyAboveGround(slices, x, z);
            }
        };
        return MapChecker.check(new MapChecker.Input(draft.starts(), grids, columns, sites, List.of(), List.of()));
    }

    /** Whether {@code unit} is a valid deposit building template (using only {@code core.content} APIs). */
    public static boolean isDeposit(TemplateSet templates, UnitTemplate unit) {
        if (!unit.isBuilding() || templates.blueprint(unit.netIndex()) == null) {
            return false;
        }
        ValuePath amountPath = templates.valuePaths().byPath("Deposit/amount");
        ValuePath resourcePath = templates.tokenPaths().byPath("Deposit/resource");
        if (amountPath == null || resourcePath == null) {
            return false;
        }
        String resource = templates.text(unit.netIndex(), resourcePath.id());
        return resource != null && !resource.isEmpty() && templates.value(unit.netIndex(), amountPath.id()) > 0;
    }

    private static MapChecker.Site depositSite(TemplateSet templates, int netIndex, int x, int z) {
        ValuePath resourcePath = templates.tokenPaths().byPath("Deposit/resource");
        String resource = resourcePath == null ? null : templates.text(netIndex, resourcePath.id());
        ValuePath amountPath = templates.valuePaths().byPath("Deposit/amount");
        double amount = amountPath == null ? 0 : templates.value(netIndex, amountPath.id());
        return new MapChecker.Site(resource == null ? "" : resource, x, z, amount);
    }

    private static boolean placeDeposit(
            MapAuthoring.Bounds bounds,
            VoxelSlice[][] slices,
            MapObject node,
            Blueprint blueprint,
            Set<Integer> occupied,
            NavOverlay.Builder overlay) {
        Footprint probe = Footprint.of(blueprint, 0, 0, 0);
        Footprint at = Footprint.of(blueprint, node.x() - probe.spanX() / 2, node.z() - probe.spanZ() / 2, 0);
        if (at.anchorX() < 0
                || at.anchorZ() < 0
                || at.anchorX() + at.spanX() > bounds.width()
                || at.anchorZ() + at.spanZ() > bounds.depth()
                || node.y() <= 0
                || node.y() + blueprint.sizeY() > bounds.height()) {
            return false;
        }
        int[] columns = at.columns(blueprint);
        for (int cell : columns) {
            int x = cell >>> 16;
            int z = cell & 0xffff;
            if (occupied.contains(x * bounds.depth() + z)) {
                return false;
            }
            int top = groundTop(slices, x, z);
            if (top + 1 != node.y() || !emptyAboveGround(slices, x, z)) {
                return false;
            }
            short support = slices[x >> 4][z >> 4].get(x & 15, top, z & 15);
            if (!BlockClass.is(support, BlockClass.STANDABLE)
                    || BlockClass.is(support, BlockClass.HAZARD | BlockClass.WATER | BlockClass.LAVA)) {
                return false;
            }
        }
        for (int cell : columns) {
            int x = cell >>> 16;
            int z = cell & 0xffff;
            occupied.add(x * bounds.depth() + z);
            overlay.block(x, z);
        }
        return true;
    }

    private static boolean supportsMarker(
            VoxelSlice[][] slices, int width, int depth, int height, int x, int y, int z) {
        if (x < 0 || z < 0 || x >= width || z >= depth || y <= 0 || y >= height) {
            return false;
        }
        VoxelSlice slice = slices[x >> 4][z >> 4];
        short floor = slice.get(x & 15, y - 1, z & 15);
        return BlockClass.top(floor) == 16
                && BlockClass.is(floor, BlockClass.STANDABLE)
                && !BlockClass.is(floor, BlockClass.HAZARD | BlockClass.WATER | BlockClass.LAVA)
                && slice.get(x & 15, y, z & 15) == BlockClass.AIR;
    }

    private static int groundTop(VoxelSlice[][] slices, int x, int z) {
        VoxelSlice slice = slices[x >> 4][z >> 4];
        int xx = x & 15;
        int zz = z & 15;
        for (int y = slice.height() - 1; y >= 0; y--) {
            if (!BlockClass.is(slice.get(xx, y, zz), BlockClass.PASSABLE)) {
                return y;
            }
        }
        return -1;
    }

    private static boolean emptyAboveGround(VoxelSlice[][] slices, int x, int z) {
        int top = groundTop(slices, x, z);
        if (top < 0) {
            return false;
        }
        VoxelSlice slice = slices[x >> 4][z >> 4];
        int xx = x & 15;
        int zz = z & 15;
        for (int y = top + 1; y < slice.height(); y++) {
            if (slice.get(xx, y, zz) != BlockClass.AIR) {
                return false;
            }
        }
        return true;
    }

    private static int support(
            int sizeX, int sizeZ, VoxelSlice[][] slices, NavOverlay overlay, int x, int z, int floor, int clearance) {
        if (x < 0 || z < 0 || x >= sizeX || z >= sizeZ) {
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

    private static VoxelSlice clipSlice(VoxelSlice raw, int px, int pz, int width, int depth) {
        int maxX = Math.min(VoxelSlice.SIDE, width - px * VoxelSlice.SIDE);
        int maxZ = Math.min(VoxelSlice.SIDE, depth - pz * VoxelSlice.SIDE);
        if (maxX == VoxelSlice.SIDE && maxZ == VoxelSlice.SIDE) {
            return raw;
        }
        int height = raw.height();
        short[] voxels = new short[VoxelSlice.SIDE * VoxelSlice.SIDE * height];
        Arrays.fill(voxels, BlockClass.AIR);
        for (int x = 0; x < maxX; x++) {
            for (int z = 0; z < maxZ; z++) {
                for (int y = 0; y < height; y++) {
                    voxels[VoxelSlice.index(x, y, z, height)] = raw.get(x, y, z);
                }
            }
        }
        SliceMaterials src = raw.materials();
        if (src.isEmpty()) {
            return new VoxelSlice(height, voxels, SliceMaterials.none());
        }
        List<Material> legend = new ArrayList<>();
        int[] matVoxels = new int[src.size()];
        int[] matEntries = new int[src.size()];
        int count = 0;
        for (int k = 0; k < src.size(); k++) {
            int voxel = src.voxel(k);
            int column = voxel / height;
            int x = column / VoxelSlice.SIDE;
            int z = column % VoxelSlice.SIDE;
            if (x >= maxX || z >= maxZ) {
                continue;
            }
            Material material = src.material(k);
            int entry = legend.indexOf(material);
            if (entry < 0) {
                entry = legend.size();
                legend.add(material);
            }
            matVoxels[count] = voxel;
            matEntries[count++] = entry;
        }
        SliceMaterials clipped = count == 0
                ? SliceMaterials.none()
                : new SliceMaterials(legend, Arrays.copyOf(matVoxels, count), Arrays.copyOf(matEntries, count));
        return new VoxelSlice(height, voxels, clipped);
    }
}
