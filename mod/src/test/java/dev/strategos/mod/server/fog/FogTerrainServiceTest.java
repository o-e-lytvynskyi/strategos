package dev.strategos.mod.server.fog;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.vision.VisionGrid;
import dev.strategos.mod.server.match.MatchSpace;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class FogTerrainServiceTest {
    private final MatchSpace space = new MatchSpace(Level.OVERWORLD, new BlockPos(-3, 4, 14), 8, 6, 4, 9);
    private final FogTerrainService terrain = new FogTerrainService(space, 2, null);

    @Test
    void masksOnlyTheIntersectingArenaColumnsThatTheFactionCannotSee() {
        var sight = new VisionGrid(8, 6);
        sight.stamp(0, 0, 0);
        sight.stamp(0, 1, 0);
        assertThat(terrain.columns(sight, -2, 0)).isNull();
        assertThat(terrain.columns(sight, -1, 0)).isNull();
        boolean[] mask = terrain.columns(sight, 0, 0);
        assertThat(mask).isNotNull();
        assertThat(mask[14 * 16]).isFalse(); // local x 3 is visible
        assertThat(mask[14 * 16 + 1]).isTrue(); // local x 4 is fogged
        assertThat(mask[14 * 16 + 5]).isFalse(); // outside the arena
        assertThat(mask[13 * 16 + 1]).isFalse(); // outside the arena
        assertThat(terrain.hidden(null, new BlockPos(1, 4, 14))).isTrue();
        assertThat(terrain.hidden(null, new BlockPos(1, 9, 14))).isTrue();
        assertThat(terrain.hidden(null, new BlockPos(1, 10, 14))).isFalse();
    }

    @Test
    void suppressedEditsAreDeduplicatedPerFactionAndRetriedOnlyAfterScouting() {
        var sight = new VisionGrid(8, 6);
        var pos = new BlockPos(1, 4, 14);
        var delivered = new LongArrayList();

        assertThat(terrain.suppress(sight, 0, pos)).isTrue();
        assertThat(terrain.suppress(sight, 0, pos)).isTrue();
        assertThat(terrain.suppress(sight, 1, pos)).isTrue();
        assertThat(terrain.suppress(sight, 0, new BlockPos(1, 10, 14))).isFalse();
        assertThat(terrain.drainRevealed(0, sight, delivered::add)).isTrue();
        assertThat(delivered.toLongArray()).isEmpty();

        sight.stamp(1, 0, 0);
        assertThat(terrain.suppress(sight, 0, pos)).isFalse();
        assertThat(terrain.drainRevealed(0, sight, missingChunk -> false)).isFalse();
        assertThat(terrain.drainRevealed(0, sight, delivered::add)).isTrue();
        assertThat(terrain.drainRevealed(0, sight, delivered::add)).isTrue();
        assertThat(delivered.toLongArray()).containsExactly(pos.asLong());
        assertThat(terrain.drainRevealed(1, sight, delivered::add)).isTrue();
        assertThat(delivered.toLongArray()).containsExactly(pos.asLong(), pos.asLong());
    }
}
