package dev.strategos.mod.server.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.RawCiv;
import dev.strategos.core.content.RawTech;
import dev.strategos.core.content.RawTemplate;
import dev.strategos.core.content.TechIdTable;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateIdTable;
import dev.strategos.core.content.TemplateProblem;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.shared.TemplateId;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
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
 * DATA-05.1 / .2 (L2): an external data pack adds a playable unit with a custom namespace skin on top of the bundled
 * templates, while invalid skins and unknown {@code strategos:} skins remain rejected.
 */
class ExternalDataPackTest {
    private static final RegistryAccess REGISTRIES =
            RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);

    @Test
    void externalDataPackAddsCustomUnitWithCustomNamespaceSkin(@TempDir Path externalRoot) throws IOException {
        write(
                externalRoot,
                "data/example_pack/strategos/templates/unit/vanguard.json",
                """
                {
                  "schemaVersion": 1,
                  "parent": "strategos:template/unit_infantry",
                  "Identity": { "name": "example_pack.unit.vanguard", "classes": "+Vanguard" },
                  "UnitMotion": { "walkSpeed": 0.25 },
                  "Health": { "max": 120 },
                  "Body": { "skin": "example_pack:units/vanguard" }
                }
                """);

        List<TemplateProblem> problems = new ArrayList<>();
        TemplateCompiler.Result compiled = loadWithBundled(externalRoot, problems);

        assertThat(problems).isEmpty();
        assertThat(compiled.ok()).isTrue();
        UnitTemplate vanguard = compiled.set().byId(new TemplateId("example_pack:unit/vanguard"));
        assertThat(vanguard).isNotNull();
        UnitTemplate resolved = Objects.requireNonNull(vanguard);
        assertThat(resolved.walkSpeed()).isEqualTo(0.25);
        assertThat(resolved.skin()).isEqualTo("example_pack:units/vanguard");
        assertThat(resolved.classes()).contains("Infantry", "Organic", "Unit", "Vanguard");
    }

    @Test
    void unknownShippedAndMalformedExternalSkinsAreRejected(@TempDir Path externalRoot) throws IOException {
        write(
                externalRoot,
                "data/example_pack/strategos/templates/unit/bad_shipped.json",
                """
                {
                  "schemaVersion": 1,
                  "parent": "strategos:template/unit_infantry",
                  "Identity": { "name": "example_pack.unit.bad_shipped" },
                  "Body": { "skin": "strategos:units/none" }
                }
                """);
        write(
                externalRoot,
                "data/example_pack/strategos/templates/unit/bad_external.json",
                """
                {
                  "schemaVersion": 1,
                  "parent": "strategos:template/unit_infantry",
                  "Identity": { "name": "example_pack.unit.bad_external" },
                  "Body": { "skin": "Bad Skin!" }
                }
                """);

        List<TemplateProblem> problems = new ArrayList<>();
        loadWithBundled(externalRoot, problems);

        assertThat(problems)
                .extracting(TemplateProblem::file, TemplateProblem::pointer)
                .containsExactlyInAnyOrder(
                        Tuple.tuple("data/example_pack/strategos/templates/unit/bad_shipped.json", "/Body/skin"),
                        Tuple.tuple("data/example_pack/strategos/templates/unit/bad_external.json", "/Body/skin"));
        assertThat(problems).allSatisfy(p -> assertThat(p.message()).startsWith("unknown skin"));
    }

    private static TemplateCompiler.Result loadWithBundled(Path externalRoot, List<TemplateProblem> problems) {
        PathPackResources bundledPack = new PathPackResources(
                new PackLocationInfo(
                        "strategos", Component.literal("strategos"), PackSource.BUILT_IN, Optional.empty()),
                bundledResourceRoot());
        PathPackResources externalPack = new PathPackResources(
                new PackLocationInfo(
                        "example_pack", Component.literal("example_pack"), PackSource.BUILT_IN, Optional.empty()),
                externalRoot);
        try (MultiPackResourceManager resources =
                new MultiPackResourceManager(PackType.SERVER_DATA, List.of(bundledPack, externalPack))) {
            TemplateFiles.Read read = TemplateFiles.read(resources);
            problems.addAll(read.problems());
            List<RawTemplate> raws = TemplateFiles.raws(read, JsonOps.INSTANCE, problems);
            List<RawTech> techs = TemplateFiles.rawTechs(read, JsonOps.INSTANCE, problems);
            List<RawCiv> civs = TemplateFiles.rawCivs(read, JsonOps.INSTANCE, problems);
            var blueprints = TemplateFiles.blueprints(read, problems);
            TemplateCompiler.Result result = TemplateCompiler.compile(
                    raws, techs, civs, TemplateIdTable.EMPTY, TechIdTable.EMPTY, blueprints);
            problems.addAll(result.problems());
            problems.addAll(TemplateLint.check(
                    result.set(),
                    REGISTRIES,
                    t -> fileOf(raws, t),
                    t -> techFileOf(techs, t)));
            return result;
        }
    }

    private static String fileOf(List<RawTemplate> raws, UnitTemplate template) {
        return raws.stream()
                .filter(raw -> raw.id().equals(template.id()))
                .map(RawTemplate::file)
                .findFirst()
                .orElse(template.id().value());
    }

    private static String techFileOf(List<RawTech> techs, dev.strategos.core.content.TechDef tech) {
        return techs.stream()
                .filter(raw -> raw.id().equals(tech.id()))
                .map(RawTech::file)
                .findFirst()
                .orElse(tech.id().value());
    }

    private static Path bundledResourceRoot() {
        URL walker =
                ExternalDataPackTest.class.getResource("/data/strategos/strategos/templates/unit/debug_walker.json");
        assertThat(walker).isNotNull();
        try {
            return Path.of(Objects.requireNonNull(walker).toURI())
                    .getParent()
                    .getParent()
                    .getParent()
                    .getParent()
                    .getParent()
                    .getParent();
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void write(Path root, String rel, String content) throws IOException {
        Path path = root.resolve(rel);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }
}
