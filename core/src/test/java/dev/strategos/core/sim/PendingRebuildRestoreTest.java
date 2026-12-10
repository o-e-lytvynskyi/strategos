package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonElement;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * A footprint committed between two paced rebuild ticks leaves its page waiting; a match saved then and restored calls
 * the same page change, on the same tick, as the live one (it is hashed and invalidates path requests in flight).
 */
class PendingRebuildRestoreTest {
    private static final int SIZE = 128;
    private static final FactionSlot F0 = new FactionSlot(0);

    @Test
    void aSnapshotTakenWithARebuildWaitingRestoresToTheSameHashOnEveryTick() {
        int pageK = 4;
        boolean sawWaiting = false;
        for (int offset = 0; offset < pageK; offset++) {
            SimHarness live =
                    SimHarness.builder().size(SIZE, SIZE).yBand(0, 12, 1).build();
            live.publishAll(VoxelFixtures.flat(SIZE, SIZE, 12, 1));
            live.runTicks(2);
            int[] walker = live.spawn(F0, new Vec2d(10.5, 10.5), 1, 0);
            live.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(walker), new Vec2d(110.5, 110.5)));
            live.runTicks(12); // the walker's path is delivered and it is on its way
            while ((live.tick() + 1) % pageK != 1) { // the next tick is one after a paced rebuild tick
                live.step();
            }
            live.submit(PlayerSlot.ADMIN, new SpawnBuilding(new TemplateId("strategos:building/house"), F0, 60, 60, 0));
            live.step();
            live.runTicks(offset);
            MatchState s = KernelAccess.state(live.core());
            sawWaiting |= !s.terrain().savePendingRebuild().isEmpty();
            SimHarness restored = restoreOf(live);
            assertThat(restored.stateHash())
                    .as("offset %d at the snapshot", offset)
                    .isEqualTo(live.stateHash());
            for (int t = 0; t < 40; t++) {
                live.step();
                restored.step();
                assertThat(restored.stateHash())
                        .as("offset %d, hash at +%d", offset, t)
                        .isEqualTo(live.stateHash());
            }
        }
        assertThat(sawWaiting)
                .as("some snapshot was taken with a rebuild waiting")
                .isTrue();
    }

    private static SimHarness restoreOf(SimHarness live) {
        MatchSnapshot raw = live.core().snapshot();
        JsonElement json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, raw);
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        Map<Long, byte[]> slices = new TreeMap<>();
        MatchQueries q = live.queries();
        for (int p = 0; p < (SIZE / 16) * (SIZE / 16); p++) {
            if (q.pageState(p) == MatchQueries.PageState.RESIDENT) {
                slices.put(q.pageSliceHash(p), q.pageSlice(p));
            }
        }
        return SimHarness.restore(decoded, TemplateSet.builtin(), slices::get);
    }
}
