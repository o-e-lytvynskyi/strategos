package dev.strategos.mod.server.world;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.world.WritePriority;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

/** L2 tests for {@link WorldReconciler.ClaimIndex} (M13 T9): per-chunk lookup, caching, and add/remove updates. */
class WorldReconcilerClaimIndexTest {
    private static WorldEffect claim(int x, int y, int z, int owner) {
        return new WorldEffect(1, WritePriority.CONSTRUCTION, x, y, z, "minecraft:oak_planks", owner);
    }

    @Test
    void indexesByChunkCachesWhenCleanAndReflectsAddedOrRemovedClaims() {
        BlockPos origin = new BlockPos(160, 64, 320); // chunk (10, 20)
        List<WorldEffect> liveClaims = new ArrayList<>();
        liveClaims.add(claim(2, 64, 3, 10)); // chunk (10, 20)
        liveClaims.add(claim(15, 65, 15, 10)); // chunk (10, 20)
        liveClaims.add(claim(16, 64, 0, 11)); // chunk (11, 20)
        liveClaims.add(claim(0, 64, 32, 12)); // chunk (10, 22)

        AtomicInteger calls = new AtomicInteger();
        Supplier<List<WorldEffect>> supplier = () -> {
            calls.incrementAndGet();
            return List.copyOf(liveClaims);
        };

        WorldReconciler.ClaimIndex index = new WorldReconciler.ClaimIndex();
        assertThat(index.isDirty()).isTrue();

        assertThat(index.inChunk(origin, supplier, 10, 20)).hasSize(2);
        assertThat(index.isDirty()).isFalse();
        assertThat(calls.get()).isEqualTo(1);

        // Subsequent lookups across chunks do not rescan worldClaims().
        assertThat(index.inChunk(origin, supplier, 11, 20)).containsExactly(claim(16, 64, 0, 11));
        assertThat(index.inChunk(origin, supplier, 10, 22)).containsExactly(claim(0, 64, 32, 12));
        assertThat(index.inChunk(origin, supplier, 12, 20)).isEmpty();
        assertThat(calls.get()).isEqualTo(1);

        // Add a claim and remove another, then invalidate as a WorldEffect output does.
        liveClaims.remove(claim(16, 64, 0, 11));
        liveClaims.add(claim(35, 66, 18, 13)); // chunk (12, 21)
        index.invalidate();
        assertThat(index.isDirty()).isTrue();

        assertThat(index.inChunk(origin, supplier, 11, 20)).isEmpty();
        assertThat(index.inChunk(origin, supplier, 12, 21)).containsExactly(claim(35, 66, 18, 13));
        assertThat(calls.get()).isEqualTo(2);
    }
}
