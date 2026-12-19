package dev.strategos.core.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import java.util.ArrayList;
import java.util.List;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;

/**
 * DATA-05.2 (schema versioning & migrations) and author typo diagnostics in {@link ContentSchema}.
 */
class ContentSchemaTest {

    private static final String MIN_UNIT = """
        {
          "Identity": { "name": "scout", "classes": "Unit Infantry" },
          "UnitMotion": { "walkSpeed": 0.25 },
          "Body": { "entityType": "strategos:unit_humanoid", "width": 0.6, "height": 1.8 }
        }
        """;

    @Test
    void schemaVersionOneProducesTheSameTemplateSetHashAsLegacy() {
        RawTemplate legacy = rawTemplate("test:unit/scout", "scout.json", MIN_UNIT);
        RawTemplate v1 = rawTemplate("test:unit/scout", "scout.json", """
            {
              "schemaVersion": 1,
              "Identity": { "name": "scout", "classes": "Unit Infantry" },
              "UnitMotion": { "walkSpeed": 0.25 },
              "Body": { "entityType": "strategos:unit_humanoid", "width": 0.6, "height": 1.8 }
            }
            """);

        TemplateCompiler.Result legacyResult = TemplateCompiler.compile(List.of(legacy));
        TemplateCompiler.Result v1Result = TemplateCompiler.compile(List.of(v1));

        assertThat(legacyResult.problems()).isEmpty();
        assertThat(v1Result.problems()).isEmpty();
        assertThat(v1Result.set().version()).isEqualTo(legacyResult.set().version());
    }

    @Test
    void speculativeAliasesAreErrorsEvenAlongsideCanonicalFields() {
        var fields = JsonParser.parseString(MIN_UNIT).getAsJsonObject();
        fields.addProperty("extends", "test:template/base");
        var unit = new RawTemplate(new TemplateId("test:unit/scout"), "scout.json", fields);
        RawTech tech = new RawTech(
                new TechId("test:drill"),
                "drill.json",
                JsonParser.parseString("""
                    {"name":"drill","icon":"minecraft:iron_sword","time":15,"researchTime":10}
                    """).getAsJsonObject());
        RawCiv civ = new RawCiv(
                new CivId("test:republic"),
                "republic.json",
                JsonParser.parseString("""
                    {"name":"test.civ","ai":{"profile":"boom"},"aiProfile":"skirmish"}
                    """).getAsJsonObject());
        var result = TemplateCompiler.compile(
                List.of(unit),
                List.of(tech),
                List.of(civ),
                TemplateIdTable.EMPTY,
                TechIdTable.EMPTY,
                PlaceholderBlueprints.byId());

        assertThat(result.ok()).isFalse();
        assertThat(result.problems())
                .filteredOn(p -> p.severity() == TemplateProblem.Severity.ERROR)
                .extracting(TemplateProblem::file, TemplateProblem::pointer)
                .contains(
                        Tuple.tuple("scout.json", "/extends"),
                        Tuple.tuple("drill.json", "/researchTime"),
                        Tuple.tuple("republic.json", "/aiProfile"));
    }

    @Test
    void scenarioKeysFollowTheSelectedCodecAndKeepResourceNamesOpen() {
        var json = JsonParser.parseString("""
            {"map":"test:map","victoryRule":"conquest","slots":[
                {"resources":{"test:ore":42},"playre":"human","entities":[{"template":"test:unit","d/x~":2}]}],
             "objectives":[{"id":"goal","titleKey":"goal","ordre":1}],
             "triggers":[{"id":"start","evnet":"TICK",
                "conditions":[{"type":"ELAPSED_TICKS","minTick":2,"faction":0}],
                "actions":[{"type":"END_MATCH","winnerFaction":0},{"type":"GRANT","resource":"wood",
                    "amount":1,"faction":0,"winnerFaction":1}]}]}
            """).getAsJsonObject();
        List<TemplateProblem> problems = new ArrayList<>();
        ContentSchema.migrate(ContentSchema.Kind.SCENARIO, json, "pack:strategos/scenarios/start.json", problems);
        assertThat(problems)
                .allMatch(p -> p.file().equals("pack:strategos/scenarios/start.json")
                        && p.severity() == TemplateProblem.Severity.ERROR
                        && p.message().contains("unknown key"))
                .extracting(TemplateProblem::pointer)
                .containsExactlyInAnyOrder(
                        "/victoryRule",
                        "/slots/0/playre",
                        "/slots/0/entities/0/d~1x~0",
                        "/objectives/0/ordre",
                        "/triggers/0/evnet",
                        "/triggers/0/conditions/0/faction",
                        "/triggers/0/actions/1/winnerFaction");
    }

