package dev.strategos.core.sim.map;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.StartSlot;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.testkit.TerrainFixture;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * AI-16 (M13 T15): what finding the starts of an open-world area costs: one pass over its captured pages and the pick,
 * on 512 x 512, 1,024 x 1,024 and 2,048 x 2,048 blocks of a captured forest tiled to size. Measurement: the times and
 * the peak heap go to {@code build/reports/natural-terrain/start-sites-scale.md}; only that the starts are found is
 * asserted.
 */
@Tag("slow")
class StartSitesScaleTest {
    static final Path REPORT = Path.of("build/reports/natural-terrain/start-sites-scale.md");

    @Test
    void theScanAndThePickAtThreeAreaSizes() throws IOException {
        TerrainFixture tile = TerrainFixture.load("forest");
        int tilePages = tile.pagesX();
        StringBuilder sb = new StringBuilder(
                "| area | run | scan ms | pick ms | peak heap above start MB |\n|---|---|---|---|---|\n");
        for (int side : new int[] {512, 1024, 2048}) {
            int pages = side / 16;
            for (int round = 0;
                    round < 3;
                    round++) { // round 0 of a size: the JIT only warm from the smaller ones; 2: warm
                System.gc();
                long base = used();
                AtomicLong peak = new AtomicLong(base);
                Thread sampler = new Thread(() -> {
                    while (!Thread.currentThread().isInterrupted()) {
                        peak.accumulateAndGet(used(), Math::max);
                        try {
                            Thread.sleep(2);
                        } catch (InterruptedException e) {
                            return;
                        }
                    }
                });
                sampler.setDaemon(true);
                sampler.start();
                long t0 = System.nanoTime();
                StartSites.Scanned scanned = StartSites.scan(
                        pages,
                        pages,
                        tile.minY(),
                        p -> tile.sliceBytes(new PageCoord(p % pages % tilePages, p / pages % tilePages)));
                long t1 = System.nanoTime();
                List<StartSlot> starts = StartSites.pickQualified(
                                scanned.ground((x, z) -> true), scanned.resources(), List.of(), 2, 90f)
                        .starts();
                long t2 = System.nanoTime();
                sampler.interrupt();
                assertThat(starts).as("%d x %d", side, side).isNotEmpty();
                if (round == 0 || round == 2) {
                    sb.append("| %d x %d | %s | %d | %d | %d |%n"
                            .formatted(
                                    side,
                                    side,
                                    round == 0 ? "first" : "warm",
                                    (t1 - t0) / 1_000_000,
                                    (t2 - t1) / 1_000_000,
                                    (peak.get() - base) >> 20));
                }
            }
        }
        System.out.println(sb);
        Files.createDirectories(REPORT.getParent());
        Files.writeString(REPORT, sb.toString());
    }

    private static long used() {
        Runtime r = Runtime.getRuntime();
        return r.totalMemory() - r.freeMemory();
    }
}
