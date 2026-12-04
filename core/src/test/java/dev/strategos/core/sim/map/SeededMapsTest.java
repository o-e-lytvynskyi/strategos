package dev.strategos.core.sim.map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.MapObject;
import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.map.MapGenerationRequest.Script;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.Material;
import dev.strategos.core.sim.nav.MaterialKind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

final class SeededMapsTest {
    private static final TemplateSet TEMPLATES = TemplateSet.builtin();
    private static final Map<String, Material> YIELDS = Map.of(
            "minecraft:stone", new Material(MaterialKind.STONE, "stone", "rock", 5_000),
            "minecraft:oak_log", new Material(MaterialKind.LOG, "wood", "tree", 20_000),
            "minecraft:sweet_berry_bush", new Material(MaterialKind.FORAGE, "food", "fruit", 60_000));
    private static final Map<String, Short> CLASSES = Map.of(
            "minecraft:air", BlockClass.AIR,
            "minecraft:stone", BlockClass.SOLID,
            "minecraft:dirt", BlockClass.SOLID,
            "minecraft:grass_block", BlockClass.SOLID,
            "minecraft:oak_log", BlockClass.SOLID,
            "minecraft:oak_leaves", BlockClass.of(16, BlockClass.LEAVES),
            "minecraft:sweet_berry_bush", BlockClass.of(0, BlockClass.PASSABLE | BlockClass.HAZARD));

    @Test
    void equalRequestsProduceTheSameMapAndDifferentSeedsChangeTerrain() {
        GeneratedMap first = generate(256, -21, 4);
        GeneratedMap repeated = generate(256, -21, 4);
        GeneratedMap different = generate(256, 21, 4);
        assertThat(first.packageHash()).matches("[0-9a-f]{64}").isEqualTo(repeated.packageHash());
        assertThat(first.manifest()).isEqualTo(repeated.manifest());
        assertThat(first.manifest().terrainHash())
                .isNotEqualTo(different.manifest().terrainHash());
        assertThat(first.manifest().generation().orElseThrow().seed()).isEqualTo(-21);
        assertThat(first.manifest().population().nodes()).hasSize(8);
        assertThat(first.manifest().terrainJobs()).isNotEmpty();
        assertThatThrownBy(() -> first.indexAt(0, first.manifest().height(), 0))
                .isInstanceOf(IndexOutOfBoundsException.class);

        HeightField field = first.heightField();
        for (int z = 0; z < field.depth(); z++) {
            for (int x = 0; x < field.width(); x++) {
                int top = field.groundTop(x, z);
                assertThat(top).isEqualTo(field.groundTop(field.width() - 1 - z, x));
                if (x > 0 && z > 0) {
                    assertThat(Math.abs(top - field.groundTop(x - 1, z - 1))).isLessThanOrEqualTo(1);
                }
            }
        }
    }

    @Test
    void aHundredSeedsPassProductionValidation() {
        for (long seed = 0; seed < 100; seed++) {
            GeneratedMap map = generate(256, seed, seed % 2 == 0 ? 2 : 4);
            assertThat(map.manifest().population().nodes())
                    .hasSize(map.manifest().startSlots().size() * 2);
        }
    }

    @Test
    void largerSupportedSizesPassProductionValidation() {
        assertThat(generate(384, Long.MIN_VALUE, 2).heightField().width()).isEqualTo(384);
        assertThat(generate(512, Long.MAX_VALUE, 4).heightField().width()).isEqualTo(512);
    }

    @Test
    void invalidResourceDataFailsWithTheSeed() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> SeededMaps.generate(
                        new MapGenerationRequest(Script.MAINLAND, 256, 58, 2),
                        TEMPLATES,
                        Map.of(),
                        CLASSES,
                        EconomyRules.DEFAULTS))
                .withMessageContaining("58")
                .withMessageContaining("minecraft:oak_log");
    }

    @Test
    void navigationOverridesAreUsedAndMissingClassesAreRejected() {
        MapGenerationRequest request = new MapGenerationRequest(Script.MAINLAND, 256, 59, 2);
        Map<String, Short> missingGrass = new HashMap<>(CLASSES);
        missingGrass.remove("minecraft:grass_block");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> SeededMaps.generate(request, TEMPLATES, YIELDS, missingGrass, EconomyRules.DEFAULTS))
                .withMessageContaining("59")
                .withMessageContaining("minecraft:grass_block");

        Map<String, Short> hazardousGrass = new HashMap<>(CLASSES);
        hazardousGrass.put("minecraft:grass_block", BlockClass.of(16, BlockClass.STANDABLE | BlockClass.HAZARD));
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () -> SeededMaps.generate(request, TEMPLATES, YIELDS, hazardousGrass, EconomyRules.DEFAULTS))
                .withMessageContaining("59")
                .withMessageContaining("stands on no surface");
    }

    @Test
    void aDepositFloatingAboveTheGroundCannotPassValidation() {
        MapObject floating = new MapObject(new TemplateId("strategos:building/quarry"), 8, 9, 8);
        MapManifest manifest = new MapManifest(
                "strategos:test",
                16,
                16,
                48,
                16,
                "minecraft:stone",
                16,
                List.of("minecraft:air", "minecraft:stone"),
                List.of(),
                Map.of(),
                1,
                "0".repeat(64),
                List.of(),
                List.of(),
                new MapPopulation(List.of(floating), List.of()),
                Optional.empty());
        byte[] voxels = new byte[16 * 16 * 16];
        voxels[0] = 1;
        GeneratedMap map = new GeneratedMap(manifest, new HeightField(16, 16, 16, new int[16 * 16]), voxels);
        voxels[0] = 0;
        assertThat(map.indexAt(0, 0, 0)).isEqualTo(1);
        assertThat(GeneratedMapChecker.check(map, TEMPLATES, YIELDS, CLASSES, EconomyRules.DEFAULTS)
                        .problems())
                .singleElement()
                .asString()
                .contains("invalid deposit footprint");
    }

    @Test
    void riverRejectsIncompleteNavigationPalette() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> SeededMaps.generate(
                        new MapGenerationRequest(Script.RIVER, 256, 58, 2),
                        TEMPLATES,
                        YIELDS,
                        CLASSES,
                        EconomyRules.DEFAULTS))
                .withMessageContaining("no generated navigation class for minecraft:water");
    }

    private static GeneratedMap generate(int size, long seed, int players) {
        return SeededMaps.generate(
                new MapGenerationRequest(Script.MAINLAND, size, seed, players),
                TEMPLATES,
                YIELDS,
                CLASSES,
                EconomyRules.DEFAULTS);
    }
}
