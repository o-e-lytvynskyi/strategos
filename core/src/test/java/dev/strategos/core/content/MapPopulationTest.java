package dev.strategos.core.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.shared.TemplateId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

final class MapPopulationTest {
    private static final TemplateId QUARRY = new TemplateId("strategos:building/quarry");
    private static final String TERRAIN_HASH = "0".repeat(64);
    private static final MapObject NODE = new MapObject(QUARRY, 16, 5, 16);

    @Test
    void oldManifestsRoundTripWithoutAddingFields() {
        MapManifest old = new MapManifest(
                "strategos:test",
                256,
                256,
                64,
                32,
                "minecraft:stone",
                32,
                List.of("minecraft:air"),
                List.of(),
                Map.of(),
                1,
                TERRAIN_HASH);
        JsonObject json = encode(old);
        assertThat(json.has("population")).isFalse();
        assertThat(json.has("generation")).isFalse();
        MapManifest decoded = MapManifest.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        assertThat(decoded).isEqualTo(old);
        assertThat(decoded.population()).isEqualTo(MapPopulation.EMPTY);
        assertThat(decoded.generation()).isEmpty();
    }

    @Test
    void metadataRoundTripsAndChangesPackageIdentityIndependentlyOfTerrain() {
        ArrayList<MapObject> nodes = new ArrayList<>(List.of(NODE));
        MapPopulation population = new MapPopulation(nodes, List.of());
        nodes.clear();
        assertThat(population.nodes()).containsExactly(NODE);
        MapManifest populated = manifest(population, Long.MIN_VALUE);
        assertThat(MapManifest.CODEC.parse(JsonOps.INSTANCE, encode(populated)).getOrThrow())
                .isEqualTo(populated);
        assertThat(encode(populated).getAsJsonObject("generation").get("seed").getAsLong())
                .isEqualTo(Long.MIN_VALUE);
        assertThat(encode(manifest(population, Long.MAX_VALUE))
                        .getAsJsonObject("generation")
                        .get("seed")
                        .getAsLong())
                .isEqualTo(Long.MAX_VALUE);
        assertThat(populated.terrainHash())
                .isEqualTo(manifest(MapPopulation.EMPTY, Long.MIN_VALUE).terrainHash());
        assertThat(populated.packageHash())
                .isNotEqualTo(manifest(MapPopulation.EMPTY, Long.MIN_VALUE).packageHash());
        assertThat(populated.packageHash())
                .isNotEqualTo(manifest(population, Long.MAX_VALUE).packageHash());
    }

    @Test
    void shoalsAreTheNumberedShoalWaypointsInOrderOfTheirNumber() {
        MapWaypoint a = new MapWaypoint(10, 3, 10);
        MapWaypoint b = new MapWaypoint(20, 3, 20);
        MapWaypoint c = new MapWaypoint(30, 3, 30);
        assertThat(MapPopulation.shoalSites(Map.of(
                        "shoal_10",
                        c,
                        "shoal_2",
                        b,
                        "shoal_1",
                        a,
                        "dock_1",
                        c,
                        "shoal_",
                        c,
                        "shoal_x",
                        c,
                        "start_1",
                        c)))
                .containsExactly(a, b, c);
        assertThat(MapPopulation.shoalSites(Map.of())).isEmpty();
        MapPopulation withShoals = MapPopulation.EMPTY.withShoals(List.of(a));
        assertThat(withShoals.shoals()).containsExactly(a);
    }

