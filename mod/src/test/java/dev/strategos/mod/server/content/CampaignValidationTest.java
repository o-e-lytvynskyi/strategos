package dev.strategos.mod.server.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonParser;
import dev.strategos.core.content.TemplateProblem;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.scenario.ScenarioValidation;
import dev.strategos.core.sim.space.ChunkMask;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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

class CampaignValidationTest {
    private static final String BASE = """
        {"map":"pack:map","slots":[{"player":"human","entities":[]}],
         "objectives":[{"id":"goal","titleKey":"pack.goal"}],
         "triggers":[{"id":"advance","conditions":[%s],"actions":[%s]}]}
        """;
    private static final String COMPLETE = """
        {"type":"COMPLETE_OBJECTIVE","objectiveId":"goal"}
        """;

    @TempDir
    Path root;

    @Test
    void validPackLoadsAndInvalidScenarioReferencesAreReportedWithPointers() throws IOException {
        put("scenarios", "start", BASE.formatted("""
            {"type":"OWN_COUNT","faction":0,"target":"strategos:unit/worker","minCount":1}
            """, COMPLETE));
        put("campaigns", "demo", campaign("pack:start"));
        assertThat(lint()).isEmpty();

        put("scenarios", "start", BASE.formatted("""
            {"type":"OWN_COUNT","faction":1,"target":"pack:missing","minCount":1},
            {"type":"TECH_RESEARCHED","faction":0,"techId":"pack:missing_tech"},
            {"type":"OBJECTIVE_STATE","objectiveId":"missing","state":"ACTIVE"},
            {"type":"AREA_ENTERED","faction":0,"x1":8,"x2":5,"z1":2,"z2":9,"minCount":1}
            """, """
            {"type":"SPAWN_WAVE","faction":0,"template":"pack:missing_unit","x":1,"z":1,"count":1},
            {"type":"GRANT","faction":0,"resource":"missing_resource","amount":1},
            {"type":"FAIL_OBJECTIVE","objectiveId":"missing"},
            {"type":"END_MATCH","winnerFaction":1}
            """));
        assertThat(lint())
                .extracting(TemplateProblem::pointer)
                .containsExactly(
                        "/triggers/0/conditions/0/faction",
                        "/triggers/0/conditions/0/target",
                        "/triggers/0/conditions/1/techId",
                        "/triggers/0/conditions/2/objectiveId",
                        "/triggers/0/conditions/3",
                        "/triggers/0/actions/0/template",
                        "/triggers/0/actions/1/resource",
                        "/triggers/0/actions/2/objectiveId",
                        "/triggers/0/actions/3/winnerFaction",
                        "/chapters/0/scenarioId");
    }

    @Test
    void packLintNamesTheResourceAndExactPathForEachUnknownKey() throws IOException {
        put("scenarios", "start", BASE.formatted("", COMPLETE));
        put("scenarios", "bad", BASE.formatted("", """
            {"type":"COMPLETE_OBJECTIVE","objectiveId":"goal","faction":2}
            """));
        put(
                "campaigns",
                "demo",
                campaign("pack:start")
                        .replace("\"pack.chapter\"", "\"pack.chapter\",\"carryOver\":{\"resource\":true}"));
        assertThat(lint())
                .extracting(p -> p.file() + " " + p.pointer())
                .containsExactly(
                        "pack:strategos/scenarios/bad.json /triggers/0/actions/0/faction",
                        "pack:strategos/campaigns/demo.json /chapters/0/carryOver/resource");
    }

    @Test
    void rejectedArenaSetupExplainsTheOffendingFieldToThePlayer() {
        var scenario = Scenarios.parse(JsonParser.parseString(BASE.formatted("", """
            {"type":"REVEAL_AREA","faction":0,"x":0,"z":16,"radius":2}
            """)), "test.json", "bounds test");
        var config = new MatchConfig(new MatchId(1), 0, new MatchBounds(16, 16, 0, 31, 1), 1, MatchRules.DEFAULTS);
        assertThatThrownBy(() -> Scenarios.validateScript(scenario, config, TemplateSet.builtin()))
                .isInstanceOf(ScenarioValidation.Rejected.class)
                .hasMessage("Scenario rejected at /triggers/0/actions/0/z: z coordinate is outside the arena");
    }

    @Test
    void reportsCoordinatesOutsideAKnownArena() {
        var scenario = Scenarios.parse(JsonParser.parseString(BASE.formatted("""
            {"type":"AREA_ENTERED","faction":0,"x1":-1,"x2":15,"z1":0,"z2":16,"minCount":1}
            """, """
            {"type":"SPAWN_WAVE","faction":0,"template":"strategos:unit/worker","x":16,"z":15,"count":1},
            {"type":"REVEAL_AREA","faction":0,"x":0,"z":16,"radius":2}
            """)), "test.json", "bounds test");
        var templates = TemplateSet.builtin();
        var economy = EconomyRules.DEFAULTS;
        assertThat(ScenarioValidation.problems(scenario.script(), "test.json", 1, templates, economy))
                .isEmpty();
        assertThat(ScenarioValidation.problems(
                        scenario.script(), "test.json", 1, templates, economy, new MatchBounds(16, 16, 0, 31, 1)))
                .extracting(TemplateProblem::pointer)
                .containsExactly(
                        "/triggers/0/conditions/0/x1",
                        "/triggers/0/conditions/0/z2",
                        "/triggers/0/actions/0/x",
                        "/triggers/0/actions/1/z");
    }

