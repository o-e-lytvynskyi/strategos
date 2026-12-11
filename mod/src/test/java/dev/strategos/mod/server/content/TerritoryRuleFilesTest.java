package dev.strategos.mod.server.content;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.territory.TerritoryRules;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Checks {@code data/strategos/strategos/rules/territory.json} loading and validation (TERR-04). */
class TerritoryRuleFilesTest {
    @Test
    void shippedTerritoryRulesMatchCoreDefaults() {
        Path data = Path.of(System.getProperty("strategos.repoRoot", ".")).resolve("mod/src/main/resources");
        try (var pack = new PathPackResources(
                        new PackLocationInfo(
                                "strategos",
                                net.minecraft.network.chat.Component.literal("test"),
                                PackSource.BUILT_IN,
                                Optional.empty()),
                        data);
                var manager = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack))) {
            List<String> problems = new ArrayList<>();
            TerritoryRules rules = TerritoryRuleFiles.read(manager, problems);
            assertThat(problems).isEmpty();
            assertThat(rules).isEqualTo(TerritoryRules.DEFAULTS);
        }
    }

    @Test
    void readsCustomValuesAndFallsBackWithProblemOnInvalidJson(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("data/strategos/strategos/rules/territory.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"decayRate\": 20, \"garrisonSlow\": 250, \"maxSlow\": 950}");
        try (var pack = new PathPackResources(
                        new PackLocationInfo(
                                "test",
                                net.minecraft.network.chat.Component.literal("test"),
                                PackSource.BUILT_IN,
                                Optional.empty()),
                        dir);
                var manager = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack))) {
            List<String> problems = new ArrayList<>();
            assertThat(TerritoryRuleFiles.read(manager, problems)).isEqualTo(new TerritoryRules(20, 250, 950));
            assertThat(problems).isEmpty();
        }

        Files.writeString(file, "{\"decayRate\": 20, \"garrisonSlow\": 250}");
        try (var pack = new PathPackResources(
                        new PackLocationInfo(
                                "test",
                                net.minecraft.network.chat.Component.literal("test"),
                                PackSource.BUILT_IN,
                                Optional.empty()),
                        dir);
                var manager = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack))) {
            List<String> problems = new ArrayList<>();
            assertThat(TerritoryRuleFiles.read(manager, problems))
                    .as("a missing field takes its default")
                    .isEqualTo(new TerritoryRules(20, 250, TerritoryRules.DEFAULT_MAX_SLOW));
            assertThat(problems).isEmpty();
        }

        Files.writeString(file, "{\"decayRate\": -1}");
        try (var pack = new PathPackResources(
                        new PackLocationInfo(
                                "test",
                                net.minecraft.network.chat.Component.literal("test"),
                                PackSource.BUILT_IN,
                                Optional.empty()),
                        dir);
                var manager = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack))) {
            List<String> problems = new ArrayList<>();
            assertThat(TerritoryRuleFiles.read(manager, problems)).isEqualTo(TerritoryRules.DEFAULTS);
            assertThat(problems).hasSize(1);
        }
    }

    @Test
    void aMissingFileIsTheDefaultsQuietly(@TempDir Path dir) {
        try (var pack = new PathPackResources(
                        new PackLocationInfo(
                                "test",
                                net.minecraft.network.chat.Component.literal("test"),
                                PackSource.BUILT_IN,
                                Optional.empty()),
                        dir);
                var manager = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack))) {
            List<String> problems = new ArrayList<>();
            assertThat(TerritoryRuleFiles.read(manager, problems)).isEqualTo(TerritoryRules.DEFAULTS);
            assertThat(problems).isEmpty();
        }
    }
}
