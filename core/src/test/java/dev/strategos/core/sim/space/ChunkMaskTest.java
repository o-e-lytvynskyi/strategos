package dev.strategos.core.sim.space;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchBounds;
import org.junit.jupiter.api.Test;

/** MAP-06's space shape (M13 T2): the chunk mask, and the bounds of an area against an arena's. */
final class ChunkMaskTest {
    /** A 4 × 4-chunk box with an L: the west column and the south row. */
    private static final ChunkMask L = ChunkMask.of(4, 4, (cx, cz) -> cx == 0 || cz == 3);

    @Test
    void containsOnlyTheChunksOfTheShape() {
        assertThat(L.count()).isEqualTo(7);
        assertThat(L.isFull()).isFalse();
        assertThat(L.contains(0, 0)).isTrue();
        assertThat(L.contains(3, 3)).isTrue();
        assertThat(L.contains(2, 1)).isFalse();
        assertThat(L.contains(-1, 0)).isFalse();
        assertThat(L.contains(4, 3)).isFalse();
        assertThat(L.containsBlock(15.9, 0)).isTrue();
        assertThat(L.containsBlock(16.0, 0)).isFalse();
        assertThat(L.containsBlock(40, 50)).isTrue();
        assertThat(ChunkMask.full(3, 5).isFull()).isTrue();
        assertThat(ChunkMask.full(3, 5).count()).isEqualTo(15);
    }

    @Test
    void clampMovesAPointIntoTheNearestChunkInside() {
        Vec2d inside = new Vec2d(5, 5);
        assertThat(L.clamp(inside, 0.5)).isSameAs(inside);
        // (40, 20) is in chunk (2, 1), outside; chunk (0, 1) is 24.5 blocks away, chunk (2, 3) 28.5
        assertThat(L.clamp(new Vec2d(40, 20), 0.5)).isEqualTo(new Vec2d(15.5, 20));
        // (20, 10) is in chunk (1, 0); chunk (0, 0) is 4.5 blocks away
        assertThat(L.clamp(new Vec2d(20, 10), 0.5)).isEqualTo(new Vec2d(15.5, 10));
    }

    @Test
    void roundTripsThroughItsCodecAndRefusesBadInput() {
        JsonElement json = ChunkMask.CODEC.encodeStart(JsonOps.INSTANCE, L).getOrThrow();
        assertThat(ChunkMask.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow()).isEqualTo(L);
        json.getAsJsonObject().addProperty("chunksX", 40); // 160 chunks need 3 words, not 1
        assertThat(ChunkMask.CODEC.parse(JsonOps.INSTANCE, json).error()).isPresent();
        JsonElement empty = ChunkMask.CODEC
                .encodeStart(JsonOps.INSTANCE, ChunkMask.of(2, 2, (cx, cz) -> false))
                .getOrThrow();
        assertThat(ChunkMask.CODEC.parse(JsonOps.INSTANCE, empty).error()).isPresent();
    }

    @Test
    void anAreasBoundsTestTheMaskAndAnArenasEncodeAsBefore() {
        MatchBounds arena = new MatchBounds(64, 64, 0, 128, 64);
        MatchBounds area = new MatchBounds(64, 64, -64, 320, 64, L);
        assertThat(arena.contains(40, 20)).isTrue();
        assertThat(area.contains(40, 20)).isFalse();
        assertThat(area.contains(40, 50)).isTrue();
        assertThat(area.clamp(new Vec2d(40, 20), 0.5)).isEqualTo(new Vec2d(15.5, 20));

        JsonElement arenaJson =
                MatchBounds.CODEC.encodeStart(JsonOps.INSTANCE, arena).getOrThrow();
        assertThat(arenaJson.getAsJsonObject().has("mask"))
                .as("an arena writes no mask")
                .isFalse();
        JsonElement areaJson =
                MatchBounds.CODEC.encodeStart(JsonOps.INSTANCE, area).getOrThrow();
        assertThat(MatchBounds.CODEC.parse(JsonOps.INSTANCE, areaJson).getOrThrow())
                .isEqualTo(area);
    }

    @Test
    void aMaskMustTileTheBox() {
        assertThatThrownBy(() -> new MatchBounds(60, 64, 0, 128, 64, L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not tile");
        assertThatThrownBy(() -> new MatchBounds(64, 48, 0, 128, 64, L)).isInstanceOf(IllegalArgumentException.class);
    }
}
