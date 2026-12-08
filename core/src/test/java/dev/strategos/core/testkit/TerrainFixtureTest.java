package dev.strategos.core.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.Scenario;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.ai.HeadlessMatch;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.nav.SurfacePage;
import dev.strategos.core.sim.nav.VoxelSlice;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Verifies the ten captured vanilla terrain fixtures (AI-16, M13 T8): binary round-trip, pinned surface summaries,
 * mosaic tiling, total resource size under 4 MB, and a 600-tick headless match on the forest fixture.
 */
final class TerrainFixtureTest {
    private static final long MAX_TOTAL_BYTES = 4L * 1024 * 1024;
    private static final int MOSAIC_TILES = 4;

    private static final int COLUMNS_PER_256 = 256 * 256;

    private record Expected(int pages, long standableColumns, long totalSurfaces) {
        double meanSurfaces() {
            return (double) totalSurfaces / COLUMNS_PER_256;
        }
    }

    // Pinned from the terrain spike capture (seed 20261022, 256x256 per biome).
    private static final Map<String, Expected> PINNED = Map.of(
            "plains", new Expected(256, 53_561L, 58_729L),
            "forest", new Expected(256, 60_624L, 64_454L),
            "taiga", new Expected(256, 59_469L, 62_689L),
            "desert", new Expected(256, 65_336L, 69_364L),
            "savanna", new Expected(256, 64_738L, 76_430L),
            "swamp", new Expected(256, 64_232L, 69_352L),
            "jungle", new Expected(256, 57_528L, 60_329L),
            "windswept_hills", new Expected(256, 64_850L, 69_395L),
            "badlands", new Expected(256, 65_269L, 68_549L),
            "river", new Expected(256, 58_063L, 62_170L));

    @Test
    void allTenFixturesLoadRoundTripAndMatchPinnedSummary() throws IOException {
        for (String biome : TerrainFixture.BIOMES) {
            byte[] fileBytes;
            try (InputStream in = TerrainFixture.class.getResourceAsStream("/terrain/" + biome + ".bin.gz")) {
                assertThat(in).as("fixture %s present on classpath", biome).isNotNull();
                fileBytes = in.readAllBytes();
            }
            TerrainFixture fixture = TerrainFixture.decode(fileBytes);
            assertThat(fixture.encodeUncompressed())
                    .as("%s canonical uncompressed round-trip", biome)
                    .isEqualTo(TerrainFixture.decode(fixture.encode()).encodeUncompressed());
            assertThat(TerrainFixture.decode(fixture.encode()).encode())
                    .as("%s gzip round-trip", biome)
                    .isEqualTo(fixture.encode());

            MatchBounds bounds = fixture.bounds();
            assertThat(bounds.sizeX()).isEqualTo(256);
            assertThat(bounds.sizeZ()).isEqualTo(256);

            TerrainFixture.Summary summary = fixture.summarize();
            Expected expected = PINNED.get(biome);
            assertThat(expected).isNotNull();
            System.out.printf(
                    "terrain %-16s pages=%d standable=%d meanSurfaces=%.4f bytes=%d%n",
                    biome,
                    summary.pages(),
                    summary.standableColumns(),
                    summary.meanSurfacesPerColumn(),
                    fileBytes.length);
            assertThat(summary.pages()).as("%s pages", biome).isEqualTo(expected.pages());
            assertThat(summary.standableColumns())
                    .as("%s standable columns", biome)
                    .isEqualTo(expected.standableColumns());
            assertThat(summary.meanSurfacesPerColumn())
                    .as("%s mean surfaces", biome)
                    .isCloseTo(expected.meanSurfaces(), org.assertj.core.data.Offset.offset(1e-6));
        }
    }

    @Test
    void headlessMatchRuns600TicksOnForestFixture() {
        TerrainFixture forest = TerrainFixture.load("forest");
        Scenario scenario = HeadlessMatch.firstLoop();
        HeadlessMatch.Result result = HeadlessMatch.run(
                HeadlessMatch.Ground.of(forest),
                scenario,
                Seeds.first("canary"),
                600L,
                HeadlessMatch.read("ai/first_loop.json"),
                (h, out) -> {},
                false);
        assertThat(result.summary().failure()).isEmpty();
        assertThat(result.summary().ticks()).isEqualTo(600L);
    }

    @Test
    void mosaicFourByFourYieldsGridWithSourcePages() {
        List<String> names = TerrainFixture.BIOMES.subList(0, 4);
        TerrainFixture first = TerrainFixture.load(names.getFirst());
        int pxTile = first.pagesX();
        int pzTile = first.pagesZ();
        TerrainFixture mosaic = TerrainFixture.mosaic(names, pxTile * MOSAIC_TILES, pzTile * MOSAIC_TILES);
        SurfaceGrid grid = mosaic.grid();

        List<TerrainFixture> sources = names.stream().map(TerrainFixture::load).toList();
        List<SurfaceGrid> sourceGrids =
                sources.stream().map(TerrainFixture::grid).toList();
        for (int pz = 0; pz < mosaic.pagesZ(); pz++) {
            int tz = pz / pzTile;
            int lz = pz % pzTile;
            for (int px = 0; px < mosaic.pagesX(); px++) {
                int tx = px / pxTile;
                int lx = px % pxTile;
                int srcIdx = (tz * MOSAIC_TILES + tx) % sources.size();
                PageCoord dstCoord = new PageCoord(px, pz);
                PageCoord srcCoord = new PageCoord(lx, lz);
                VoxelSlice dstSlice = mosaic.slice(dstCoord);
                VoxelSlice srcSlice = sources.get(srcIdx).slice(srcCoord);
                assertThat(dstSlice).isEqualTo(srcSlice);
                SurfacePage dstPage = grid.page(px, pz);
                SurfacePage srcPage = sourceGrids.get(srcIdx).page(lx, lz);
                assertThat(dstPage.base()).isEqualTo(srcPage.base());
                assertThat(dstPage.overflowColumns()).isEqualTo(srcPage.overflowColumns());
                for (int col = 0; col < SurfacePage.COLUMNS; col++) {
                    assertThat(dstPage.count(col)).isEqualTo(srcPage.count(col));
                    for (int k = 0; k < srcPage.count(col); k++) {
                        assertThat(dstPage.surface(col, k)).isEqualTo(srcPage.surface(col, k));
                    }
                }
            }
        }
    }

    @Test
    void totalFixtureDirectorySizeAtMost4Mb() throws IOException {
        Path root = Path.of(System.getProperty("strategos.repoRoot", ".."));
        Path dir = root.resolve("core/src/testFixtures/resources/terrain");
        assertThat(Files.isDirectory(dir)).as("terrain fixture dir %s", dir).isTrue();
        long totalBytes = 0;
        for (String biome : TerrainFixture.BIOMES) {
            Path file = dir.resolve(biome + ".bin.gz");
            assertThat(Files.isRegularFile(file)).as("missing fixture %s", file).isTrue();
            totalBytes += Files.size(file);
        }
        assertThat(totalBytes).isLessThanOrEqualTo(MAX_TOTAL_BYTES);
    }
}
