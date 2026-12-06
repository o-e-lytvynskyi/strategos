package dev.strategos.core.sim.map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class MapGenerationRequestTest {
    @Test
    void acceptsEverySupportedScriptSizeAndPlayerCountWithFullWidthSeeds() {
        Set<String> ids = new HashSet<>();
        for (MapGenerationRequest.Script script : MapGenerationRequest.Script.values()) {
            assertThat(ids.add(script.id())).isTrue();
            for (int size : new int[] {256, 384, 512}) {
                for (int players : new int[] {2, 4}) {
                    for (long seed : new long[] {0, -1, Long.MIN_VALUE, Long.MAX_VALUE}) {
                        MapGenerationRequest request = new MapGenerationRequest(script, size, seed, players);
                        assertThat(request.seed()).isEqualTo(seed);
                        assertThat(request.size()).isEqualTo(size);
                        assertThat(request.players()).isEqualTo(players);
                        assertThat(request.version()).isEqualTo(MapGenerationRequest.GENERATOR_VERSION);
                    }
                }
            }
        }
        assertThat(ids).containsExactlyInAnyOrder("mainland", "river", "highlands", "forest");
    }

    @Test
    void rejectsUnsupportedSizesAndPlayersBeforeGeneration() {
        for (int size : new int[] {-1, 0, 128, 255, 257, 4096, Integer.MAX_VALUE}) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new MapGenerationRequest(MapGenerationRequest.Script.MAINLAND, size, 0, 2));
        }
        for (int players : new int[] {-1, 0, 1, 3, 5, Integer.MAX_VALUE}) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new MapGenerationRequest(MapGenerationRequest.Script.MAINLAND, 256, 0, players));
        }
    }

    @Test
    void rejectsNoncurrentVersionsBeforeAllocatingTerrain() {
        int current = MapGenerationRequest.GENERATOR_VERSION;
        for (int version : new int[] {-1, 0, 1, current + 1, Integer.MAX_VALUE}) {
            assertThatIllegalArgumentException()
                    .isThrownBy(
                            () -> new MapGenerationRequest(MapGenerationRequest.Script.MAINLAND, 256, 0, 2, version));
        }
        assertThat(new MapGenerationRequest(MapGenerationRequest.Script.MAINLAND, 256, 0, 2, current))
                .isEqualTo(new MapGenerationRequest(MapGenerationRequest.Script.MAINLAND, 256, 0, 2));
    }
}
