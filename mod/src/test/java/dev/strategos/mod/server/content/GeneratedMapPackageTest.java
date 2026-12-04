package dev.strategos.mod.server.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.MapGeneration;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.MapObject;
import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.TerrainHash;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.map.GeneratedMap;
import dev.strategos.core.sim.map.MapGenerationRequest;
import dev.strategos.mod.server.world.BlockClassTable;
import dev.strategos.mod.server.world.MaterialTable;
import dev.strategos.mod.server.world.NavClassOverride;
import dev.strategos.mod.server.world.ResourceYield;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

final class GeneratedMapPackageTest {
    @Test
    void frozenPreparationBuildsOnAWorkerWithoutReadingLiveServerTables() throws Exception {
        MapGenerationRequest request = new MapGenerationRequest(MapGenerationRequest.Script.MAINLAND, 256, 17, 2);
        var prepared = GeneratedMapPackage.prepare(
                request,
                TemplateSet.builtin(),
                BlockClassTable.build(block -> null),
                materials(),
                EconomyRules.DEFAULTS);
        MapPackage map = java.util.concurrent.CompletableFuture.supplyAsync(prepared::build)
                .get(60, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(map.manifest().generation()).contains(new MapGeneration("mainland", 17, request.version()));
        assertThat(map.manifest().population().nodes()).hasSize(4);
    }

    @Test
    void tiledVanillaStructuresAndImporterBaseFillReproduceTheGeneratedTerrain() {
        BlockClassTable classes = BlockClassTable.build(block -> null);
        GeneratedMap generated = GeneratedMapPackage.generate(
                new MapGenerationRequest(MapGenerationRequest.Script.MAINLAND, 256, 17, 2),
                TemplateSet.builtin(),
                classes,
                materials(),
                EconomyRules.DEFAULTS);
        MapPackage pkg = GeneratedMapPackage.create(generated);
        MapManifest manifest = pkg.manifest();
        assertThat(manifest).isEqualTo(generated.manifest());
        int[] restored = new int[manifest.sizeX() * manifest.sizeZ() * manifest.height()];
        int[] lowest = new int[manifest.sizeX() * manifest.sizeZ()];
        Arrays.fill(lowest, manifest.height());
        for (int j = 0; j < manifest.tilesZ(); j++) {
            for (int i = 0; i < manifest.tilesX(); i++) {
                List<MapTile.Placed> tile = pkg.tile(i, j);
                List<MapTile.Placed> reloaded = MapTile.read(
                        MapTile.write(manifest.tileSize(), manifest.height(), manifest.tileSize(), tile),
                        BuiltInRegistries.BLOCK.asLookup());
                assertThat(reloaded).isEqualTo(tile);
                for (MapTile.Placed block : reloaded) {
                    int x = i * manifest.tileSize() + block.x();
                    int z = j * manifest.tileSize() + block.z();
                    lowest[x * manifest.sizeZ() + z] = Math.min(lowest[x * manifest.sizeZ() + z], block.y());
                    restored[(x * manifest.sizeZ() + z) * manifest.height() + block.y()] =
                            pkg.paletteIndex(block.state());
                }
            }
        }
        for (int column = 0; column < lowest.length; column++) {
            if (lowest[column] < manifest.height()) {
                Arrays.fill(
                        restored,
                        column * manifest.height(),
                        column * manifest.height() + lowest[column],
                        pkg.paletteIndex(pkg.base()));
            }
        }
        assertThat(TerrainHash.of(
                        manifest.sizeX(),
                        manifest.sizeZ(),
                        manifest.height(),
                        (x, y, z) -> restored[(x * manifest.sizeZ() + z) * manifest.height() + y]))
                .isEqualTo(manifest.terrainHash());
        assertThatThrownBy(() -> pkg.tile(0, 0).clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void productionAdapterUsesTheActualNavigationAndYieldTables() {
        MapGenerationRequest request = new MapGenerationRequest(MapGenerationRequest.Script.MAINLAND, 256, 17, 2);
        BlockClassTable hazardous = BlockClassTable.build(block -> block == Blocks.GRASS_BLOCK
                ? new NavClassOverride(Optional.empty(), List.of("hazard"), List.of())
                : null);
        assertThatThrownBy(() -> GeneratedMapPackage.generate(
                        request, TemplateSet.builtin(), hazardous, materials(), EconomyRules.DEFAULTS))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> GeneratedMapPackage.generate(
                        request,
                        TemplateSet.builtin(),
                        BlockClassTable.build(block -> null),
                        MaterialTable.none(),
                        EconomyRules.DEFAULTS))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("yield");
    }

    @Test
    void packageRoundTripPreservesManifestPopulationTerrainHashAndGeneration() {
        MapGenerationRequest request = new MapGenerationRequest(MapGenerationRequest.Script.MAINLAND, 256, 17L, 2);
        GeneratedMap generated = GeneratedMapPackage.generate(
                request,
                TemplateSet.builtin(),
                BlockClassTable.build(block -> null),
                materials(),
                EconomyRules.DEFAULTS);
        MapPackage pkg = GeneratedMapPackage.create(generated);
        MapManifest manifest = pkg.manifest();
        assertThat(manifest).isEqualTo(generated.manifest());
        assertThat(manifest.population()).isEqualTo(generated.manifest().population());
        assertThat(manifest.population().nodes()).hasSize(4);
        assertThat(manifest.population().nodes().stream()
                        .map(MapObject::template)
                        .filter(MapPopulation.DEFAULT_QUARRY::equals)
                        .count())
                .isEqualTo(2);
        assertThat(manifest.population().nodes().stream()
                        .map(MapObject::template)
                        .filter(MapPopulation.DEFAULT_IRON_MINE::equals)
                        .count())
                .isEqualTo(2);
        assertThat(manifest.population().treasures()).isEmpty();
        assertThat(manifest.terrainHash())
                .isEqualTo(TerrainHash.of(manifest.sizeX(), manifest.sizeZ(), manifest.height(), generated));
        assertThat(manifest.packageHash()).isEqualTo(generated.packageHash());
        assertThat(manifest.generation())
                .isEqualTo(Optional.of(new MapGeneration("mainland", 17L, MapGeneration.CURRENT_VERSION)));

        JsonElement encoded =
                MapManifest.CODEC.encodeStart(JsonOps.INSTANCE, manifest).getOrThrow();
        MapManifest decoded = MapManifest.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();
        assertThat(decoded).isEqualTo(manifest);
        assertThat(decoded.population()).isEqualTo(manifest.population());
        assertThat(decoded.terrainHash()).isEqualTo(manifest.terrainHash());
        assertThat(decoded.generation()).isEqualTo(manifest.generation());
        assertThat(decoded.packageHash()).isEqualTo(generated.packageHash());
    }

    private static MaterialTable materials() {
        return MaterialTable.build(block -> {
            if (block == Blocks.OAK_LOG) return new ResourceYield("log", "wood", "tree", 20, 0);
            if (block == Blocks.SWEET_BERRY_BUSH) return new ResourceYield("forage", "food", "fruit", 60, 0.1);
            if (block == Blocks.OAK_LEAVES) return new ResourceYield("leaves", "", "", 0, 0);
            return null;
        });
    }
}
