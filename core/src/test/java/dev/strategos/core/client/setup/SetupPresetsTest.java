package dev.strategos.core.client.setup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonParser;
import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.FullSetup.AiChoice;
import dev.strategos.core.protocol.FullSetup.MapKind;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.protocol.SkirmishSetup.Level;
import dev.strategos.core.protocol.SkirmishSetup.StartResources;
import dev.strategos.core.protocol.SkirmishSetup.Visibility;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.MapGeneratorVersion;
import dev.strategos.core.shared.Victory;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SetupPresetsTest {
    private static final UUID FIRST = new UUID(0, 1);
    private static final UUID SECOND = new UUID(0, 2);
    private static final FullSetup SETUP = new FullSetup(
            new SkirmishSetup(
                    "test:map",
                    Level.HARD,
                    StartResources.HIGH,
                    175,
                    Visibility.EXPLORED,
                    List.of(CivId.DEFAULT, new CivId("test:one"), new CivId("test:two"), new CivId("test:three")),
                    true),
            MapKind.HIGHLANDS,
            384,
            Long.MIN_VALUE,
            4,
            Victory.CIVIC_CENTRE,
            List.of(0, 0, 1, 1),
            List.of(
                    new AiChoice(Level.NORMAL, Optional.of("economic")),
                    new AiChoice(Level.HARD, Optional.empty()),
                    new AiChoice(Level.EASY, Optional.of("balanced"))));

    @Test
    void roundTripsEveryFieldWithNamedPresetsIsolatedByProfile(@TempDir Path root) throws IOException {
        assertThat(SetupPresets.load(root, FIRST)).isEmpty();
        SetupPresets.save(root, FIRST, "highlands", SETUP);
        assertThat(SetupPresets.load(root, SECOND)).isEmpty();
        SetupPresets.save(root, SECOND, "highlands", FullSetup.DEFAULTS);
        SetupPresets.save(root, FIRST, "basic", FullSetup.DEFAULTS);
        assertThat(SetupPresets.load(root, FIRST)).isEqualTo(Map.of("highlands", SETUP, "basic", FullSetup.DEFAULTS));
        assertThat(SetupPresets.load(root, SECOND)).containsExactlyEntriesOf(Map.of("highlands", FullSetup.DEFAULTS));
        assertThat(Files.readString(path(root, FIRST)))
                .contains(
                        "\"version\": 1",
                        "\"mapKind\": \"highlands\"",
                        "\"generatorVersion\": " + MapGeneratorVersion.CURRENT,
                        "\"seed\": \"-9223372036854775808\"",
                        "civic_centre");
    }

    @Test
    void everyLevelAndPersonalitySurvivesSaveAndLoad(@TempDir Path root) throws IOException {
        FullSetup defaults = FullSetup.DEFAULTS;
        List<String> personalities = List.of("", "balanced", "aggressive", "defensive", "economic");
        for (Level level : Level.values()) {
            for (String personality : personalities) {
                String name = level.id() + "/" + personality;
                var choice = new AiChoice(level, Optional.of(personality).filter(id -> !id.isEmpty()));
                var setup = new FullSetup(
                        defaults.base(),
                        defaults.mapKind(),
                        defaults.size(),
                        defaults.seed(),
                        defaults.players(),
                        defaults.victory(),
                        defaults.teams(),
                        List.of(choice));
                SetupPresets.save(root, FIRST, name, setup);
                assertThat(SetupPresets.load(root, FIRST)).containsEntry(name, setup);
            }
        }
        assertThat(SetupPresets.load(root, FIRST)).hasSize(25);
    }

    @Test
    void namesAreJsonKeysAndReplacementLeavesOnlyTheProfileFile(@TempDir Path directory) throws IOException {
        Path root = directory.resolve("presets");
        String name = "../outside\\blue \"tree\"";
        SetupPresets.save(root, FIRST, name, SETUP);
        SetupPresets.save(root, FIRST, name, FullSetup.DEFAULTS);
        assertThat(SetupPresets.load(root, FIRST)).containsExactlyEntriesOf(Map.of(name, FullSetup.DEFAULTS));
        try (var files = Files.walk(directory)) {
            assertThat(files).containsExactlyInAnyOrder(directory, root, path(root, FIRST));
        }
    }

    @Test
    void countAndUtf8NameLimitsKeepExistingFileIntact(@TempDir Path root) throws IOException {
        SetupPresets.save(root, FIRST, "é".repeat(32), SETUP);
        for (int i = 1; i < 32; i++) {
            SetupPresets.save(root, FIRST, "preset " + i, SETUP);
        }
        assertThat(SetupPresets.load(root, FIRST)).hasSize(32);
        byte[] before = Files.readAllBytes(path(root, FIRST));
        assertThatThrownBy(() -> SetupPresets.save(root, FIRST, "", SETUP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SetupPresets.save(root, FIRST, "é".repeat(33), SETUP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SetupPresets.save(root, FIRST, "extra", SETUP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(Files.readAllBytes(path(root, FIRST))).isEqualTo(before);
        SetupPresets.save(root, FIRST, "preset 31", FullSetup.DEFAULTS);
        assertThat(SetupPresets.load(root, FIRST)).hasSize(32).containsEntry("preset 31", FullSetup.DEFAULTS);
    }

    @Test
    void loadsAnAuthoredPresetWithAGeneratorVersionFromAnOlderRelease(@TempDir Path root) throws IOException {
        FullSetup authored = FullSetup.DEFAULTS;
        SetupPresets.save(root, FIRST, "authored", authored);
        Path file = path(root, FIRST);
        String previous = Files.readString(file)
                .replace("\"generatorVersion\": " + authored.generatorVersion(), "\"generatorVersion\": 0");
        Files.writeString(file, previous);
        FullSetup expected = new FullSetup(
                authored.base(),
                authored.mapKind(),
                authored.size(),
                authored.seed(),
                0,
                authored.players(),
                authored.victory(),
                authored.teams(),
                authored.ai());
        assertThat(SetupPresets.load(root, FIRST)).containsExactlyEntriesOf(Map.of("authored", expected));
    }

    @Test
    void skipsBothOlderAndNewerGeneratedPresetsAndKeepsTheCurrentOneOnSave(@TempDir Path root) throws IOException {
        SetupPresets.save(root, FIRST, "current", SETUP);
        Path file = path(root, FIRST);
        var json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        var entries = json.getAsJsonObject("presets");
        var older = entries.getAsJsonObject("current").deepCopy();
        older.addProperty("generatorVersion", MapGeneratorVersion.CURRENT - 1);
        entries.add("older", older);
        var newer = entries.getAsJsonObject("current").deepCopy();
        newer.addProperty("generatorVersion", MapGeneratorVersion.CURRENT + 1);
        entries.add("newer", newer);
        Files.writeString(file, json.toString());

        assertThat(SetupPresets.load(root, FIRST)).containsExactlyEntriesOf(Map.of("current", SETUP));
        var loaded = SetupPresets.loadWithReport(root, FIRST);
        assertThat(loaded.presets()).containsExactlyEntriesOf(Map.of("current", SETUP));
        assertThat(loaded.skipped()).containsExactlyInAnyOrder("older", "newer");

        SetupPresets.save(root, FIRST, "added", FullSetup.DEFAULTS);
        var saved = SetupPresets.loadWithReport(root, FIRST);
        assertThat(saved.presets())
                .containsExactlyInAnyOrderEntriesOf(Map.of("current", SETUP, "added", FullSetup.DEFAULTS));
        assertThat(saved.skipped()).isEmpty();
    }

    @Test
    void skipsHandEditedInvalidEntriesAndKeepsValidEntriesOnSave(@TempDir Path root) throws IOException {
        SetupPresets.save(root, FIRST, "valid", SETUP);
        SetupPresets.save(root, FIRST, "edited", SETUP);
        Path file = path(root, FIRST);
        String original = Files.readString(file);
        String generatorVersion = "\"generatorVersion\": " + MapGeneratorVersion.CURRENT;
        for (String invalid : List.of(
                original.replace("\"personality\": \"economic\"", "\"personality\": \"obsolete\""),
                original.replace("\"size\": 384", "\"size\": 385"),
                original.replace(generatorVersion + ",", ""),
                original.replace("\"populationCap\": 175", "\"populationCap\": 1"),
                original.replace("\"populationCap\": 175", "\"populationCap\": 1.5"),
                original.replace("\"economic\"", "\"invalid\""))) {
            var edited = JsonParser.parseString(invalid)
                    .getAsJsonObject()
                    .getAsJsonObject("presets")
                    .get("edited");
            var json = JsonParser.parseString(original).getAsJsonObject();
            var entries = json.getAsJsonObject("presets");
            entries.add("edited", edited);
            entries.addProperty("non-object", true);
            Files.writeString(file, json.toString());

            assertThat(SetupPresets.load(root, FIRST)).containsExactlyEntriesOf(Map.of("valid", SETUP));
            assertThat(SetupPresets.loadWithReport(root, FIRST).skipped())
                    .containsExactlyInAnyOrder("edited", "non-object");
            SetupPresets.save(root, FIRST, "edited", FullSetup.DEFAULTS);
            assertThat(SetupPresets.load(root, FIRST))
                    .containsExactlyInAnyOrderEntriesOf(Map.of("valid", SETUP, "edited", FullSetup.DEFAULTS));
        }
    }

    @Test
    void unavailableAtomicReplacementKeepsTheOldFileAndCleansTheTemporaryFile(@TempDir Path root) throws IOException {
        SetupPresets.save(root, FIRST, "initial", SETUP);
        Path file = path(root, FIRST);
        byte[] original = Files.readAllBytes(file);
        assertThatThrownBy(() -> SetupPresets.save(root, FIRST, "replacement", FullSetup.DEFAULTS, (source, target) -> {
                    assertThat(source).exists();
                    assertThat(target).isEqualTo(file);
                    throw new AtomicMoveNotSupportedException(source.toString(), target.toString(), "test filesystem");
                }))
                .isInstanceOf(AtomicMoveNotSupportedException.class);
        assertThat(Files.readAllBytes(file)).isEqualTo(original);
        assertThat(SetupPresets.load(root, FIRST)).containsExactlyEntriesOf(Map.of("initial", SETUP));
        try (var files = Files.list(root)) {
            assertThat(files).containsExactly(file);
        }
    }

    @Test
    void malformedOrOversizedFilesAreRejectedOnLoadAndNeverReplaced(@TempDir Path root) throws IOException {
        Path path = path(root, FIRST);
        SetupPresets.save(root, FIRST, "initial", SETUP);
        String valid = Files.readString(path);
        for (String invalid : List.of(
                valid.substring(0, valid.length() - 3),
                valid.replace("\"version\": 1", "\"version\": 2"),
                valid.replace("\"version\": 1", "\"version\": \"1\""),
                valid.replace("\"version\": 1", "\"version\": 2, \"version\": 1"),
                valid.replace("\"version\": 1", "\"version\": /* comment */ 1"),
                valid + "{}",
                " ".repeat((1 << 20) + 1))) {
            Files.writeString(path, invalid);
            assertThatThrownBy(() -> SetupPresets.load(root, FIRST)).isInstanceOf(IOException.class);
            assertThatThrownBy(() -> SetupPresets.save(root, FIRST, "replacement", FullSetup.DEFAULTS))
                    .isInstanceOf(IOException.class);
            assertThat(Files.readString(path)).isEqualTo(invalid);
        }
    }

    @Test
    void combinedVictoryFlagsRoundTripThroughPresets(@TempDir Path root) throws IOException {
        FullSetup combined = new FullSetup(
                SETUP.base(),
                SETUP.mapKind(),
                SETUP.size(),
                SETUP.seed(),
                SETUP.players(),
                Victory.of(Victory.Flag.CONQUEST, Victory.Flag.WONDER, Victory.Flag.REGICIDE),
                SETUP.teams(),
                SETUP.ai());
        SetupPresets.save(root, FIRST, "combined", combined);
        assertThat(Files.readString(path(root, FIRST))).contains("conquest+wonder+regicide");
        assertThat(SetupPresets.load(root, FIRST)).containsEntry("combined", combined);
    }

    private static Path path(Path root, UUID profile) {
        return root.resolve(profile + ".json");
    }
}