    @Test
    void maskedSetupChecksCoordinatePairsBeforeInstallingTheScenario() {
        var templates = TemplateSet.builtin();
        var mask = ChunkMask.of(3, 3, (x, z) -> x == 0 || z == 0 && x == 1 || z == 2);
        var bounds = new MatchBounds(48, 48, 0, 31, 1, mask);
        var config = new MatchConfig(new MatchId(1), 0, bounds, 1, MatchRules.DEFAULTS);
        String condition = """
            {"type":"AREA_ENTERED","faction":0,"x1":32,"x2":39,"z1":32,"z2":39,"minCount":1}
            """;
        String wave = """
            {"type":"SPAWN_WAVE","faction":0,"template":"strategos:unit/worker","x":%d,"z":%d,"count":1}
            """;
        var valid = Scenarios.parse(
                JsonParser.parseString(BASE.formatted(condition, wave.formatted(35, 35))),
                "test.json",
                "masked scenario");
        assertThat(bounds.contains(35, 0)).isFalse();
        Scenarios.validateScript(valid, config, templates);

        var hole = Scenarios.parse(
                JsonParser.parseString(BASE.formatted(condition, wave.formatted(20, 20))),
                "test.json",
                "masked scenario");
        assertThat(bounds.contains(20, 0)).isTrue();
        assertThat(bounds.contains(0, 20)).isTrue();
        assertThat(ScenarioValidation.problems(
                        hole.script(), "test.json", 1, templates, config.rules().economy(), bounds))
                .containsExactly(TemplateProblem.error(
                        "test.json", "/triggers/0/actions/0", "coordinates x=20.0, z=20.0 are outside the area"));
        assertThatThrownBy(() -> Scenarios.validateScript(hole, config, templates))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("/triggers/0/actions/0")
                .hasMessageContaining("x=20.0, z=20.0");
    }

    @Test
    void rejectsDuplicateAndMissingChapterTargetsAndFutureVersions() throws IOException {
        put("scenarios", "start", BASE.formatted("", COMPLETE));
        put("campaigns", "demo", campaign("pack:start", "pack:missing", "pack:start"));
        assertThat(lint())
                .extracting(TemplateProblem::pointer)
                .containsExactly("/chapters/1/scenarioId", "/chapters/2/scenarioId");

        var future = JsonParser.parseString(campaign("pack:start")).getAsJsonObject();
        future.addProperty("schemaVersion", 2);
        List<TemplateProblem> problems = new ArrayList<>();
        assertThat(Campaigns.parse(future, "future.json", problems)).isNull();
        assertThat(problems).extracting(TemplateProblem::pointer).containsExactly("/schemaVersion");
    }

    @Test
    void rejectsUnknownKindsAndDuplicateDefinitionIds() throws IOException {
        put(
                "scenarios",
                "event",
                BASE.formatted("", COMPLETE)
                        .replace("\"id\":\"advance\"", "\"id\":\"advance\",\"event\":\"UNKNOWN_EVENT\""));
        put("scenarios", "condition", BASE.formatted("{\"type\":\"UNKNOWN_CONDITION\"}", COMPLETE));
        put("scenarios", "action", BASE.formatted("", "{\"type\":\"UNKNOWN_ACTION\"}"));
        put("scenarios", "duplicate", """
            {"map":"pack:map","slots":[{"player":"human","entities":[]}],
             "objectives":[{"id":"goal","titleKey":"one"},{"id":"goal","titleKey":"two"}],
             "triggers":[{"id":"duplicate","actions":[%s]},{"id":"duplicate","actions":[%s]}]}
            """.formatted(COMPLETE, COMPLETE));
        assertThat(lint().stream().map(TemplateProblem::toString).toList())
                .anyMatch(problem -> problem.contains("UNKNOWN_EVENT"))
                .anyMatch(problem -> problem.contains("UNKNOWN_CONDITION"))
                .anyMatch(problem -> problem.contains("UNKNOWN_ACTION"))
                .anyMatch(problem -> problem.contains("duplicate objective ID goal"))
                .anyMatch(problem -> problem.contains("duplicate trigger ID duplicate"));
    }

    private static String campaign(String... ids) {
        List<String> chapters = new ArrayList<>();
        for (String id : ids) {
            chapters.add("{\"scenarioId\":\"" + id + "\",\"titleKey\":\"pack.chapter\"}");
        }
        return """
            {"id":"pack:demo","titleKey":"pack.title","descriptionKey":"pack.description","chapters":[%s]}
            """.formatted(String.join(",", chapters));
    }

    private void put(String kind, String name, String json) throws IOException {
        Path file = root.resolve("data/pack/strategos/" + kind + "/" + name + ".json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, json);
    }

    private List<TemplateProblem> lint() {
        PathPackResources pack = new PathPackResources(
                new PackLocationInfo("pack", Component.literal("pack"), PackSource.BUILT_IN, Optional.empty()), root);
        try (MultiPackResourceManager resources = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack))) {
            return Campaigns.lint(resources, TemplateSet.builtin(), EconomyRules.DEFAULTS);
        }
    }
}