    @Test
    void invalidCoordinatesPositionsAndMetadataAreRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> new MapObject(QUARRY, -1, 5, 16));
        assertThatIllegalArgumentException()
                .isThrownBy(() ->
                        manifest(new MapPopulation(List.of(new MapObject(QUARRY, 16, 32, 16)), List.of()), 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new MapPopulation(List.of(NODE), List.of(NODE)));
        assertThatIllegalArgumentException().isThrownBy(() -> new MapGeneration("unknown", 1, 1));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MapGeneration("mainland", 1, MapGeneration.CURRENT_VERSION + 1));

        JsonObject json = encode(manifest(new MapPopulation(List.of(NODE), List.of()), 1));
        for (String seed : List.of("1.5", "9223372036854775808")) {
            JsonObject generation = json.getAsJsonObject("generation");
            generation.add("seed", JsonParser.parseString(seed));
            assertThat(MapManifest.CODEC.parse(JsonOps.INSTANCE, json).error())
                    .as(seed)
                    .isPresent();
        }
        json.getAsJsonObject("generation").addProperty("seed", 1);
        for (String invalidNode : List.of(
                "{\"template\":\"UPPERCASE\",\"x\":16,\"y\":5,\"z\":16}",
                "{\"template\":\"strategos:building/quarry\",\"x\":256,\"y\":5,\"z\":16}",
                "{\"template\":\"strategos:building/quarry\",\"x\":16,\"y\":32,\"z\":16}")) {
            json.getAsJsonObject("population").add("nodes", JsonParser.parseString("[" + invalidNode + "]"));
            assertThat(MapManifest.CODEC.parse(JsonOps.INSTANCE, json).error())
                    .as(invalidNode)
                    .isPresent();
        }
    }

    @Test
    void aRelicOutsideTheMapIsAManifestErrorAtLoad() {
        for (MapObject bad : List.of(
                new MapObject(MapPopulation.DEFAULT_RELIC, 256, 5, 16),
                new MapObject(MapPopulation.DEFAULT_RELIC, 16, 5, 256),
                new MapObject(MapPopulation.DEFAULT_RELIC, 16, 32, 16))) {
            assertThatIllegalArgumentException()
                    .as("%s", bad)
                    .isThrownBy(() -> manifest(new MapPopulation(List.of(), List.of(), List.of(bad)), 1))
                    .withMessageContaining("outside the map");
        }
        MapManifest fine = manifest(
                new MapPopulation(List.of(), List.of(), List.of(new MapObject(MapPopulation.DEFAULT_RELIC, 255, 5, 0))),
                1);
        JsonObject json = encode(fine);
        json.getAsJsonObject("population")
                .add(
                        "relics",
                        JsonParser.parseString(
                                "[ { \"template\": \"strategos:relic\", \"x\": 256, \"y\": 5, \"z\": 0 } ]"));
        assertThat(MapManifest.CODEC.parse(JsonOps.INSTANCE, json).error())
                .as("the same, from a file")
                .isPresent();
    }

    @Test
    void sacredSitesAreCheckedLikeRelicsAndRoundTripThroughTheCodec() {
        for (MapObject bad : List.of(
                new MapObject(MapPopulation.DEFAULT_SITE, 256, 5, 16),
                new MapObject(MapPopulation.DEFAULT_SITE, 16, 5, 256),
                new MapObject(MapPopulation.DEFAULT_SITE, 16, 32, 16))) {
            assertThatIllegalArgumentException()
                    .as("%s", bad)
                    .isThrownBy(() -> manifest(new MapPopulation(List.of(), List.of(), List.of(), List.of(bad)), 1))
                    .withMessageContaining("outside the map");
        }
        assertThatIllegalArgumentException()
                .as("a site where a relic is")
                .isThrownBy(() -> new MapPopulation(
                        List.of(),
                        List.of(),
                        List.of(new MapObject(MapPopulation.DEFAULT_RELIC, 40, 5, 40)),
                        List.of(new MapObject(MapPopulation.DEFAULT_SITE, 40, 5, 40))));
        MapPopulation population = new MapPopulation(
                List.of(),
                List.of(),
                List.of(),
                List.of(
                        new MapObject(MapPopulation.DEFAULT_SITE, 100, 5, 100),
                        new MapObject(MapPopulation.DEFAULT_SITE, 150, 5, 150)));
        MapManifest manifest = manifest(population, 1);
        JsonObject json = encode(manifest);
        assertThat(json.getAsJsonObject("population").getAsJsonArray("sites")).hasSize(2);
        assertThat(MapManifest.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow()).isEqualTo(manifest);
        assertThat(MapPopulation.EMPTY.sites()).isEmpty();
        assertThatIllegalArgumentException().as("more sites than a match holds").isThrownBy(() -> {
            List<MapObject> many = new java.util.ArrayList<>();
            for (int k = 0; k <= MapPopulation.MAX_SITES; k++) {
                many.add(new MapObject(MapPopulation.DEFAULT_SITE, 10 + 5 * k, 5, 10));
            }
            var codec = MapPopulation.CODEC
                    .encodeStart(JsonOps.INSTANCE, MapPopulation.EMPTY)
                    .getOrThrow();
            codec.getAsJsonObject()
                    .add(
                            "sites",
                            MapObject.CODEC
                                    .listOf()
                                    .encodeStart(JsonOps.INSTANCE, many)
                                    .getOrThrow());
            MapPopulation.CODEC.parse(JsonOps.INSTANCE, codec).getOrThrow(IllegalArgumentException::new);
        });
    }

    private static MapManifest manifest(MapPopulation population, long seed) {
        return new MapManifest(
                "strategos:test",
                256,
                256,
                64,
                32,
                "minecraft:stone",
                32,
                List.of("minecraft:air"),
                List.of(new StartSlot(8, 5, 8, 0), new StartSlot(20, 5, 8, 0)),
                Map.of(),
                1,
                TERRAIN_HASH,
                List.of(),
                List.of(),
                population,
                Optional.of(new MapGeneration("mainland", seed, 1)));
    }

    private static JsonObject encode(MapManifest manifest) {
        return MapManifest.CODEC
                .encodeStart(JsonOps.INSTANCE, manifest)
                .getOrThrow()
                .getAsJsonObject();
    }
}
