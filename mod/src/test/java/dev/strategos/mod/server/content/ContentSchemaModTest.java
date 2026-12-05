package dev.strategos.mod.server.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.RawCiv;
import dev.strategos.core.content.RawTech;
import dev.strategos.core.content.RawTemplate;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.TechIdTable;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateIdTable;
import dev.strategos.core.content.TemplateProblem;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * L2 tests for {@link dev.strategos.core.content.ContentSchema} through real {@link TemplateFiles} and
 * {@link Scenarios} pack loading (DATA-05.2).
 */
class ContentSchemaModTest {
    private static final RegistryAccess REGISTRIES =
            RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);

    @Test
    void packLoadsMigratedLegacyAndCurrentSchemaFilesWithWarnings(@TempDir Path pack) throws IOException {
        write(pack, "data/pack/strategos/templates/template/base.json", """
                {
                  "schemaVersion": 1,
                  "abstract": true,
                  "UnitMotion": { "walkSpeed": 0.25 },
                  "Body": { "entityType": "strategos:unit_humanoid", "width": 0.6, "height": 1.8 }
                }
                """);
        write(pack, "data/pack/strategos/templates/unit/militia.json", """
                {
                  "extends": "pack:template/base",
                  "Identity": { "name": "pack.unit.militia" }
                }
                """);
        write(pack, "data/pack/strategos/techs/drills.json", """
                {
                  "name": "pack.tech.drills",
                  "icon": "minecraft:stick",
                  "researchTime": 20
                }
                """);
        write(pack, "data/pack/strategos/civs/league.json", """
                {
                  "name": "pack.civ.league",
                  "roles": { "centre": "pack:unit/militia" },
                  "aiProfile": "skirmish"
                }
                """);

        List<TemplateProblem> problems = new ArrayList<>();
        TemplateCompiler.Result compiled = loadPack(pack, problems);

        assertThat(compiled.ok()).isTrue();
        assertThat(compiled.set().byId(new TemplateId("pack:unit/militia"))).isNotNull();
        assertThat(compiled.set().tech(new TechId("pack:drills"))).isNotNull();
        assertThat(compiled.set().civ(new CivId("pack:league"))).isNotNull();
        assertThat(problems)
                .allMatch(p -> p.severity() == TemplateProblem.Severity.WARNING)
                .extracting(TemplateProblem::file, TemplateProblem::pointer)
                .containsExactlyInAnyOrder(
                        Tuple.tuple("data/pack/strategos/templates/unit/militia.json", "/extends"),
                        Tuple.tuple("data/pack/strategos/techs/drills.json", "/researchTime"),
                        Tuple.tuple("data/pack/strategos/civs/league.json", "/aiProfile"));
    }

    @Test
    void packRefusesUnsupportedFutureSchemaVersion(@TempDir Path pack) throws IOException {
        write(pack, "data/pack/strategos/templates/unit/future.json", """
                {
                  "schemaVersion": 99,
                  "Identity": { "name": "pack.unit.future" },
                  "UnitMotion": { "walkSpeed": 0.25 },
                  "Body": { "entityType": "strategos:unit_humanoid", "width": 0.6, "height": 1.8 }
                }
                """);

        List<TemplateProblem> problems = new ArrayList<>();
        TemplateCompiler.Result compiled = loadPack(pack, problems);

        assertThat(compiled.ok()).isFalse();
        assertThat(problems)
                .extracting(TemplateProblem::file, TemplateProblem::pointer, TemplateProblem::severity)
                .containsExactly(Tuple.tuple(
                        "data/pack/strategos/templates/unit/future.json",
                        "/schemaVersion",
                        TemplateProblem.Severity.ERROR));
    }

    @Test
    void scenariosParseMigratesLegacyVictoryRuleAndRejectsFutureSchemaVersion() {
        Scenario migrated = Scenarios.parse(JsonParser.parseString("""
                        {
                          "map": "strategos:proving_ground",
                          "victoryRule": "conquest",
                          "slots": [
                            { "player": "human", "entities": [{ "template": "strategos:unit/infantry" }] }
                          ]
                        }
                        """), "test_scenario.json", "scenario pack:test");

        assertThat(migrated.victory()).isEqualTo("conquest");

        assertThatThrownBy(() -> Scenarios.parse(
                        JsonParser.parseString(
                                "{\"schemaVersion\":99,\"map\":\"strategos:proving_ground\",\"slots\":[]}"),
                        "future_scenario.json",
                        "scenario pack:future"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("/schemaVersion");
    }

    private static TemplateCompiler.Result loadPack(Path root, List<TemplateProblem> problems) {
        PathPackResources pack = new PathPackResources(
                new PackLocationInfo("pack", Component.literal("pack"), PackSource.BUILT_IN, Optional.empty()), root);
        try (MultiPackResourceManager resources = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack))) {
            TemplateFiles.Read read = TemplateFiles.read(resources);
            problems.addAll(read.problems());
            List<RawTemplate> raws = TemplateFiles.raws(read, JsonOps.INSTANCE, problems);
            List<RawTech> techs = TemplateFiles.rawTechs(read, JsonOps.INSTANCE, problems);
            List<RawCiv> civs = TemplateFiles.rawCivs(read, JsonOps.INSTANCE, problems);
            var blueprints = TemplateFiles.blueprints(read, problems);
            TemplateCompiler.Result result =
                    TemplateCompiler.compile(raws, techs, civs, TemplateIdTable.EMPTY, TechIdTable.EMPTY, blueprints);
            problems.addAll(result.problems());
            problems.addAll(TemplateLint.check(result.set(), REGISTRIES, t -> t.id().value(), t -> t.id().value()));
            return result;
        }
    }

    private static void write(Path root, String rel, String content) throws IOException {
        Path path = root.resolve(rel);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }
}
