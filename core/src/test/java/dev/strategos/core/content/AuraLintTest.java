package dev.strategos.core.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.strategos.core.shared.TemplateId;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * CMB-14: {@code Auras/<id>} is linted at compile time: every defect is a {@link TemplateProblem} at the JSON pointer
 * of the field, never an exception; well-formed auras and defaults read back as written and index ascending by id.
 */
class AuraLintTest {
    private static final String UNIT = """
            {"Identity":{"classes":"Unit Infantry Soldier"},"UnitMotion":{"walkSpeed":0.25},
             "Body":{"entityType":"strategos:unit_humanoid","width":0.6,"height":1.8}}
            """;

    private static final String MOD = "[{\"path\":\"UnitMotion/walkSpeed\",\"op\":\"mul\",\"value\":1.2}]";

    private static RawTemplate raw(String id, String file, String auras) {
        JsonObject json = JsonParser.parseString(UNIT).getAsJsonObject();
        if (auras != null) {
            json.add("Auras", JsonParser.parseString(auras));
        }
        return new RawTemplate(new TemplateId(id), file, json);
    }

    private static TemplateCompiler.Result compile(String auras) {
        return TemplateCompiler.compile(List.of(raw("strategos:unit/test", "test.json", auras)));
    }

    private static String aura(String fields) {
        return "{\"x\":{" + fields + "}}";
    }

    private static String aura(String radius, String rest) {
        return aura("\"radius\":" + radius + (rest.isEmpty() ? "" : "," + rest) + ",\"modifiers\":" + MOD);
    }

