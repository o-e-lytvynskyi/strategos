package dev.strategos.core.sim.nav;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.port.JobScratch;
import dev.strategos.core.testkit.Percentiles;
import dev.strategos.core.testkit.TerrainFixture;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * M13 §5 (T6): search times and expansions on a 2,048² (128 × 128 pages) synthetic varied mosaic with lakes and long
 * ridges with gaps for 200 seeded long requests (16–120 pages apart), comparing level 1 alone against level 2, plus
 * cluster build time and {@link Clusters#bytes()}.
 */
@Tag("slow")
class OpenWorldSearchMeasurementTest {
    private static final int PAGES = 128;
    private static final int HEIGHT = 16;

    @Test
    void measure2048MosaicSearchAndClusters() {
        measure("synthetic detour mosaic", detourMosaicPages(PAGES, PAGES, 42L));
    }

    /** §5's T6 row: the ten T8 fixtures tiled into a 2,048² mosaic (8 x 8 tiles of 256², the ten in turn). */
    @Test
    void measure2048FixtureMosaicSearchAndClusters() {
        TerrainFixture mosaic = TerrainFixture.mosaic(TerrainFixture.BIOMES, PAGES, PAGES);
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        List<SurfacePage> pages = new ArrayList<>(PAGES * PAGES);
        for (int pz = 0; pz < PAGES; pz++) {
            for (int px = 0; px < PAGES; px++) {
                PageCoord coord = new PageCoord(px, pz);
                pages.add(builder.build(mosaic.slice(coord), NavOverlay.EMPTY, coord));
            }
        }
        measure("T8 fixture mosaic", pages);
    }

    private static void measure(String label, List<SurfacePage> pages) {
        int size = PAGES * VoxelSlice.SIDE;
        SurfaceGrid unclustered =
                SurfaceGrid.empty(size, size, MobilityClass.INFANTRY, false).publishAll(pages);
        SurfaceGrid clustered =
                SurfaceGrid.empty(size, size, MobilityClass.INFANTRY, true).publishAll(pages);

        Clusters clusters = clustered.clusters();
        assertThat(clusters).isNotNull();

        long buildStartNs = System.nanoTime();
        Clusters.of(clustered, clustered.portals());
        long buildNs = System.nanoTime() - buildStartNs;

        int clusterCount = clusters.count();
        long entranceSum = 0;
        int entranceMax = 0;
        for (int c = 0; c < clusterCount; c++) {
            int len = clusters.cluster(c).nodes.length;
            entranceSum += len;
            if (len > entranceMax) {
                entranceMax = len;
            }
        }
        double entranceMean = clusterCount == 0 ? 0.0 : entranceSum / (double) clusterCount;

        Random r = new Random(20261207L);
        List<PathRequest> requests = new ArrayList<>(200);
        int id = 1;
        while (requests.size() < 200) {
            int from = randomPassableNode(unclustered, r);
            int gx = r.nextInt(unclustered.sizeX());
            int gz = r.nextInt(unclustered.sizeZ());
            int distPages = Math.max(
                    Math.abs((unclustered.nodeX(from) >> 4) - (gx >> 4)),
                    Math.abs((unclustered.nodeZ(from) >> 4) - (gz >> 4)));
            if (distPages < 16 || distPages > 120 || !holds(unclustered, gx, gz, unclustered.reachableFrom(from))) {
                continue;
            }
            requests.add(new PathRequest(id++, 1, 0, from, gx + 0.5, gz + 0.5, 20_000, 0, false));
        }

        JobScratch l1Scratch = new JobScratch();
        JobScratch l2Scratch = new JobScratch();
        // Warm up JIT before timing.
        for (int i = 0; i < 20; i++) {
            PathRequest req = requests.get(i);
            new PathJob(unclustered, req).run(l1Scratch);
            new PathJob(clustered, req).run(l2Scratch);
        }

        long[] l1Nanos = new long[requests.size()];
        long[] l2Nanos = new long[requests.size()];
        long[] l1Exp = new long[requests.size()];
        long[] l2Exp = new long[requests.size()];

        int l1Ok = 0;
        int l1Partial = 0;
        int l1NoPath = 0;
        int l2Ok = 0;
        int l2Partial = 0;
        int l2NoPath = 0;
        int l2Corridor = 0;
        int l2Legs = 0;
        int l2Unrestricted = 0;
        HierarchicalSearch l2Hierarchical = l2Scratch.get(HierarchicalSearch.class, HierarchicalSearch::new);
        for (int i = 0; i < requests.size(); i++) {
            PathRequest req = requests.get(i);
            long t0 = System.nanoTime();
            PathResult r1 = new PathJob(unclustered, req).run(l1Scratch);
            long t1 = System.nanoTime();
            PathResult r2 = new PathJob(clustered, req).run(l2Scratch);
            long t2 = System.nanoTime();

            switch (r1.status()) {
                case OK -> l1Ok++;
                case PARTIAL -> l1Partial++;
                case NO_PATH -> l1NoPath++;
                case BUSY -> {}
            }
            switch (r2.status()) {
                case OK -> l2Ok++;
                case PARTIAL -> l2Partial++;
                case NO_PATH -> l2NoPath++;
                case BUSY -> {}
            }
            switch (l2Hierarchical.lastRoute()) {
                case CORRIDOR -> l2Corridor++;
                case LEGS -> l2Legs++;
                case UNRESTRICTED -> l2Unrestricted++;
            }
            l1Nanos[i] = t1 - t0;
            l2Nanos[i] = t2 - t1;
            l1Exp[i] = r1.expansions();
            l2Exp[i] = r2.expansions();
        }

        System.out.printf(
                Locale.ROOT,
                "M13 T6 MEASUREMENT (2,048^2 / 128x128 pages, %s)%n"
                        + "  entrances per cluster: mean=%.2f max=%d (across %d clusters)%n"
                        + "  clusters.bytes() = %d B (%.2f MB), cluster build time = %.2f ms%n"
                        + "  level 1 (200 reqs, 16..120 pages, OK=%d PARTIAL=%d NO_PATH=%d): "
                        + "time p50=%.3f ms p95=%.3f ms p99=%.3f ms; expansions p50=%d p95=%d p99=%d%n"
                        + "  level 2 (200 reqs, 16..120 pages, OK=%d PARTIAL=%d NO_PATH=%d, "
                        + "routes: corridor=%d legs=%d unrestricted=%d): "
                        + "time p50=%.3f ms p95=%.3f ms p99=%.3f ms; expansions p50=%d p95=%d p99=%d%n",
                label,
                entranceMean,
                entranceMax,
                clusterCount,
                clusters.bytes(),
                clusters.bytes() / (1024.0 * 1024.0),
                buildNs / 1_000_000.0,
                l1Ok,
                l1Partial,
                l1NoPath,
                Percentiles.percentile(l1Nanos, 0.50) / 1_000_000.0,
                Percentiles.percentile(l1Nanos, 0.95) / 1_000_000.0,
                Percentiles.percentile(l1Nanos, 0.99) / 1_000_000.0,
                Percentiles.percentile(l1Exp, 0.50),
                Percentiles.percentile(l1Exp, 0.95),
                Percentiles.percentile(l1Exp, 0.99),
                l2Ok,
                l2Partial,
                l2NoPath,
                l2Corridor,
                l2Legs,
                l2Unrestricted,
                Percentiles.percentile(l2Nanos, 0.50) / 1_000_000.0,
                Percentiles.percentile(l2Nanos, 0.95) / 1_000_000.0,
                Percentiles.percentile(l2Nanos, 0.99) / 1_000_000.0,
                Percentiles.percentile(l2Exp, 0.50),
                Percentiles.percentile(l2Exp, 0.95),
                Percentiles.percentile(l2Exp, 0.99));
    }

    private static List<SurfacePage> detourMosaicPages(int pagesX, int pagesZ, long seed) {
        final int tilePages = 4;
        final int tileSide = tilePages * VoxelSlice.SIDE;
        final int variants = 8;
        VoxelSlice[][] tileSlices = new VoxelSlice[variants][tilePages * tilePages];
        Random r = new Random(seed);
        for (int v = 0; v < variants; v++) {
            VoxelWorld w = new VoxelWorld(tileSide, HEIGHT, tileSide);
            double phaseX = r.nextDouble() * Math.PI * 2;
            double phaseZ = r.nextDouble() * Math.PI * 2;
            for (int x = 0; x < tileSide; x++) {
                for (int z = 0; z < tileSide; z++) {
                    int edgeDist = Math.min(Math.min(x, tileSide - 1 - x), Math.min(z, tileSide - 1 - z));
                    int ground = 1;
                    if (edgeDist > 4 && (v & 1) == 0) {
                        double hill = Math.sin(x * 0.06 + phaseX) + Math.cos(z * 0.06 + phaseZ);
                        ground = Math.max(1, Math.min(3, 1 + (int) Math.round(hill)));
                    }
                    w.fill(x, 0, z, x, ground - 1, z, VoxelFixtures.SOLID);
                    if (edgeDist > 5 && v % 4 == 0 && Math.abs(x - 28) <= 3 && Math.abs(z - 28) <= 8) {
                        w.set(x, ground, z, VoxelFixtures.WATER);
                    } else if (edgeDist > 5 && v % 4 == 2 && Math.abs(x - 42) <= 4 && Math.abs(z - 18) <= 4) {
                        w.set(x, ground - 1, z, VoxelFixtures.SOUL_SAND);
                    }
                }
            }
            if ((v & 1) == 1) {
                int wallX = 16 + (v % 3) * 12;
                int wallZStart = 12 + ((v * 7) % 16);
                w.fill(wallX, 1, wallZStart, wallX, 6, wallZStart + 18, VoxelFixtures.SOLID);

                int wallZ = 18 + ((v + 1) % 3) * 12;
                int wallXStart = 14 + ((v * 11) % 16);
                w.fill(wallXStart, 1, wallZ, wallXStart + 18, 6, wallZ, VoxelFixtures.SOLID);
            }
            for (int tpz = 0; tpz < tilePages; tpz++) {
                for (int tpx = 0; tpx < tilePages; tpx++) {
                    tileSlices[v][tpz * tilePages + tpx] = w.slice(new PageCoord(tpx, tpz));
                }
            }
        }
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        List<SurfacePage> pages = new ArrayList<>(pagesX * pagesZ);
        short[] editBuf = new short[VoxelSlice.SIDE * VoxelSlice.SIDE * HEIGHT];
        for (int pz = 0; pz < pagesZ; pz++) {
            for (int px = 0; px < pagesX; px++) {
                int tx = px / tilePages;
                int tz = pz / tilePages;
                int variant = ((tx * 5 + tz * 3 + (tx ^ tz)) & 0x7FFFFFFF) % variants;
                VoxelSlice base = tileSlices[variant][(pz % tilePages) * tilePages + (px % tilePages)];
                VoxelSlice slice = applyMacroFeatures(base, px, pz, editBuf);
                pages.add(builder.build(slice, NavOverlay.EMPTY, new PageCoord(px, pz)));
            }
        }
        return pages;
    }

    private static VoxelSlice applyMacroFeatures(VoxelSlice base, int px, int pz, short[] buf) {
        int x0 = px * VoxelSlice.SIDE;
        int z0 = pz * VoxelSlice.SIDE;
        boolean touched = false;
        for (int lx = 0; lx < VoxelSlice.SIDE; lx++) {
            int x = x0 + lx;
            for (int lz = 0; lz < VoxelSlice.SIDE; lz++) {
                int z = z0 + lz;
                if (inLake(x, z) || onRidge(x, z)) {
                    if (!touched) {
                        for (int bx = 0; bx < VoxelSlice.SIDE; bx++) {
                            for (int bz = 0; bz < VoxelSlice.SIDE; bz++) {
                                for (int by = 0; by < HEIGHT; by++) {
                                    buf[VoxelSlice.index(bx, by, bz, HEIGHT)] = base.get(bx, by, bz);
                                }
                            }
                        }
                        touched = true;
                    }
                    int colBase = (lx * VoxelSlice.SIDE + lz) * HEIGHT;
                    for (int y = 0; y < HEIGHT; y++) {
                        buf[colBase + y] = VoxelFixtures.AIR;
                    }
                    if (inLake(x, z)) {
                        buf[colBase] = VoxelFixtures.SOLID;
                        buf[colBase + 1] = VoxelFixtures.WATER;
                        buf[colBase + 2] = VoxelFixtures.WATER;
                    } else {
                        for (int y = 0; y <= 6; y++) {
                            buf[colBase + y] = VoxelFixtures.SOLID;
                        }
                    }
                }
            }
        }
        return touched ? new VoxelSlice(HEIGHT, buf) : base;
    }

    private static boolean inLake(int x, int z) {
        return inEllipse(x, z, 440, 520, 160, 120)
                || inEllipse(x, z, 1380, 480, 180, 130)
                || inEllipse(x, z, 980, 1040, 210, 150)
                || inEllipse(x, z, 500, 1520, 150, 170)
                || inEllipse(x, z, 1540, 1500, 170, 140);
    }

    private static boolean inEllipse(int x, int z, int cx, int cz, int rx, int rz) {
        double dx = (x - cx) / (double) rx;
        double dz = (z - cz) / (double) rz;
        return dx * dx + dz * dz <= 1.0;
    }

    private static boolean onRidge(int x, int z) {
        // Long ridges with narrow gaps, plus deep U-shaped canyon pockets forcing long detours.
        if (z >= 350 && z <= 352 && x >= 120 && x <= 1150 && !(x >= 460 && x <= 476) && !(x >= 840 && x <= 856)) {
            return true;
        }
        if (z >= 1360 && z <= 1362 && x >= 680 && x <= 1920 && !(x >= 1020 && x <= 1036) && !(x >= 1520 && x <= 1536)) {
            return true;
        }
        if (x >= 720 && x <= 722 && z >= 140 && z <= 1300 && !(z >= 560 && z <= 576) && !(z >= 960 && z <= 976)) {
            return true;
        }
        if (x >= 1300 && x <= 1302 && z >= 640 && z <= 1860 && !(z >= 820 && z <= 836) && !(z >= 1480 && z <= 1496)) {
            return true;
        }
        // U-pocket opening east around (320..640, 780..980)
        if (x >= 320 && x <= 640 && (z == 780 || z == 980)) {
            return true;
        }
        if (x == 320 && z >= 780 && z <= 980) {
            return true;
        }
        // U-pocket opening west around (1200..1620, 1060..1260)
        if (x >= 1200 && x <= 1620 && (z == 1060 || z == 1260)) {
            return true;
        }
        return x == 1620 && z >= 1060 && z <= 1260;
    }

    private static int randomPassableNode(SurfaceGrid grid, Random r) {
        while (true) {
            int x = r.nextInt(grid.sizeX());
            int z = r.nextInt(grid.sizeZ());
            if (grid.count(x, z) > 0 && Surface.passable(grid.surface(x, z, 0))) {
                return grid.node(x, z, 0);
            }
        }
    }

    private static boolean holds(SurfaceGrid grid, int x, int z, BitSet reachable) {
        for (int layer = 0; layer < grid.count(x, z); layer++) {
            if (reachable.get(grid.component(grid.node(x, z, layer)))) {
                return true;
            }
        }
        return false;
    }
}