    @Test
    void invalidOrFutureSchemaVersionsAreRejectedWithErrors() {
        List<RawTemplate> raws = List.of(
                rawTemplate("test:unit/valid", "valid.json", MIN_UNIT),
                rawTemplate(
                        "test:unit/future", "future.json", "{\"schemaVersion\": 2, \"Identity\": {\"name\": \"x\"}}"),
                rawTemplate(
                        "test:unit/negative",
                        "negative.json",
                        "{\"schemaVersion\": -1, \"Identity\": {\"name\": \"x\"}}"),
                rawTemplate(
                        "test:unit/fractional",
                        "fractional.json",
                        "{\"schemaVersion\": 1.5, \"Identity\": {\"name\": \"x\"}}"),
                rawTemplate(
                        "test:unit/text", "text.json", "{\"schemaVersion\": \"1\", \"Identity\": {\"name\": \"x\"}}"));

        TemplateCompiler.Result result = TemplateCompiler.compile(raws);

        assertThat(result.ok()).isFalse();
        assertThat(result.set().byId(new TemplateId("test:unit/valid"))).isNotNull();
        assertThat(result.set().byId(new TemplateId("test:unit/future"))).isNull();
        assertThat(result.problems())
                .extracting(TemplateProblem::file, TemplateProblem::pointer, TemplateProblem::severity)
                .containsExactlyInAnyOrder(
                        Tuple.tuple("future.json", "/schemaVersion", TemplateProblem.Severity.ERROR),
                        Tuple.tuple("negative.json", "/schemaVersion", TemplateProblem.Severity.ERROR),
                        Tuple.tuple("fractional.json", "/schemaVersion", TemplateProblem.Severity.ERROR),
                        Tuple.tuple("text.json", "/schemaVersion", TemplateProblem.Severity.ERROR));
    }

    @Test
    void unknownKeyMessagesSuggestCloseValidKeysDeterministically() {
        RawTemplate typoUnit = rawTemplate("test:unit/typo", "typo.json", """
            {
              "Identity": { "name": "typo", "colour": "red" },
              "UnitMotion": { "walkSped": 0.25 },
              "Body": { "entityType": "strategos:unit_humanoid", "width": 0.6, "height": 1.8 }
            }
            """);
        RawTech typoTech = new RawTech(
                new TechId("test:typo_tech"),
                "typo_tech.json",
                JsonParser.parseString("{\"icon\":\"minecraft:stick\",\"tim\":10,\"time\":10}")
                        .getAsJsonObject());
        RawCiv typoCiv = new RawCiv(
                new CivId("test:typo_civ"),
                "typo_civ.json",
                JsonParser.parseString("{\"name\":\"test.civ\",\"rostor\":{}}").getAsJsonObject());

        TemplateCompiler.Result result = TemplateCompiler.compile(
                List.of(typoUnit),
                List.of(typoTech),
                List.of(typoCiv),
                TemplateIdTable.EMPTY,
                TechIdTable.EMPTY,
                PlaceholderBlueprints.byId());

        assertThat(result.ok()).isFalse();
        assertThat(result.problems())
                .filteredOn(p -> p.pointer().equals("/UnitMotion/walkSped"))
                .singleElement()
                .satisfies(p -> assertThat(p.message()).contains("did you mean 'walkSpeed'?"));
        assertThat(result.problems())
                .filteredOn(p -> p.pointer().equals("/Identity/colour"))
                .singleElement()
                .satisfies(p -> assertThat(p.message()).doesNotContain("did you mean"));
        assertThat(result.problems())
                .filteredOn(p -> p.pointer().equals("/tim"))
                .singleElement()
                .satisfies(p -> assertThat(p.message()).contains("did you mean 'time'?"));
        assertThat(result.problems())
                .filteredOn(p -> p.pointer().equals("/rostor"))
                .singleElement()
                .satisfies(p -> assertThat(p.message()).contains("did you mean 'roster'?"));
    }

    private static RawTemplate rawTemplate(String id, String file, String json) {
        return new RawTemplate(
                new TemplateId(id), file, JsonParser.parseString(json).getAsJsonObject());
    }
}
