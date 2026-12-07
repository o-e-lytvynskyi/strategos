package dev.strategos.core.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

final class MapGenerationTest {
    @Test
    void preservesLegacyAndCurrentPackageProvenance() {
        for (int version : new int[] {1, MapGeneration.CURRENT_VERSION}) {
            for (long seed : new long[] {Long.MIN_VALUE, Long.MAX_VALUE}) {
                JsonObject stored = metadata(seed, version);
                MapGeneration generation =
                        MapGeneration.CODEC.parse(JsonOps.INSTANCE, stored).getOrThrow();
                assertThat(generation).isEqualTo(new MapGeneration("mainland", seed, version));
                assertThat(MapGeneration.CODEC
                                .encodeStart(JsonOps.INSTANCE, generation)
                                .getOrThrow())
                        .isEqualTo(stored);
            }
        }
    }

    @Test
    void rejectsNonpositiveAndFutureProvenance() {
        for (int version : new int[] {-1, 0, MapGeneration.CURRENT_VERSION + 1, Integer.MAX_VALUE}) {
            assertThatIllegalArgumentException().isThrownBy(() -> new MapGeneration("mainland", 0, version));
            assertThat(MapGeneration.CODEC
                            .parse(JsonOps.INSTANCE, metadata(0, version))
                            .error())
                    .as("generator version %s", version)
                    .isPresent();
        }
    }

    private static JsonObject metadata(long seed, int version) {
        JsonObject stored = new JsonObject();
        stored.addProperty("script", "mainland");
        stored.addProperty("seed", seed);
        stored.addProperty("version", version);
        return stored;
    }
}