    static Stream<Arguments> defects() {
        return Stream.of(
                Arguments.of("auras not an object", "\"bad\"", "/Auras", "expected an object"),
                Arguments.of("invalid aura id", "{\"Bad Id\":{}}", "/Auras/Bad Id", "not an aura id"),
                Arguments.of("aura entry not an object", "{\"x\":4}", "/Auras/x", "expected an object"),
                Arguments.of("unknown key", aura("8", "\"colour\":1"), "/Auras/x/colour", "unknown key"),
                Arguments.of("missing radius", aura("\"modifiers\":" + MOD), "/Auras/x/radius", "expected a number"),
                Arguments.of("zero radius", aura("0", ""), "/Auras/x/radius", "above 0.0"),
                Arguments.of("negative radius", aura("-2", ""), "/Auras/x/radius", "above 0.0"),
                Arguments.of("radius past cap", aura("129", ""), "/Auras/x/radius", "to " + AuraDef.MAX_RADIUS),
                Arguments.of("non-number radius", aura("\"far\"", ""), "/Auras/x/radius", "expected a number"),
                Arguments.of("zero period", aura("8", "\"period\":0"), "/Auras/x/period", "whole number"),
                Arguments.of("negative period", aura("8", "\"period\":-5"), "/Auras/x/period", "whole number"),
                Arguments.of("fractional period", aura("8", "\"period\":1.5"), "/Auras/x/period", "whole number"),
                Arguments.of("period past cap", aura("8", "\"period\":72001"), "/Auras/x/period", "whole number"),
                Arguments.of(
                        "non-string classes", aura("8", "\"classes\":123"), "/Auras/x/classes", "class filter string"),
                Arguments.of(
                        "malformed class filter",
                        aura("8", "\"classes\":\"Infantry++Soldier\""),
                        "/Auras/x/classes",
                        "malformed class filter"),
                Arguments.of(
                        "leading plus class filter",
                        aura("8", "\"classes\":\"+Infantry\""),
                        "/Auras/x/classes",
                        "malformed class filter"),
                Arguments.of(
                        "bare bang class filter",
                        aura("8", "\"classes\":\"!\""),
                        "/Auras/x/classes",
                        "malformed class filter"),
                Arguments.of(
                        "unknown class token",
                        aura("8", "\"classes\":\"Wizard\""),
                        "/Auras/x/classes",
                        "unknown class 'Wizard'"),
                Arguments.of(
                        "unknown negated class token",
                        aura("8", "\"classes\":\"Infantry !Wizard\""),
                        "/Auras/x/classes",
                        "unknown class 'Wizard'"),
                Arguments.of(
                        "invalid affects string",
                        aura("8", "\"affects\":\"enemy\""),
                        "/Auras/x/affects",
                        "unknown 'enemy'"),
                Arguments.of("non-string affects", aura("8", "\"affects\":1"), "/Auras/x/affects", "expected one of"),
                Arguments.of("missing modifiers", aura("\"radius\":8"), "/Auras/x/modifiers", "at least one"),
                Arguments.of(
                        "empty modifiers", aura("\"radius\":8,\"modifiers\":[]"), "/Auras/x/modifiers", "at least one"),
                Arguments.of(
                        "too many modifiers",
                        aura("\"radius\":8,\"modifiers\":["
                                + String.join(
                                        ",",
                                        List.of(
                                                "{\"path\":\"UnitMotion/walkSpeed\",\"op\":\"add\",\"value\":0.1}",
                                                "{\"path\":\"UnitMotion/walkSpeed\",\"op\":\"add\",\"value\":0.1}",
                                                "{\"path\":\"UnitMotion/walkSpeed\",\"op\":\"add\",\"value\":0.1}",
                                                "{\"path\":\"UnitMotion/walkSpeed\",\"op\":\"add\",\"value\":0.1}",
                                                "{\"path\":\"UnitMotion/walkSpeed\",\"op\":\"add\",\"value\":0.1}",
                                                "{\"path\":\"UnitMotion/walkSpeed\",\"op\":\"add\",\"value\":0.1}",
                                                "{\"path\":\"UnitMotion/walkSpeed\",\"op\":\"add\",\"value\":0.1}",
                                                "{\"path\":\"UnitMotion/walkSpeed\",\"op\":\"add\",\"value\":0.1}",
                                                "{\"path\":\"UnitMotion/walkSpeed\",\"op\":\"add\",\"value\":0.1}"))
                                + "]"),
                        "/Auras/x/modifiers",
                        "at most " + AbilityKinds.MAX_MODIFIERS),
                Arguments.of(
                        "unknown modifier op",
                        aura(
                                "\"radius\":8,\"modifiers\":[{\"path\":\"UnitMotion/walkSpeed\",\"op\":\"pow\",\"value\":2}]"),
                        "/Auras/x/modifiers/0/op",
                        "unknown 'pow'"),
                Arguments.of(
                        "invalid modifier value",
                        aura(
                                "\"radius\":8,\"modifiers\":[{\"path\":\"UnitMotion/walkSpeed\",\"op\":\"mul\",\"value\":\"x\"}]"),
                        "/Auras/x/modifiers/0/value",
                        "finite number"),
                Arguments.of(
                        "unknown modifier path",
                        aura("\"radius\":8,\"modifiers\":[{\"path\":\"Wings/span\",\"op\":\"add\",\"value\":2}]"),
                        "/Auras/x/modifiers/0/path",
                        "no template has a number"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("defects")
    void aDefectIsAProblemAtItsPointerAndNeverAnException(String name, String auras, String pointer, String part) {
        TemplateCompiler.Result result = compile(auras);
        assertThat(result.ok()).isFalse();
        assertThat(result.problems())
                .filteredOn(p -> p.pointer().equals(pointer))
                .as("a problem at %s among %s", pointer, result.problems())
                .isNotEmpty()
                .anySatisfy(p -> assertThat(p.message()).contains(part));
        assertThat(result.problems()).allSatisfy(p -> assertThat(p.file()).isEqualTo("test.json"));
    }

    @Test
    void aBuildingTakesNoAuras() {
        JsonObject json = JsonParser.parseString(
                        "{\"Identity\":{},\"Building\":{\"blueprint\":\"strategos:house\"}," + "\"Auras\":{\"x\":{}}}")
                .getAsJsonObject();
        TemplateCompiler.Result result = TemplateCompiler.compile(
                List.of(new RawTemplate(new TemplateId("strategos:building/b"), "b.json", json)));
        assertThat(result.problems()).extracting(TemplateProblem::pointer).contains("/Auras");
    }

    @Test
    void anIdIsOneAuraWhereverItAppearsSoTemplatesMustDeclareItAlike() {
        String same = aura("10", "");
        String other = aura("12", "");
        TemplateCompiler.Result alike = TemplateCompiler.compile(
                List.of(raw("strategos:unit/a", "a.json", same), raw("strategos:unit/b", "b.json", same)));
        assertThat(alike.problems()).isEmpty();
        assertThat(alike.set().auras()).hasSize(1);
        assertThat(alike.set()
                        .aurasOf(Objects.requireNonNull(alike.set().byId(new TemplateId("strategos:unit/b")))
                                .netIndex()))
                .extracting(AuraDef::id)
                .containsExactly("x");
        TemplateCompiler.Result differ = TemplateCompiler.compile(
                List.of(raw("strategos:unit/a", "a.json", same), raw("strategos:unit/b", "b.json", other)));
        assertThat(differ.problems()).singleElement().satisfies(p -> {
            assertThat(p.file()).isEqualTo("b.json");
            assertThat(p.pointer()).isEqualTo("/Auras/x");
            assertThat(p.message()).contains("differs").contains("a.json");
        });
    }

    @Test
    void defaultsAndExplicitFieldsReadBackAsWrittenInIdOrder() {
        TemplateCompiler.Result result = compile("""
                {
                  "zeal": {
                    "radius": 10,
                    "modifiers": [ { "path": "Attack/Melee/hack", "op": "add", "value": 3 } ]
                  },
                  "banner": {
                    "radius": 12.5,
                    "period": 15,
                    "classes": "Infantry+!Soldier",
                    "affects": "allied",
                    "modifiers": [
                      { "path": "UnitMotion/walkSpeed", "op": "mul", "value": 1.15 },
                      { "path": "Resistance/hack", "op": "replace", "value": 5 }
                    ]
                  }
                }
                """);
        assertThat(result.problems()).isEmpty();
        TemplateSet set = result.set();
        assertThat(set.hasAuras()).isTrue();
        assertThat(set.auras()).extracting(AuraDef::id).containsExactly("banner", "zeal");
        assertThat(set.auraIndex("banner")).isZero();
        assertThat(set.auraIndex("zeal")).isEqualTo(1);
        assertThat(set.auraIndex("missing")).isEqualTo(-1);

        AuraDef banner = Objects.requireNonNull(set.aura("banner"));
        assertThat(banner.radius()).isEqualTo(12.5);
        assertThat(banner.period()).isEqualTo(15);
        assertThat(banner.classes()).isEqualTo("Infantry+!Soldier");
        assertThat(banner.affects()).isEqualTo(AuraDef.Affects.ALLIED);
        assertThat(banner.modifiers())
                .containsExactly(
                        new AuraDef.Mod("UnitMotion/walkSpeed", "mul", 1.15),
                        new AuraDef.Mod("Resistance/hack", "replace", 5));

        AuraDef zeal = Objects.requireNonNull(set.aura("zeal"));
        assertThat(zeal.period()).isEqualTo(AuraDef.DEFAULT_PERIOD).isEqualTo(20);
        assertThat(zeal.classes()).isEmpty();
        assertThat(zeal.affects()).isEqualTo(AuraDef.Affects.OWN);
        assertThat(set.version()).isNotEqualTo(compile(null).set().version());
    }

    @Test
    void builtinSetHasNoAurasAndOverMaxAbilitiesReportsLintProblemWithoutThrowing() {
        TemplateSet builtin = TemplateSet.builtin();
        assertThat(builtin.hasAuras()).isTrue();
        assertThat(builtin.auras()).extracting(AuraDef::id).containsExactly("aegis", "battle_cry", "logistics");
        assertThat(builtin.aurasOf(0)).isEmpty();
        assertThat(builtin.auraIndicesOf(-1)).isEmpty();

        JsonObject first = JsonParser.parseString(UNIT).getAsJsonObject();
        JsonObject firstAbilities = new JsonObject();
        JsonObject body = JsonParser.parseString(
                        "{\"target\":\"none\",\"effects\":[{\"kind\":\"heal\",\"params\":{\"amount\":1}}]}")
                .getAsJsonObject();
        for (int k = 0; k < AuraDef.MAX_ABILITIES_BEFORE_AURAS; k++) {
            firstAbilities.add(String.format("a%04d", k), body);
        }
        first.add("Abilities", firstAbilities);
        RawTemplate atCap = new RawTemplate(new TemplateId("strategos:unit/first"), "first.json", first);

        TemplateCompiler.Result ok = TemplateCompiler.compile(List.of(atCap));
        assertThat(ok.ok()).isTrue();
        assertThat(ok.problems()).isEmpty();
        assertThat(ok.set().abilities()).hasSize(AuraDef.MAX_ABILITIES_BEFORE_AURAS);

        JsonObject second = JsonParser.parseString(UNIT).getAsJsonObject();
        JsonObject secondAbilities = new JsonObject();
        secondAbilities.add("overflow", body);
        second.add("Abilities", secondAbilities);
        RawTemplate overCap = new RawTemplate(new TemplateId("strategos:unit/second"), "second.json", second);

        TemplateCompiler.Result failed = TemplateCompiler.compile(List.of(atCap, overCap));
        assertThat(failed.ok()).isFalse();
        assertThat(failed.problems()).singleElement().satisfies(p -> {
            assertThat(p.file()).isEqualTo("second.json");
            assertThat(p.pointer()).isEqualTo("/Abilities/overflow");
            assertThat(p.message()).contains("aura source base");
        });
    }

    @Test
    void overMaxHeroTemplatesReportsLintProblemWithoutThrowing() {
        List<RawTemplate> atCap = new java.util.ArrayList<>(Long.SIZE);
        for (int k = 0; k < Long.SIZE; k++) {
            JsonObject json = JsonParser.parseString(UNIT).getAsJsonObject();
            json.getAsJsonObject("Identity").addProperty("classes", "Unit Hero");
            atCap.add(new RawTemplate(
                    new TemplateId(String.format("strategos:unit/hero_%02d", k)),
                    String.format("hero_%02d.json", k),
                    json));
        }
        TemplateCompiler.Result ok = TemplateCompiler.compile(atCap);
        assertThat(ok.ok()).isTrue();
        assertThat(ok.problems()).isEmpty();
        assertThat(ok.set().heroes()).hasSize(Long.SIZE);

        JsonObject extra = JsonParser.parseString(UNIT).getAsJsonObject();
        extra.getAsJsonObject("Identity").addProperty("classes", "Unit Hero");
        List<RawTemplate> overCap = new java.util.ArrayList<>(atCap);
        overCap.add(new RawTemplate(new TemplateId("strategos:unit/hero_overflow"), "hero_overflow.json", extra));

        TemplateCompiler.Result failed = TemplateCompiler.compile(overCap);
        assertThat(failed.ok()).isFalse();
        assertThat(failed.set().heroes()).hasSize(Long.SIZE);
        assertThat(failed.problems()).singleElement().satisfies(p -> {
            assertThat(p.file()).isEqualTo("hero_overflow.json");
            assertThat(p.pointer()).isEqualTo("/Identity/classes");
            assertThat(p.message()).contains("hero templates");
        });

        List<TemplateCompiler.Flat> flats = new java.util.ArrayList<>(Long.SIZE + 1);
        for (int k = 0; k < overCap.size(); k++) {
            flats.add(new TemplateCompiler.Flat(
                    overCap.get(k).id(), k, overCap.get(k).json()));
        }
        TemplateCompiler.Result flatFailed = TemplateCompiler.fromFlattened(flats);
        assertThat(flatFailed.ok()).isFalse();
        assertThat(flatFailed.set().heroes()).hasSize(Long.SIZE);
        assertThat(flatFailed.problems()).singleElement().satisfies(p -> {
            assertThat(p.file()).isEqualTo("strategos:unit/hero_overflow");
            assertThat(p.pointer()).isEqualTo("/Identity/classes");
            assertThat(p.message()).contains("hero templates");
        });
    }
}
