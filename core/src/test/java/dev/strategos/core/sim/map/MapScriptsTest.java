package dev.strategos.core.sim.map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.MapWaypoint;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.TerrainJob;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.map.MapGenerationRequest.Script;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.Material;
import dev.strategos.core.sim.nav.MaterialKind;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

final class MapScriptsTest {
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
            "minecraft:sweet_berry_bush", BlockClass.of(0, BlockClass.PASSABLE | BlockClass.HAZARD),
            "minecraft:water", BlockClass.of(0, BlockClass.PASSABLE | BlockClass.WATER));

    private static final List<Script> NEW_SCRIPTS = List.of(Script.RIVER, Script.HIGHLANDS, Script.FOREST);

    @Test
    void riverHasValidatedDryCrossings() {
        GeneratedMap map = generate(Script.RIVER, 256, 58, 4);
        TerrainJob channel = job(map, TerrainJob.RIVER);
        assertThat(channel.count()).isEqualTo(2);
        assertThat(channel.size()).isGreaterThanOrEqualTo(9);
        int water = map.manifest().palette().indexOf("minecraft:water");
        assertThat(water).isPositive();
        int dryRows = 0;
        for (int z = channel.z0(); z <= channel.z1(); z++) {
            boolean wet = false;
            for (int x = channel.x0(); x <= channel.x1(); x++) {
                int bed = map.heightField().groundTop(x, z);
                if (map.indexAt(x, bed + 1, z) == water) {
                    assertThat(map.indexAt(x, bed + 2, z)).isEqualTo(water);
                    wet = true;
                    break;
                }
            }
            if (!wet) {
                dryRows++;
            }
        }
        assertThat(dryRows).isEqualTo(channel.count() * channel.size());
    }

    @Test
    void highlandsOfferFourReachableStoneSummitsAndForestHasThreePassagesAndOutlyingGroves() {
        GeneratedMap highlands = generate(Script.HIGHLANDS, 256, 31, 4);
        List<TerrainJob> summits = highlands.manifest().terrainJobs().stream()
                .filter(job -> job.kind().equals(TerrainJob.HILL))
                .toList();
        assertThat(summits).hasSize(4);
        for (TerrainJob summit : summits) {
            int top = highlands.heightField().groundTop(summit.x0(), summit.z0());
            assertThat(summit.size()).isGreaterThanOrEqualTo(9);
            assertThat(highlands.manifest().palette().get(highlands.indexAt(summit.x0(), top, summit.z0())))
                    .isEqualTo("minecraft:stone");
        }
        GeneratedMap forest = generate(Script.FOREST, 256, 31, 4);
        assertThat(job(forest, TerrainJob.FOREST_LINE).count()).isEqualTo(3);
        var cornerBlocks = new HashSet<String>();
        for (int x = 0; x < 32; x++) {
            for (int z = 0; z < 32; z++) {
                int y = forest.heightField().groundTop(x, z) + 1;
                cornerBlocks.add(forest.manifest().palette().get(forest.indexAt(x, y, z)));
            }
        }
        assertThat(cornerBlocks).contains("minecraft:oak_log", "minecraft:sweet_berry_bush[age=3]");
    }

    @Test
    void scriptsAreReproducibleAndBothScriptAndSeedChangeTheVoxels() {
        Set<String> hashes = new HashSet<>();
        hashes.add(SeededMaps.raw(new MapGenerationRequest(Script.MAINLAND, 256, 37, 2))
                .manifest()
                .terrainHash());
        for (Script script : NEW_SCRIPTS) {
            MapGenerationRequest request = new MapGenerationRequest(script, 256, 37, 2);
            GeneratedMap map = SeededMaps.raw(request);
            assertThat(SeededMaps.raw(request).packageHash()).isEqualTo(map.packageHash());
            assertThat(SeededMaps.raw(new MapGenerationRequest(script, 256, -37, 2))
                            .manifest()
                            .terrainHash())
                    .isNotEqualTo(map.manifest().terrainHash());
            assertThat(hashes.add(map.manifest().terrainHash())).as(script.id()).isTrue();
        }
    }

    @Test
    void aHundredFixedSeedsPerScriptPassProductionValidation() throws Exception {
        int workers = Math.min(4, Runtime.getRuntime().availableProcessors());
        try (var pool = Executors.newFixedThreadPool(workers)) {
            List<Callable<Void>> checks = new ArrayList<>();
            for (Script script : NEW_SCRIPTS) {
                for (int index = 0; index < 100; index++) {
                    long seed = index;
                    int players = index % 2 == 0 ? 2 : 4;
                    checks.add(() -> {
                        GeneratedMap map = generate(script, 256, seed, players);
                        assertThat(map.manifest().population().nodes())
                                .as("%s seed %d", script.id(), seed)
                                .hasSize(2 * players);
                        return null;
                    });
                }
            }
            for (var result : pool.invokeAll(checks)) {
                result.get();
            }
        }
    }

    @Test
    void largerSupportedSizesPassProductionValidationForEachScript() {
        for (Script script : NEW_SCRIPTS) {
            assertThat(generate(script, 384, Long.MIN_VALUE, 2).heightField().width())
                    .isEqualTo(384);
            assertThat(generate(script, 512, Long.MAX_VALUE, 4).heightField().width())
                    .isEqualTo(512);
        }
    }

    @Test
    void positionDependentClassesCannotBeUsedAsResolvedVoxels() {
        var dynamic = new HashMap<>(CLASSES);
        dynamic.put(
                "minecraft:water",
                BlockClass.of(0, BlockClass.PASSABLE | BlockClass.WATER | BlockClass.POSITION_DEPENDENT));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> SeededMaps.generate(
                        new MapGenerationRequest(Script.RIVER, 256, 101, 2),
                        TEMPLATES,
                        YIELDS,
                        dynamic,
                        EconomyRules.DEFAULTS))
                .withMessageContaining("101")
                .withMessageContaining("position-dependent generated navigation class for minecraft:water");
    }

    @Test
    void discoveredMaterialsAcrossTheWholePaletteContributeToStartingResources() {
        GeneratedMap map = SeededMaps.raw(new MapGenerationRequest(Script.MAINLAND, 256, 37, 2));
        var baseline = GeneratedMapChecker.check(map, TEMPLATES, YIELDS, CLASSES, EconomyRules.DEFAULTS);
        assertThat(baseline.measures())
                .contains("resource food within 48: [360.0, 360.0]", "resource wood within 48: [4240.0, 4240.0]");

        var overrides = new HashMap<>(YIELDS);
        overrides.put("minecraft:oak_leaves", new Material(MaterialKind.FORAGE, "food", "fruit", 1_000));
        var overridden = GeneratedMapChecker.check(map, TEMPLATES, overrides, CLASSES, EconomyRules.DEFAULTS);
        assertThat(overridden.problems()).isEmpty();
        // Each starting package has 53 trees (the original five plus 48 opening trees), with nine leaves each.
        assertThat(overridden.measures())
                .contains("resource food within 48: [837.0, 837.0]", "resource wood within 48: [4240.0, 4240.0]");
    }

    /** A 128 x 16 flat land at 3 with a lake of two-deep water over each x range of {@code lakes}, z 2..13. */
    private static GeneratedMap lakeland(Map<String, MapWaypoint> waypoints, int[]... lakes) {
        int width = 128;
        int depth = 16;
        int height = 16;
        MapManifest manifest = new MapManifest(
                "strategos:test",
                width,
                depth,
                48,
                height,
                "minecraft:stone",
                16,
                List.of("minecraft:air", "minecraft:stone", "minecraft:grass_block", "minecraft:water"),
                List.of(new StartSlot(16, 4, 8, 0), new StartSlot(115, 4, 8, 0)),
                waypoints,
                1,
                "0".repeat(64),
                List.of(),
                List.of());
        int[] tops = new int[width * depth];
        Arrays.fill(tops, 3);
        byte[] voxels = new byte[width * depth * height];
        for (int x = 0; x < width; x++) {
            for (int z = 0; z < depth; z++) {
                int offset = GeneratedMap.offset(x, 0, z, depth, height);
                Arrays.fill(voxels, offset, offset + 3, (byte) 1);
                voxels[offset + 3] = 2;
            }
        }
        for (int[] lake : lakes) {
            for (int x = lake[0]; x <= lake[1]; x++) {
                for (int z = 2; z <= 13; z++) {
                    int offset = GeneratedMap.offset(x, 0, z, depth, height);
                    voxels[offset + 2] = 3;
                    voxels[offset + 3] = 3;
                    tops[z * width + x] = 1;
                }
            }
        }
        return new GeneratedMap(manifest, new HeightField(width, depth, height, tops), voxels);
    }

    private static Map<String, MapWaypoint> docks(String... names) {
        Map<String, MapWaypoint> docks = new java.util.TreeMap<>();
        int x = 30;
        for (String name : names) {
            docks.put(name, new MapWaypoint(x, 4, 8));
            x += 10;
        }
        return docks;
    }

    @Test
    void aMapThatDeclaresDocksHasItsWaterGridChecked() {
        GeneratedMap one = lakeland(docks("dock_0", "dock_1"), new int[] {24, 60});
        var report = GeneratedMapChecker.check(one, TEMPLATES, YIELDS, CLASSES, EconomyRules.DEFAULTS);
        assertThat(report.problems()).isEmpty();
        assertThat(report.measures()).contains("reach NAVAL: 2 of 2 directed dock site pairs");

        GeneratedMap two = lakeland(docks("dock_0", "dock_1"), new int[] {24, 35}, new int[] {38, 60});
        assertThat(GeneratedMapChecker.check(two, TEMPLATES, YIELDS, CLASSES, EconomyRules.DEFAULTS)
                        .problems())
                .anyMatch(problem -> problem.contains("is not reached from dock site"));
    }

    @Test
    void aBadDockWaypointIsReportedNotThrown() {
        for (String bad : List.of("dock_", "dock_x", "dock_1a", "dock_-1", "dock_99999999999")) {
            var report = GeneratedMapChecker.check(
                    lakeland(docks("dock_0", bad), new int[] {24, 60}),
                    TEMPLATES,
                    YIELDS,
                    CLASSES,
                    EconomyRules.DEFAULTS);
            assertThat(report.problems())
                    .as(bad)
                    .anyMatch(problem -> problem.contains("'" + bad + "' is no dock site"));
        }
        var twice = GeneratedMapChecker.check(
                lakeland(docks("dock_01", "dock_1"), new int[] {24, 60}),
                TEMPLATES,
                YIELDS,
                CLASSES,
                EconomyRules.DEFAULTS);
        assertThat(twice.problems()).anyMatch(problem -> problem.contains("name dock site 1"));
    }

    @Test
    void onlyRaisedOutcropsWhoseNodeAnchorIsInRadiusCount() {
        int width = 128;
        int depth = 16;
        int height = 16;
        MapManifest manifest = new MapManifest(
                "strategos:test",
                width,
                depth,
                48,
                height,
                "minecraft:stone",
                16,
                List.of("minecraft:air", "minecraft:stone", "minecraft:grass_block"),
                List.of(new StartSlot(16, 4, 8, 0), new StartSlot(115, 4, 8, 0)),
                Map.of(),
                1,
                "0".repeat(64),
                List.of(),
                List.of());
        int[] tops = new int[width * depth];
        Arrays.fill(tops, 3);
        byte[] voxels = new byte[width * depth * height];
        for (int x = 0; x < width; x++) {
            for (int z = 0; z < depth; z++) {
                int offset = GeneratedMap.offset(x, 0, z, depth, height);
                Arrays.fill(voxels, offset, offset + 3, (byte) 1);
                voxels[offset + 3] = 2;
            }
        }
        // Two independent two-column outcrops. Their anchors are 47.5 and >48 blocks from start one.
        for (int x = 63; x <= 64; x++) {
            voxels[GeneratedMap.offset(x, 4, 8, depth, height)] = 1;
            tops[8 * width + x] = 4;
            voxels[GeneratedMap.offset(x + 1, 4, 12, depth, height)] = 1;
            tops[12 * width + x + 1] = 4;
        }
        voxels[GeneratedMap.offset(105, 3, 8, depth, height)] = 1; // flat rock beside start two yields nothing
        GeneratedMap map = new GeneratedMap(manifest, new HeightField(width, depth, height, tops), voxels);
        var report = GeneratedMapChecker.check(map, TEMPLATES, YIELDS, CLASSES, EconomyRules.DEFAULTS);
        assertThat(report.measures()).contains("resource stone within 48: [10.0, 0.0]");
        assertThat(report.problems()).anyMatch(problem -> problem.contains("stone differs between the starts"));
        EconomyRules withoutStone = new EconomyRules(EconomyRules.DEFAULTS.resources().stream()
                .filter(resource -> !resource.id().equals("stone"))
                .toList());
        var ignored = GeneratedMapChecker.check(map, TEMPLATES, YIELDS, CLASSES, withoutStone);
        assertThat(ignored.problems()).isEmpty();
        assertThat(ignored.measures()).noneMatch(line -> line.startsWith("resource stone"));
    }

    @Test
    void mainlandVersionTwoTerrainAndPackagesStayReproducible() {
        GeneratedMap duel = SeededMaps.raw(new MapGenerationRequest(Script.MAINLAND, 256, -21, 2, 2));
        GeneratedMap four = SeededMaps.raw(new MapGenerationRequest(Script.MAINLAND, 256, -21, 4, 2));
        assertThat(List.of(
                        duel.manifest().terrainHash(),
                        duel.packageHash(),
                        four.manifest().terrainHash(),
                        four.packageHash()))
                .containsExactly(
                        "c1f46cec4b4926b38ac3b65584a4f302106a079f2676f3df2d3f2b3d77833c27",
                        "80ee0752dead5cd4eea2fad970cfcf914875e913761e2411eb1a0bed9a838f3a",
                        "8030e3756c8fa9e8cbd3df7fc369e1fed35b24bc06ad44d47f1611250fe40729",
                        "4e132338f0b0ee7a604350480a20fd885e2739efd12f7d105a9e4ad2003c9f34");
    }

    private static TerrainJob job(GeneratedMap map, String kind) {
        return map.manifest().terrainJobs().stream()
                .filter(job -> job.kind().equals(kind))
                .findFirst()
                .orElseThrow();
    }

    private static GeneratedMap generate(Script script, int size, long seed, int players) {
        return SeededMaps.generate(
                new MapGenerationRequest(script, size, seed, players),
                TEMPLATES,
                YIELDS,
                CLASSES,
                EconomyRules.DEFAULTS);
    }
}
