package dev.strategos.mod.server.content;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateProblem;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.mod.StrategosServer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ScenarioReloadResourceManagerTest {
    @TempDir
    Path directory;

    @Test
    void reloadLintsTheSuppliedScenarioAndCampaignResources() throws IOException {
        var templates = TemplateSet.builtin();
        try (var missingObjective = resources("missing_objective", "missing", "silver");
                var missingResource = resources("missing_resource", "goal", "copper");
                var valid = resources("valid", "goal", "silver")) {
            assertThat(StrategosServer.lintReloadResources(missingObjective, templates))
                    .extracting(TemplateProblem::pointer)
                    .containsExactly("/triggers/0/actions/0/objectiveId", "/chapters/0/scenarioId");
            assertThat(StrategosServer.lintReloadResources(missingResource, templates))
                    .extracting(TemplateProblem::pointer)
                    .containsExactly("/triggers/0/actions/1/resource", "/chapters/0/scenarioId");
            assertThat(StrategosServer.lintReloadResources(valid, templates)).isEmpty();
        }
    }

    private MultiPackResourceManager resources(String name, String objective, String resource) throws IOException {
        Path root = directory.resolve(name);
        Path data = root.resolve("data/pack/strategos");
        Files.createDirectories(data.resolve("scenarios"));
        Files.createDirectories(data.resolve("campaigns"));
        Files.createDirectories(data.resolve("resources"));
        Files.writeString(data.resolve("resources/" + resource + ".json"), """
            {"order":0,"subtypes":["ore"]}
            """);
        Files.writeString(data.resolve("scenarios/start.json"), """
            {"map":"pack:map","slots":[{"player":"human","entities":[]}],
             "objectives":[{"id":"goal","titleKey":"pack.goal"}],
             "triggers":[{"id":"advance",
                          "conditions":[{"type":"OWN_COUNT","faction":0,"target":"strategos:unit/worker","minCount":1}],
                          "actions":[{"type":"COMPLETE_OBJECTIVE","objectiveId":"%s"},
                                     {"type":"GRANT","faction":0,"resource":"silver","amount":10}]}]}
            """.formatted(objective));
        Files.writeString(data.resolve("campaigns/demo.json"), """
            {"id":"pack:demo","titleKey":"pack.title","descriptionKey":"pack.description",
             "chapters":[{"scenarioId":"pack:start","titleKey":"pack.chapter"}]}
            """);
        var pack = new PathPackResources(
                new PackLocationInfo(name, Component.literal(name), PackSource.BUILT_IN, Optional.empty()), root);
        return new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack));
    }
}
