package dev.strategos.mod.server.match;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.protocol.SkirmishSetup;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * M14 §1.3 step 1: {@code /strategos skirmish strategos:lakeside observe seed=14} sets up two computers on the lake
 * map: the map's id is a map like any other, its scenario is the one made for it, and a watched match of two seats plays
 * the scenario's first two slots, the starts across the lake from each other.
 */
class SkirmishLakesideTest {
    private static final String DATA = "data/strategos/strategos/";

    private static String resource(String path) throws IOException {
        try (InputStream in = SkirmishLakesideTest.class.getClassLoader().getResourceAsStream(DATA + path)) {
            assertThat(in).as(path).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Scenario scenario() throws IOException {
        return Scenario.CODEC
                .parse(JsonOps.INSTANCE, JsonParser.parseString(resource("scenarios/lakeside.json")))
                .getOrThrow();
    }

    @Test
    void theScenarioIsMadeForTheMapAndAWatchedMatchOfTwoPlaysItsFirstTwoSlots() throws IOException {
        Scenario scenario = scenario();
        MapManifest manifest = MapManifest.CODEC
                .parse(JsonOps.INSTANCE, JsonParser.parseString(resource("maps/lakeside.json")))
                .getOrThrow();
        assertThat(scenario.map()).isEqualTo(manifest.id()).isEqualTo(SkirmishSetup.LAKESIDE);
        assertThat(scenario.slots()).hasSize(4);
        Scenario two = Skirmishes.fitted(scenario, 2);
        assertThat(two.slots()).isEqualTo(scenario.slots().subList(0, 2));
        assertThat(manifest.startSlots().get(0).x()
                        + manifest.startSlots().get(1).x())
                .as("starts 0 and 1 face each other across the lake")
                .isEqualTo(383);
        assertThat(Skirmishes.fitted(scenario, 4)).isSameAs(scenario);
    }
}
