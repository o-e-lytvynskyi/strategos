package dev.strategos.core.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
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
    void legacyAliasesMigrateToSchemaVersionOneWithWarnings() {
        RawTemplate base = rawTemplate("test:template/base", "base.json", """
                {
                  "abstract": true,
                  "UnitMotion": { "walkSpeed": 0.2 },
                  "Body": { "entityType": "strategos:unit_humanoid", "width": 0.6, "height": 1.8 }
                }
                """);
        RawTemplate unit = rawTemplate("test:unit/scout", "scout.json", """
                {
                  "extends": "test:template/base",
                  "Identity": { "name": "scout" }
                }
                """);
        RawTech tech = new RawTech(
                new TechId("test:drill"),
                "drill.json",
                JsonParser.parseString("{\"name\":\"drill\",\"icon\":\"minecraft:iron_sword\",\"researchTime\":15}")
                        .getAsJsonObject());
        RawCiv civ = new RawCiv(
                new CivId("test:republic"),
                "republic.json",
                JsonParser.parseString(
                                "{\"name\":\"test.civ\","
                                        + "\"roles\":{\"centre\":\"test:unit/scout\"},"
                                        + "\"aiProfile\":\"boom\"}")
                        .getAsJsonObject());

        TemplateCompiler.Result result = TemplateCompiler.compile(
                List.of(base, unit),
                List.of(tech),
                List.of(civ),
                TemplateIdTable.EMPTY,
                TechIdTable.EMPTY,
                PlaceholderBlueprints.byId());

        assertThat(result.ok()).isTrue();
        assertThat(result.set().byId(new TemplateId("test:unit/scout"))).isNotNull();
        TechDef compiledTech = result.set().tech(new TechId("test:drill"));
        assertThat(compiledTech).isNotNull();
        assertThat(Objects.requireNonNull(compiledTech).ticks()).isEqualTo(300);
        CivDef compiledCiv = result.set().civ(new CivId("test:republic"));
        assertThat(compiledCiv).isNotNull();
        assertThat(Objects.requireNonNull(compiledCiv).aiProfile()).isEqualTo("boom");
        assertThat(result.problems())
                .allMatch(p -> p.severity() == TemplateProblem.Severity.WARNING)
                .extracting(TemplateProblem::file, TemplateProblem::pointer)
                .containsExactlyInAnyOrder(
                        Tuple.tuple("scout.json", "/extends"),
                        Tuple.tuple("drill.json", "/researchTime"),
                        Tuple.tuple("republic.json", "/aiProfile"));

        List<TemplateProblem> scenarioProblems = new ArrayList<>();
        var migratedScenario = ContentSchema.migrate(
                ContentSchema.Kind.SCENARIO,
                JsonParser.parseString("{\"map\":\"proving_ground\",\"victoryRule\":\"conquest\"}")
                        .getAsJsonObject(),
                "scenario.json",
                scenarioProblems);
        assertThat(migratedScenario).isNotNull();
        assertThat(Objects.requireNonNull(migratedScenario).get("victory").getAsString()).isEqualTo("conquest");
        assertThat(scenarioProblems)
                .extracting(TemplateProblem::pointer, TemplateProblem::severity)
                .containsExactly(Tuple.tuple("/victoryRule", TemplateProblem.Severity.WARNING));
    }

    @Test
    void invalidOrFutureSchemaVersionsAreRejectedWithErrors() {
        List<RawTemplate> raws = List.of(
                rawTemplate("test:unit/valid", "valid.json", MIN_UNIT),
                rawTemplate(
                        "test:unit/future",
                        "future.json",
                        "{\"schemaVersion\": 2, \"Identity\": {\"name\": \"x\"}}"),
                rawTemplate(
                        "test:unit/negative",
                        "negative.json",
                        "{\"schemaVersion\": -1, \"Identity\": {\"name\": \"x\"}}"),
                rawTemplate(
                        "test:unit/fractional",
                        "fractional.json",
                        "{\"schemaVersion\": 1.5, \"Identity\": {\"name\": \"x\"}}"),
                rawTemplate(
                        "test:unit/text",
                        "text.json",
                        "{\"schemaVersion\": \"1\", \"Identity\": {\"name\": \"x\"}}"));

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
