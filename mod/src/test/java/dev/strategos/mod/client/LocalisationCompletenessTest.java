package dev.strategos.mod.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import dev.strategos.core.client.look.PaletteMode;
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
                assertThat(seen.add(key))
                        .as("Duplicate translation key %s in en_us.json", key)
                        .isTrue();
                assertThat(reader.nextString())
                        .as("Blank translation value for %s", key)
                        .isNotBlank();
            }
            reader.endObject();
        }
        return JsonParser.parseString(raw).getAsJsonObject();
    }

    @Test
    void everyPaletteModeHasEnUsEntry() throws IOException {
        JsonObject lang = loadLang();
        for (PaletteMode mode : PaletteMode.values()) {
            assertThat(lang.has(mode.langKey()))
                    .as("Missing lang key %s", mode.langKey())
                    .isTrue();
        }
    }

    @Test
    void clientUiUsesNoHardcodedComponentLiteralsAndEveryCompleteKeyExists() throws IOException {
        JsonObject lang = loadLang();
        List<String> dirs = List.of("hud", "menu", "rts");
        for (String dir : dirs) {
            Path root = repoRoot().resolve("mod/src/main/java/dev/strategos/mod/client/" + dir);
            try (Stream<Path> files = Files.walk(root)) {
                List<Path> javaFiles =
                        files.filter(p -> p.toString().endsWith(".java")).sorted().toList();
                assertThat(javaFiles).isNotEmpty();
                for (Path file : javaFiles) {
                    String src = Files.readString(file);
                    String rel = repoRoot().relativize(file).toString().replace('\\', '/');
                    assertThat(LITERAL_PROSE.matcher(src).find())
                            .as("Unexpected Component.literal(...) in %s", rel)
                            .isFalse();
                    Matcher m = LANG_KEY.matcher(src);
                    while (m.find()) {
                        String key = m.group(1);
                        if (!key.endsWith(".")) {
                            assertThat(lang.has(key))
                                    .as("Missing en_us.json key %s referenced in %s", key, rel)
                                    .isTrue();
                        }
                    }
                }
            }
        }
        for (Map.Entry<String, JsonElement> entry : lang.entrySet()) {
            assertThat(entry.getValue().isJsonPrimitive()).isTrue();
        }
    }
}
