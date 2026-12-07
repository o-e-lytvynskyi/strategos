package dev.strategos.core.bench;

import dev.strategos.core.port.JobScratch;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.NavOverlay;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.PathJob;
import dev.strategos.core.sim.nav.PathRequest;
import dev.strategos.core.sim.nav.PathResult;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.nav.SurfacePage;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * PATH-13 (M13 T6): level-1 against level-2 HPA* search over 50 fixed long requests on a 1,024² (64 × 64 pages)
 * synthetic varied mosaic with walls, water and slopes. Sampled per request, style of {@link CrossingBench}.
 */
@Fork(2)
@State(Scope.Thread)
@BenchmarkMode(Mode.SampleTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
public class OpenWorldPathBench {
    private static final int PAGES = 64;
    private static final int REQUESTS = 50;

    private final JobScratch scratch = new JobScratch();
    private PathJob[] level1Jobs;
    private PathJob[] level2Jobs;
    private int cursor1;
    private int cursor2;

    @Setup(Level.Trial)
    public void setUp() {
        List<SurfacePage> pages = buildMosaicPages();
        int size = PAGES * VoxelSlice.SIDE;
        SurfaceGrid grid1 =
                SurfaceGrid.empty(size, size, MobilityClass.INFANTRY, false).publishAll(pages);
        SurfaceGrid grid2 =
                SurfaceGrid.empty(size, size, MobilityClass.INFANTRY, true).publishAll(pages);

        level1Jobs = new PathJob[REQUESTS];
        level2Jobs = new PathJob[REQUESTS];
        Random r = new Random(20261206L);
        int built = 0;
        long exp1 = 0;
        long exp2 = 0;
        while (built < REQUESTS) {
            int from = randomPassableNode(grid1, r);
            int gx = r.nextInt(size);
            int gz = r.nextInt(size);
            int distPages = Math.max(
                    Math.abs((grid1.nodeX(from) >> 4) - (gx >> 4)), Math.abs((grid1.nodeZ(from) >> 4) - (gz >> 4)));
            if (distPages < 16 || !holds(grid1, gx, gz, grid1.reachableFrom(from))) {
                continue;
            }
            PathRequest req = new PathRequest(built + 1, 1, 0, from, gx + 0.5, gz + 0.5, 20_000, 0, false);
            level1Jobs[built] = new PathJob(grid1, req);
            level2Jobs[built] = new PathJob(grid2, req);
            exp1 += level1Jobs[built].run(scratch).expansions();
            exp2 += level2Jobs[built].run(scratch).expansions();
            built++;
        }
        System.out.printf(
                Locale.ROOT,
                "open-world 1024^2 (%d reqs): level1 mean %.1f exp, level2 mean %.1f exp%n",
                REQUESTS,
                exp1 / (double) REQUESTS,
                exp2 / (double) REQUESTS);
    }

    @Benchmark
    public PathResult level1() {
        int i = cursor1;
        cursor1 = (i + 1) % REQUESTS;
        return level1Jobs[i].run(scratch);
    }

    @Benchmark
    public PathResult level2() {
        int i = cursor2;
        cursor2 = (i + 1) % REQUESTS;
        return level2Jobs[i].run(scratch);
    }

    private static List<SurfacePage> buildMosaicPages() {
        final int tilePages = 4;
        final int tileSide = tilePages * VoxelSlice.SIDE;
        final int variants = 8;
        VoxelSlice[][] tileSlices = new VoxelSlice[variants][tilePages * tilePages];
        Random r = new Random(17L);
        for (int v = 0; v < variants; v++) {
            VoxelWorld w = new VoxelWorld(tileSide, 16, tileSide);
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
        List<SurfacePage> pages = new ArrayList<>(PAGES * PAGES);
        for (int pz = 0; pz < PAGES; pz++) {
            for (int px = 0; px < PAGES; px++) {
                int tx = px / tilePages;
                int tz = pz / tilePages;
                int variant = ((tx * 5 + tz * 3 + (tx ^ tz)) & 0x7FFFFFFF) % variants;
                VoxelSlice slice = tileSlices[variant][(pz % tilePages) * tilePages + (px % tilePages)];
                pages.add(builder.build(slice, NavOverlay.EMPTY, new PageCoord(px, pz)));
            }
        }
        return pages;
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
