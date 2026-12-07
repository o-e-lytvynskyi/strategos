package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.strategos.core.content.TemplateSet;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * AI-14 in L1 (M11 §2.7): the composer builds the one script {@code SetAi} carries from a profile's ids, and every
 * validation names the file and the field.
 */
class AiDataTest {
    private static final TemplateSet TEMPLATES = TemplateSet.builtin();
    private static final String PROFILE =
            "{\"maxWorkers\":24,\"attack\":{\"first\":600,\"every\":150},\"openings\":[\"rush\",\"calm\"],\"personalities\":[\"even\",\"bold\"],\"defaultPersonality\":\"even\"}";
    private static final String RUSH = "{\"name\":\"rush\",\"weight\":2,\"maxWorkers\":24,\"soldierQueue\":3,"
            + "\"attack\":{\"first\":480,\"every\":120,\"min\":10,\"muster\":40,\"announce\":30},\"early\":1}";
    private static final String CALM = "{\"name\":\"calm\",\"weight\":3}";
    private static final String EVEN = "{\"name\":\"even\",\"openings\":{\"rush\":2,\"calm\":3},"
            + "\"plans\":{\"raid\":{\"weight\":1.0,\"time\":1.0}},\"expand\":{\"time\":1.0,\"share\":1.0},"
            + "\"defence\":{\"ratio\":1.0,\"allyRatio\":1.0,\"counter\":1.0},\"priorities\":{\"worker\":1.0},"
            + "\"counter\":1.0}";
    private static final String BOLD = EVEN.replace("\"even\"", "\"bold\"").replace("\"rush\":2", "\"rush\":9");

    private static Map<String, String> files(String... pairs) {
        var map = new java.util.LinkedHashMap<String, String>();
        for (int k = 0; k < pairs.length; k += 2) {
            map.put(pairs[k], pairs[k + 1]);
        }
        return map;
    }

    private static String compose(String profile, Map<String, String> openings, Map<String, String> personalities) {
        return compose(profile, openings, personalities, "");
    }

    private static String compose(
            String profile, Map<String, String> openings, Map<String, String> personalities, String pinned) {
        Function<String, @Nullable String> o = openings::get;
        Function<String, @Nullable String> p = personalities::get;
        return AiData.compose("ai/test.json", profile, o, p, TEMPLATES, pinned);
    }

    private static String compose(String opening) {
        return compose(PROFILE, files("rush", opening, "calm", CALM), files("even", EVEN, "bold", BOLD));
    }

    private static String composeWith(String personality) {
        return compose(PROFILE, files("rush", RUSH, "calm", CALM), files("even", personality, "bold", BOLD));
    }

