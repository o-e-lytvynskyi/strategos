package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.map.StartSites;
import dev.strategos.core.testkit.TerrainFixture;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * AI-16 (M13 T15): one AI on each of the ten captured terrains, starting where {@link StartSites} puts it, reaches a
 * working base by 15:00: a civic centre, 2 houses, 1 dropsite and 1 farm finished, 8 workers gathering. A fixture that misses is allowed
 * only if {@link StartSites} reports its start unqualified and no window anywhere meets the wood-and-stone rule.
 */
@Tag("slow") // ten 20-minute matches: verifySlow, not verify (core-test-budget)
class NaturalTerrainBaseTest {
    static final long BY = 15 * 60 * 20;
    /**
     * The fixtures whose AI reaches no working base, each proved the terrain's: {@link StartSites} reports the start
     * unqualified and no window anywhere meets the wood-and-stone rule. Pinned; empty when none is left.
     */
    static final String[] STARVED = {"plains", "windswept_hills", "river"};

    static final Path REPORT = Path.of("build/reports/natural-terrain/base.md");

    @Test
    void everyAiThatCanReachAWorkingBaseDoesAndTheOthersAreProvedTheTerrains() throws IOException {
        List<NaturalTerrainMeasurementTest.Row> rows = new ArrayList<>();
        List<String> starved = new ArrayList<>();
        List<String> unproved = new ArrayList<>();
        for (String name : TerrainFixture.BIOMES) {
            NaturalTerrainMeasurementTest.Row r = NaturalTerrainMeasurementTest.measure(name, true);
            rows.add(r);
            boolean reached = true;
            for (long at : new long[] {r.centre(), r.houses(), r.dropsite(), r.farm(), r.workers()}) {
                reached &= at >= 0 && at <= BY;
            }
            if (reached) {
                continue;
            }
            TerrainFixture fixture = TerrainFixture.load(name);
            List<StartSites.Resource> nodes = NaturalTerrainMeasurementTest.nodes(fixture);
            long trees = nodes.stream().filter(n -> n.resource().equals("wood")).count();
            int windows = StartSites.qualifyingWindows(StartSites.ofGrid(fixture.grid(), 0), nodes);
            if (r.qualified() || windows > 0) {
                unproved.add(name
                        + ": no base by 15:00 yet qualified=" + r.qualified() + ", " + windows
                        + " windows meet the wood-and-stone rule, " + trees + " trees in the fixture");
            } else {
                starved.add(name);
            }
        }
        String table = NaturalTerrainMeasurementTest.table(rows);
        System.out.println(table);
        Files.createDirectories(REPORT.getParent());
        Files.writeString(REPORT, table);
        assertThat(unproved)
                .as("terrains that missed the working base although StartSites found them a place")
                .isEmpty();
        assertThat(starved).as("terrains proved starved of wood or stone").containsExactlyInAnyOrder(STARVED);
    }
}
