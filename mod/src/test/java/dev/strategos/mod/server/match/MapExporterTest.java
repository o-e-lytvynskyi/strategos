package dev.strategos.mod.server.match;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import dev.strategos.core.sim.map.MapChecker;
import java.util.Collections;
import org.junit.jupiter.api.Test;

final class MapExporterTest {
    @Test
    void reportCapsItsArraysAndLineLengthsAndPreservesTotalCounts() {
        String longLine = "x".repeat(400);
        MapChecker.Report report =
                new MapChecker.Report(Collections.nCopies(64, longLine), Collections.nCopies(48, longLine));

        JsonObject json = MapExporter.validationReport(report);

        assertThat(json.get("ok").getAsBoolean()).isFalse();
        assertThat(json.get("problemCount").getAsInt()).isEqualTo(64);
        assertThat(json.get("measureCount").getAsInt()).isEqualTo(48);
        for (String field : new String[] {"problems", "measures"}) {
            assertThat(json.getAsJsonArray(field)).hasSize(32);
            assertThat(json.getAsJsonArray(field).get(0).getAsString())
                    .hasSize(256)
                    .endsWith("...");
        }
    }
}
