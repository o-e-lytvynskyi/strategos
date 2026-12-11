package dev.strategos.mod.server.content;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.victory.VictoryRules;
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

/** Checks {@code data/strategos/strategos/rules/victory.json} loading and validation (MATCH-10). */
class VictoryRuleFilesTest {
    @Test
    void shippedVictoryRulesMatchCoreDefaults() {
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
            VictoryRules rules = VictoryRuleFiles.read(manager, problems);
            assertThat(problems).isEmpty();
            assertThat(rules).isEqualTo(VictoryRules.DEFAULTS);
        }
    }

    @Test
    void readsCustomValuesAndFallsBackWithProblemOnInvalidJson(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("data/strategos/strategos/rules/victory.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"wonderHoldTicks\": 600, \"relicHoldTicks\": 800, \"relicCount\": 3}");
        try (var pack = new PathPackResources(
                        new PackLocationInfo(
                                "test",
                                net.minecraft.network.chat.Component.literal("test"),
                                PackSource.BUILT_IN,
                                Optional.empty()),
                        dir);
                var manager = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack))) {
            List<String> problems = new ArrayList<>();
            assertThat(VictoryRuleFiles.read(manager, problems)).isEqualTo(new VictoryRules(600, 800, 3));
            assertThat(problems).isEmpty();
        }

        Files.writeString(
                file,
                "{\"wonderHoldTicks\": 600, \"relicHoldTicks\": 800, \"relicCount\": 3, \"siteHoldTicks\": 900,"
                        + " \"siteCount\": 2, \"sites\": {\"radius\": 4, \"income\": 3}}");
        try (var pack = new PathPackResources(
                        new PackLocationInfo(
                                "test",
                                net.minecraft.network.chat.Component.literal("test"),
                                PackSource.BUILT_IN,
                                Optional.empty()),
                        dir);
                var manager = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack))) {
            List<String> problems = new ArrayList<>();
            VictoryRules read = VictoryRuleFiles.read(manager, problems);
            assertThat(problems).isEmpty();
            assertThat(read.siteHoldTicks()).isEqualTo(900);
            assertThat(read.siteCount()).isEqualTo(2);
            assertThat(read.sites().radius()).isEqualTo(4);
            assertThat(read.sites().income()).isEqualTo(3);
            assertThat(read.sites().maxPoints()).as("the rest default").isEqualTo(40);
        }

        Files.writeString(file, "{\"wonderHoldTicks\": 0, \"relicHoldTicks\": 800, \"relicCount\": 3}");
        try (var pack = new PathPackResources(
                        new PackLocationInfo(
                                "test",
                                net.minecraft.network.chat.Component.literal("test"),
                                PackSource.BUILT_IN,
                                Optional.empty()),
                        dir);
                var manager = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack))) {
            List<String> problems = new ArrayList<>();
            assertThat(VictoryRuleFiles.read(manager, problems)).isEqualTo(VictoryRules.DEFAULTS);
            assertThat(problems).hasSize(1);
        }
    }
}
