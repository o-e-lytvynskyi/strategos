package dev.strategos.mod.server.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.sim.ai.Levels;
import dev.strategos.core.sim.ai.StrategyScript;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * AI-14 in L2 (M11 §2.7): the mod's shipped {@code ai/} files, read by {@link AiProfiles} through a real resource
 * manager over a pack of the mod's resources, compose the script of today; and a broken file of a copy of the pack is
 * refused with its file and its field.
 */
class AiDataLoadTest {
    private static final TemplateSet TEMPLATES = TemplateSet.builtin();
    private static final String AI = "data/strategos/strategos/ai";

    @TempDir
    Path temp;

    @Test
    void theShippedProfilesComposeAndEveryLevelResolvesAndFitsSetAi() {
        String script = compose(resourceRoot(), "skirmish", "");

        StrategyScript parsed = StrategyScript.parse(Levels.resolve(script, "normal"));
        assertThat(parsed.openings())
                .extracting(StrategyScript.Opening::name, StrategyScript.Opening::weight)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("rush", 2),
                        org.assertj.core.groups.Tuple.tuple("boom", 2),
                        org.assertj.core.groups.Tuple.tuple("balanced", 3));
        for (String level : Levels.names()) {
            assertThat(Levels.resolve(script, level).length())
                    .as(level)
                    .isLessThanOrEqualTo(dev.strategos.core.protocol.SetAi.SCRIPT_BYTES);
        }
        for (String profile : List.of("battle", "economy", "first_loop")) {
            assertThat(JsonParser.parseString(compose(resourceRoot(), profile, "")))
                    .as(profile + " passes through")
                    .isEqualTo(JsonParser.parseString(read(resourceRoot().resolve(AI + "/" + profile + ".json"))));
        }
    }

    @Test
    void balancedComposesToTodaysScriptAndItsPersonalityIsNeutral() {
        JsonObject composed = JsonParser.parseString(compose(resourceRoot(), "skirmish", "balanced"))
                .getAsJsonObject();
        JsonObject block = null;
        for (var e : composed.getAsJsonArray("personalities")) {
            if (e.getAsJsonObject().get("name").getAsString().equals("balanced")) {
                block = e.getAsJsonObject();
            }
        }
        composed.remove("personalities");
        composed.remove("personality");

        assertThat(composed)
                .as("the script of before AI-14, openings inline")
                .isEqualTo(JsonParser.parseString(fixture("skirmish-before-t14.json")));
        assertThat(compose(resourceRoot(), "skirmish", ""))
                .as("no setup pins: the core draws")
                .doesNotContain("\"personality\":");
        assertThat(block.getAsJsonObject("openings"))
                .as("today's opening weights")
                .isEqualTo(JsonParser.parseString("{\"rush\":2,\"boom\":2,\"balanced\":3}"));
        assertThat(block.get("counter").getAsDouble()).isEqualTo(1.0);
        for (String scaled : List.of("expand", "defence")) {
            block.getAsJsonObject(scaled)
                    .entrySet()
                    .forEach(e -> assertThat(e.getValue().getAsDouble())
                            .as(scaled + "." + e.getKey())
                            .isEqualTo(1.0));
        }
        block.getAsJsonObject("plans")
                .entrySet()
                .forEach(plan -> plan.getValue()
                        .getAsJsonObject()
                        .entrySet()
                        .forEach(e -> assertThat(e.getValue().getAsDouble())
                                .as("plans." + plan.getKey() + "." + e.getKey())
                                .isEqualTo(1.0)));
        block.getAsJsonObject("priorities")
                .entrySet()
                .forEach(e -> assertThat(e.getValue().getAsDouble())
                        .as("priorities." + e.getKey())
                        .isEqualTo(1.0));
    }

    @Test
    void everyShippedPersonalityComposesAndParses() {
        for (String personality : List.of("balanced", "aggressive", "defensive", "economic")) {
            String script = compose(resourceRoot(), "skirmish", personality);
            assertThat(script).contains("\"personality\":\"" + personality + "\"");
            StrategyScript.parse(Levels.resolve(script, "hard"));
        }
    }

    @Test
    void aProfileWithoutAFileIsNull() {
        assertThat(compose(resourceRoot(), "no_such_profile", "")).isNull();
    }

    @Test
    void invalidProfilePathSegmentsAreRefused() {
        for (String id : List.of(".", "..", "strategos:maps/../skirmish", "/skirmish", "skirmish/", "maps//skirmish")) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> compose(resourceRoot(), id, ""))
                    .withMessage("invalid computer profile id '" + id + "'");
        }
    }

    @Test
    void invalidOpeningPathSegmentsAreRefused() {
        edit("skirmish.json", s -> s.replace("\"rush\",", "\"nested/./rush\","));
        assertRefused("invalid computer opening id 'nested/./rush'");
        edit("skirmish.json", s -> s.replace("\"nested/./rush\",", "\"..\","));
        assertRefused("invalid computer opening id '..'");
    }

    @Test
    void invalidPersonalityPathSegmentsAreRefused() {
        edit("skirmish.json", s -> s.replace("\"economic\"", "\"nested/../economic\""));
        assertRefused("invalid computer personality id 'nested/../economic'");
        edit("skirmish.json", s -> s.replace("\"nested/../economic\"", "\".\""));
        assertRefused("invalid computer personality id '.'");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> compose(resourceRoot(), "skirmish", ".."))
                .withMessage("invalid computer personality id '..'");
    }

    @Test
    void anUnknownOpeningIdIsRefusedWithTheFile() {
        edit(
                "skirmish.json",
                s -> s.replace(
                        "\"balanced\"\n  ],\n  \"personalities\"",
                        "\"balanced\",\n    \"ambush\"\n  ],\n  \"personalities\""));
        assertRefused("ai/openings/ambush.json", "unknown opening 'ambush'");
    }

    @Test
    void anUnknownPersonalityIdIsRefusedWithTheFile() {
        edit("skirmish.json", s -> s.replace("\"economic\"", "\"economic\",\n    \"sly\""));
        assertRefused("ai/personalities/sly.json", "unknown personality 'sly'");
    }

    @Test
    void aNumberOutOfRangeIsRefusedWithFileAndField() {
        edit("openings/rush.json", s -> s.replace("\"first\": 480", "\"first\": -5"));
        assertRefused("ai/openings/rush.json", "attack.first", "outside 0..36000");
    }

    @Test
    void aPersonalityNumberOutOfRangeIsRefusedWithFileAndField() {
        edit("personalities/aggressive.json", s -> s.replace("\"ratio\": 0.9", "\"ratio\": 40"));
        assertRefused("ai/personalities/aggressive.json", "defence.ratio", "40 is outside 0.1..10");
    }

    @Test
    void aBuildStepOfAnUnknownBuildingIsRefusedWithFileAndField() {
        edit(
                "openings/rush.json",
                s -> s.replace(
                        "\"early\": 1",
                        "\"early\": 1,\n  \"build\": [{\"building\": \"strategos:building/castle_of_clouds\", \"population\": 6}]"));
        assertRefused(
                "ai/openings/rush.json", "build[0].building", "unknown building 'strategos:building/castle_of_clouds'");
    }

    @Test
    void aBuildStepOfAnUnknownTechnologyIsRefusedWithFileAndField() {
        edit(
                "openings/boom.json",
                s -> s.replace(
                        "\"soldierQueue\": 2",
                        "\"soldierQueue\": 2,\n  \"build\": [{\"research\": \"strategos:alchemy\", \"population\": 9}]"));
        assertRefused("ai/openings/boom.json", "build[0].research", "unknown technology 'strategos:alchemy'");
    }

    @Test
    void anEmptyWeightSetIsRefusedWithFileAndField() {
        Path file = temp.resolve(AI + "/personalities/defensive.json");
        edit("personalities/defensive.json", s -> {
            JsonObject o = JsonParser.parseString(s).getAsJsonObject();
            o.add("openings", new JsonObject());
            return o.toString();
        });
        assertThat(file).exists();
        assertRefused("ai/personalities/defensive.json", "openings", "at least one opening weight");
    }

    @Test
    void aWeightOfAnOpeningTheProfileDoesNotListIsRefused() {
        edit("personalities/economic.json", s -> s.replace("\"boom\": 5", "\"boom\": 5,\n    \"siege\": 1"));
        assertRefused("ai/personalities/economic.json", "openings.siege", "unknown opening");
    }

    private void assertRefused(String... mentioning) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> compose(temp, "skirmish", ""))
                .withMessageContainingAll(mentioning);
    }

    /** Copies the shipped {@code ai/} files into the test's pack once, then rewrites {@code file} of it. */
    private void edit(String file, java.util.function.UnaryOperator<String> change) {
        Path target = temp.resolve(AI);
        try {
            if (!Files.isDirectory(target)) {
                Path source = resourceRoot().resolve(AI);
                try (Stream<Path> files = Files.walk(source)) {
                    for (Path p : (Iterable<Path>) files::iterator) {
                        Path to = target.resolve(source.relativize(p).toString());
                        if (Files.isDirectory(p)) {
                            Files.createDirectories(to);
                        } else {
                            Files.copy(p, to);
                        }
                    }
                }
            }
            Path path = target.resolve(file);
            String before = Files.readString(path);
            String after = change.apply(before);
            assertThat(after).as("the edit of " + file + " changes it").isNotEqualTo(before);
            Files.writeString(path, after);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String compose(Path root, String profile, String personality) {
        PathPackResources pack = new PathPackResources(
                new PackLocationInfo("test", Component.literal("test"), PackSource.BUILT_IN, Optional.empty()), root);
        try (MultiPackResourceManager resources = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack))) {
            return AiProfiles.compose(resources, profile, TEMPLATES, personality);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String fixture(String name) {
        try (InputStream in = Objects.requireNonNull(
                AiDataLoadTest.class.getResourceAsStream("/fixtures/ai/" + name), "fixture " + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The root of the mod's resources on the class path: the folder holding {@code data/}. */
    private static Path resourceRoot() {
        var skirmish = AiDataLoadTest.class.getResource("/" + AI + "/skirmish.json");
        assertThat(skirmish)
                .as("the shipped skirmish profile on the class path")
                .isNotNull();
        try {
            Path p = Path.of(skirmish.toURI());
            for (int k = 0; k < 5; k++) { // ai, strategos, strategos, data, the root
                p = p.getParent();
            }
            return p;
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
}
