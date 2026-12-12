package dev.strategos.mod.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import dev.strategos.core.client.hud.ClientFactionView;
import dev.strategos.core.client.hud.TechTreeModel;
import dev.strategos.core.client.look.PaletteMode;
import dev.strategos.core.content.TemplateSet;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/** UI-19: verifies en_us.json completeness, no duplicate keys, and zero literal Component prose in mod client UI. */
class LocalisationCompletenessTest {
    private static final Pattern LANG_KEY = Pattern.compile("\"((?:strategos|key\\.strategos)\\.[a-z0-9_.]+)\"");
    private static final Pattern LITERAL_PROSE = Pattern.compile("Component\\.literal\\s*\\(\\s*\"[^\"]*\"");

    private static Path repoRoot() {
        return Path.of(System.getProperty("strategos.repoRoot"));
    }

    private static JsonObject loadLang() throws IOException {
        Path path = repoRoot().resolve("mod/src/main/resources/assets/strategos/lang/en_us.json");
        String raw = Files.readString(path);
        Set<String> seen = new HashSet<>();
        try (JsonReader reader = new JsonReader(new StringReader(raw))) {
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                if (!seen.add(key)) {
                    Assertions.fail("Duplicate translation key " + key + " in en_us.json");
                }
                assertThat(reader.nextString()).isNotBlank();
            }
            reader.endObject();
        }
        return JsonParser.parseString(raw).getAsJsonObject();
    }

    private static List<Path> javaFiles(Path root) throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(p -> p.toString().endsWith(".java")).sorted().toList();
        }
    }

    @Test
    void everyPaletteModeHasEnUsEntry() throws IOException {
        JsonObject lang = loadLang();
        for (PaletteMode mode : PaletteMode.values()) {
            if (!lang.has(mode.langKey())) {
                Assertions.fail("Missing lang key " + mode.langKey());
            }
        }
    }

    @Test
    void sampleCampaignAndItsObjectiveTitlesAreLocalised() throws IOException {
        JsonObject lang = loadLang();
        Path data = repoRoot().resolve("mod/src/main/resources/data/strategos/strategos");
        JsonObject campaign = JsonParser.parseString(
                        Files.readString(data.resolve("campaigns/sample_campaign_01.json")))
                .getAsJsonObject();
        JsonObject scenario = JsonParser.parseString(
                        Files.readString(data.resolve("scenarios/sample_campaign_01.json")))
                .getAsJsonObject();
        assertThat(lang.has(campaign.get("titleKey").getAsString())).isTrue();
        assertThat(lang.has(campaign.get("descriptionKey").getAsString())).isTrue();
        for (JsonElement chapter : campaign.getAsJsonArray("chapters")) {
            assertThat(lang.has(chapter.getAsJsonObject().get("titleKey").getAsString()))
                    .isTrue();
        }
        for (JsonElement objective : scenario.getAsJsonArray("objectives")) {
            assertThat(lang.has(objective.getAsJsonObject().get("titleKey").getAsString()))
                    .isTrue();
        }
    }

    @Test
    void technologyTreeLocalisesBuiltInBranchesAndFilteredEffects() throws IOException {
        JsonObject lang = loadLang();
        TemplateSet templates = TemplateSet.builtin();
        var tree =
                TechTreeModel.of(templates, new ClientFactionView(templates, null, List.of(), null), null, List.of());
        for (var branch : tree.rows()) {
            assertThat(lang.has(branch.nameKey())).as(branch.nameKey()).isTrue();
        }
        assertThat(lang.get("strategos.tech.effect.filtered").getAsString()).contains("%4$s");
        String screen = Files.readString(
                repoRoot().resolve("mod/src/main/java/dev/strategos/mod/client/hud/TechTreeScreen.java"));
        String card = Files.readString(
                repoRoot().resolve("core/src/main/java/dev/strategos/core/client/hud/CommandCard.java"));
        assertThat(screen).doesNotContain("Component.literal(", "label(line.line())", "\" for \"");
        assertThat(card).doesNotContain("\" for \"");
    }

    @Test
    void clientUiUsesNoHardcodedComponentLiteralsAndEveryCompleteKeyExists() throws IOException {
        JsonObject lang = loadLang();
        for (String dir : List.of("hud", "menu", "rts")) {
            Path root = repoRoot().resolve("mod/src/main/java/dev/strategos/mod/client/" + dir);
            List<Path> files = javaFiles(root);
            assertThat(files).isNotEmpty();
            for (Path file : files) {
                String src = Files.readString(file);
                String rel = repoRoot().relativize(file).toString().replace('\\', '/');
                if (LITERAL_PROSE.matcher(src).find()) {
                    Assertions.fail("Unexpected Component.literal(...) in " + rel);
                }
                Matcher m = LANG_KEY.matcher(src);
                while (m.find()) {
                    String key = m.group(1);
                    if (!key.endsWith(".") && !lang.has(key)) {
                        Assertions.fail("Missing en_us.json key " + key + " referenced in " + rel);
                    }
                }
            }
        }
        for (Map.Entry<String, JsonElement> entry : lang.entrySet()) {
            assertThat(entry.getValue().isJsonPrimitive()).isTrue();
        }
    }
}