    private static void rejects(String json, String... mentioning) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> {
                    if (json.contains("\"weight\":2,\"maxWorkers\"") || json.contains("\"name\":\"rush\"")) {
                        compose(json);
                    } else {
                        composeWith(json);
                    }
                })
                .withMessageContainingAll(mentioning);
    }

    @Test
    void retainsAnInlinePersonalityCatalogue() {
        String inline = compose(RUSH);
        String composedAgain = compose(inline, Map.of(), Map.of());
        assertThat(JsonParser.parseString(composedAgain)).isEqualTo(JsonParser.parseString(inline));
    }

    @Test
    void theOpeningsAndEveryPersonalityComeInlineAndNoneIsPinnedUnlessAsked() {
        JsonObject script = JsonParser.parseString(compose(RUSH)).getAsJsonObject();

        JsonArray openings = script.getAsJsonArray("openings");
        assertThat(openings).hasSize(2);
        assertThat(openings.get(0)).isEqualTo(JsonParser.parseString(RUSH));
        assertThat(openings.get(1)).isEqualTo(JsonParser.parseString(CALM));
        JsonArray personalities = script.getAsJsonArray("personalities");
        assertThat(personalities).hasSize(2);
        assertThat(personalities.get(0)).isEqualTo(JsonParser.parseString(EVEN));
        assertThat(personalities.get(1)).isEqualTo(JsonParser.parseString(BOLD));
        assertThat(script.has("personality"))
                .as("nothing pinned: the core draws")
                .isFalse();
        assertThat(script.has("defaultPersonality")).isFalse();
    }

    @Test
    void aPersonalityIsPinnedOnlyWhenTheCallerNamesOneTheProfileLists() {
        Map<String, String> o = files("rush", RUSH, "calm", CALM);
        Map<String, String> p = files("even", EVEN, "bold", BOLD);

        assertThat(compose(PROFILE, o, p)).doesNotContain("\"personality\"");
        assertThat(pinned(compose(PROFILE, o, p, "bold"))).isEqualTo("bold");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> compose(PROFILE.replace("\"even\"}", "\"calm\"}"), o, p))
                .withMessageContaining("ai/test.json")
                .withMessageContaining("'calm'");
    }

    private static String pinned(String script) {
        return JsonParser.parseString(script)
                .getAsJsonObject()
                .get("personality")
                .getAsString();
    }

    @Test
    void aProfileWithInlineOpeningsOrNoneIsLeftAsItIs() {
        String inline = "{\"maxWorkers\":3,\"openings\":[{\"name\":\"x\",\"weight\":1}]}";
        assertThat(JsonParser.parseString(compose(inline, Map.of(), Map.of())))
                .isEqualTo(JsonParser.parseString(inline));
        assertThat(JsonParser.parseString(compose("{\"maxWorkers\":3}", Map.of(), Map.of())))
                .isEqualTo(JsonParser.parseString("{\"maxWorkers\":3}"));
    }

    @Test
    void anUnknownOpeningNamesTheFileItShouldBe() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> compose(PROFILE, files("rush", RUSH), files("even", EVEN, "bold", BOLD)))
                .withMessageContaining("ai/openings/calm.json")
                .withMessageContaining("unknown opening 'calm'");
    }

    @Test
    void anUnknownPersonalityNamesTheFileItShouldBe() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> compose(PROFILE, files("rush", RUSH, "calm", CALM), files("even", EVEN)))
                .withMessageContaining("ai/personalities/bold.json")
                .withMessageContaining("unknown personality 'bold'");
    }

    @Test
    void aPinnedPersonalityTheProfileDoesNotListIsRefused() {
        assertThatIllegalArgumentException()
                .isThrownBy(() ->
                        compose(PROFILE, files("rush", RUSH, "calm", CALM), files("even", EVEN, "bold", BOLD), "wild"))
                .withMessageContaining("ai/test.json")
                .withMessageContaining("personalities")
                .withMessageContaining("'wild'");
    }

    @Test
    void aNumberOutOfRangeNamesTheFileAndTheField() {
        rejects(RUSH.replace("\"weight\":2", "\"weight\":0"), "ai/openings/rush.json", "weight", "outside 1..1000");
        rejects(
                RUSH.replace("\"first\":480", "\"first\":-1"),
                "ai/openings/rush.json",
                "attack.first",
                "outside 0..36000");
        rejects(
                EVEN.replace("\"raid\":{\"weight\":1.0", "\"raid\":{\"weight\":12.0"),
                "ai/personalities/even.json",
                "plans.raid.weight",
                "12.0 is outside 0..10");
        rejects(EVEN.replace("\"counter\":1.0}", "\"counter\":1.5}"), "ai/personalities/even.json", "counter");
        rejects(EVEN.replace("\"share\":1.0", "\"share\":0.0"), "ai/personalities/even.json", "expand.share");
        rejects(EVEN.replace("\"share\":1.0", "\"share\":1.3"), "ai/personalities/even.json", "expand.share");
        rejects(EVEN.replace("\"worker\":1.0", "\"worker\":50"), "ai/personalities/even.json", "priorities.worker");
    }

    @Test
    void aBuildStepOfAnUnknownBuildingOrTechnologyIsRefused() {
        String unknownBuilding = RUSH.replace(
                "\"early\":1",
                "\"early\":1,\"build\":[{\"building\":\"strategos:building/nowhere\",\"population\":6}]");
        rejects(unknownBuilding, "ai/openings/rush.json", "build[0].building", "unknown building");
        String unknownTech = RUSH.replace(
                "\"early\":1", "\"early\":1,\"build\":[{\"research\":\"strategos:no_such_tech\",\"population\":6}]");
        rejects(unknownTech, "ai/openings/rush.json", "build[0].research", "unknown technology");
        String unknownPhase =
                RUSH.replace("\"early\":1", "\"early\":1,\"build\":[{\"phase\":\"nowhere\",\"population\":6}]");
        rejects(unknownPhase, "ai/openings/rush.json", "build[0].phase", "unknown technology");
        String known = RUSH.replace(
                "\"early\":1",
                "\"early\":1,\"build\":[{\"building\":\"strategos:building/house\",\"population\":6},"
                        + "{\"phase\":\"town\",\"population\":9}]");
        assertThat(compose(known)).contains("strategos:building/house");
    }

    @Test
    void anEmptyOrZeroWeightSetIsRefused() {
        rejects(
                EVEN.replace("{\"rush\":2,\"calm\":3}", "{}"),
                "ai/personalities/even.json",
                "openings",
                "at least one opening weight");
        rejects(
                EVEN.replace("{\"rush\":2,\"calm\":3}", "{\"rush\":0,\"calm\":0}"),
                "ai/personalities/even.json",
                "openings",
                "every weight is zero");
    }

    @Test
    void aWeightOfAnOpeningTheProfileDoesNotListIsRefused() {
        rejects(
                EVEN.replace("\"calm\":3", "\"calm\":3,\"wild\":1"),
                "ai/personalities/even.json",
                "openings.wild",
                "unknown opening");
    }

    @Test
    void aTypoedFieldAndANameThatIsNotTheIdAreRefused() {
        rejects(RUSH.replace("maxWorkers", "maxWorker"), "ai/openings/rush.json", "maxWorker", "unknown field");
        rejects(RUSH.replace("\"name\":\"rush\"", "\"name\":\"fast\""), "ai/openings/rush.json", "name", "'fast'");
        rejects(
                EVEN.replace("\"plans\":{\"raid\"", "\"plans\":{\"siege\""),
                "ai/personalities/even.json",
                "plans.siege");
        rejects(EVEN.replace("\"worker\":1.0", "\"gold\":1.0"), "ai/personalities/even.json", "priorities.gold");
    }

    @Test
    void notJsonIsRefusedWithTheFile() {
        rejects("{\"name\":\"rush\",", "ai/openings/rush.json");
    }
}
