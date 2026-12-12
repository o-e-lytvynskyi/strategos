package dev.strategos.mod.server.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.Scenario;
import dev.strategos.mod.server.content.Scenarios;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

/**
 * M14 §1.3 step 1: {@code /strategos skirmish strategos:lakeside ...} takes the lake map as it takes any other: the map
 * the command resolves is the map of a scenario the data pack holds, found as {@code Skirmishes.scenarioFor} finds it
 * (a scenario file whose {@code map} is that id).
 */
class LakesideSkirmishCommandTest {
    @Test
    void theCommandResolvesTheLakeMapToTheScenarioMadeForIt() throws IOException {
        ResourceLocation map = ResourceLocation.parse("strategos:lakeside");
        String resolved = MatchCommands.setup(map, "level=hard").map();
        assertThat(MatchCommands.parseSkirmishArgs(map, "").area()).isNull();

        String path = "/data/" + map.getNamespace() + "/" + Scenarios.DIR + "/" + map.getPath() + ".json";
        try (var stream = LakesideSkirmishCommandTest.class.getResourceAsStream(path)) {
            assertThat(stream).as("the data pack's scenario file %s", path).isNotNull();
            Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8);
            Scenario scenario = Scenario.CODEC
                    .parse(JsonOps.INSTANCE, JsonParser.parseReader(reader))
                    .getOrThrow(IllegalStateException::new);
            assertThat(scenario.map()).isEqualTo(resolved);
        }
    }
}
