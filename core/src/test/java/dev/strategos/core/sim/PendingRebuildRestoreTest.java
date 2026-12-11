package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonElement;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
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
        boolean sawFootprints = false;
        for (int offset = 0; offset < pageK; offset++) {
            SimHarness live =
                    SimHarness.builder().size(SIZE, SIZE).yBand(0, 12, 1).build();
            live.publishAll(VoxelFixtures.flat(SIZE, SIZE, 12, 1));
            live.runTicks(2);
            int[] walker = live.spawn(F0, new Vec2d(10.5, 10.5), 1, 0);
            live.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(walker), new Vec2d(110.5, 110.5)));
            while ((live.tick() + 1) % pageK != 1) { // the next tick is one after a paced rebuild tick
                live.step();
            }
            live.submit(PlayerSlot.ADMIN, new SpawnBuilding(new TemplateId("strategos:building/house"), F0, 60, 60, 0));
            live.step();
            live.runTicks(offset);
            MatchState s = KernelAccess.state(live.core());
            sawWaiting |= s.terrain().hasPendingRebuilds();
            sawFootprints |= !live.core().snapshot().pendingFootprints().isEmpty();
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
        assertThat(sawFootprints)
                .as("some snapshot kept a footprint change waiting")
                .isTrue();
    }

    @Test
    void aMoveJustBeforeAFootprintCommitRestoresToTheSameHashOnEveryTick() {
        StringBuilder bad = new StringBuilder();
        boolean kept = false;
        for (int gap = 0; gap <= 6; gap++) {
            for (int offset = 0; offset <= 5; offset++) {
                SimHarness live =
                        SimHarness.builder().size(SIZE, SIZE).yBand(0, 12, 1).build();
                live.publishAll(VoxelFixtures.flat(SIZE, SIZE, 12, 1));
                live.runTicks(2);
                int[] walker = live.spawn(F0, new Vec2d(10.5, 10.5), 1, 0);
                live.step();
                live.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(walker), new Vec2d(110.5, 110.5)));
                live.runTicks(gap);
                live.submit(
                        PlayerSlot.ADMIN, new SpawnBuilding(new TemplateId("strategos:building/house"), F0, 60, 60, 0));
                live.step();
                live.runTicks(offset);
                kept |= !live.core().snapshot().pendingFootprints().isEmpty();
                SimHarness restored = restoreOf(live);
                if (restored.stateHash() != live.stateHash()) {
                    bad.append("gap ")
                            .append(gap)
                            .append(" offset ")
                            .append(offset)
                            .append(" at the snapshot; ");
                    continue;
                }
                for (int t = 0; t < 40; t++) {
                    live.step();
                    restored.step();
                    if (restored.stateHash() != live.stateHash()) {
                        bad.append("gap ")
                                .append(gap)
                                .append(" offset ")
                                .append(offset)
                                .append(" at +")
                                .append(t)
                                .append("; ");
                        break;
                    }
                }
            }
        }
        assertThat(bad.toString()).as("diverging cases").isEmpty();
        assertThat(kept).as("some snapshot kept a footprint change waiting").isTrue();
    }

    @Test
    void aTerrainEditJustAfterAMoveRestoresToTheSameHashOnEveryTick() {
        StringBuilder bad = new StringBuilder();
        boolean kept = false;
        for (int gap = 0; gap <= 6; gap++) {
            for (int offset = 0; offset <= 5; offset++) {
                SimHarness live =
                        SimHarness.builder().size(SIZE, SIZE).yBand(0, 12, 1).build();
                live.publishAll(VoxelFixtures.flat(SIZE, SIZE, 12, 1));
                live.runTicks(2);
                int[] walker = live.spawn(F0, new Vec2d(10.5, 10.5), 1, 0);
                live.step();
                live.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(walker), new Vec2d(110.5, 110.5)));
                live.runTicks(gap);
                MatchState s = KernelAccess.state(live.core());
                for (int x = 58;
                        x <= 62;
                        x++) { // a block across the walker's straight line, as a placed or felled thing leaves
                    for (int z = 58; z <= 62; z++) {
                        s.editVoxel(x, 1, z, BlockClass.SOLID);
                        s.editVoxel(x, 2, z, BlockClass.SOLID);
                    }
                }
                live.step();
                live.runTicks(offset);
                kept |= !live.core().snapshot().pendingEdits().isEmpty();
                SimHarness restored = restoreOf(live);
                if (restored.stateHash() != live.stateHash()) {
                    bad.append("gap ")
                            .append(gap)
                            .append(" offset ")
                            .append(offset)
                            .append(" at the snapshot; ");
                    continue;
                }
                for (int t = 0; t < 40; t++) {
                    live.step();
                    restored.step();
                    if (restored.stateHash() != live.stateHash()) {
                        bad.append("gap ")
                                .append(gap)
                                .append(" offset ")
                                .append(offset)
                                .append(" at +")
                                .append(t)
                                .append("; ");
                        break;
                    }
                }
            }
        }
        assertThat(bad.toString()).as("diverging cases").isEmpty();
        assertThat(kept).as("some snapshot kept terrain edits waiting").isTrue();
    }

    @Test
    void aTopThatStoodAlreadyOrIsNotThereIsNoChangeAndUndoGivesBackTheExactPreviousTops() {
        SimHarness live = SimHarness.builder().size(SIZE, SIZE).yBand(0, 12, 1).build();
        live.publishAll(VoxelFixtures.flat(SIZE, SIZE, 12, 1));
        live.runTicks(2);
        MatchState s = KernelAccess.state(live.core());
        s.blockColumn(30, 30);
        s.raiseTop(30, 30, 3, false);
        live.runTicks(8); // paced rebuilds publish them: nothing waits any more
        assertThat(s.savePendingFootprints()).isEmpty();

        s.raiseTop(30, 30, 3, false); // already there: no change to keep
        s.lowerTop(30, 30, 9); // not there: none either
        assertThat(s.savePendingFootprints()).isEmpty();

        s.raiseTop(30, 30, 4, false);
        s.lowerTop(30, 30, 3);
        assertThat(s.savePendingFootprints())
                .as("a raise of 4 and a lowering of 3, as {kind, x, z, y}")
                .containsExactly(PendingFootprints.RAISE, 30, 30, 4, PendingFootprints.LOWER, 30, 30, 3);
        s.undoPendingFootprints(s.savePendingFootprints());
        assertThat(s.topAt(30, 30, 3 * 16)).as("the top that stood is back").isTrue();
        assertThat(s.topAt(30, 30, 4 * 16)).as("the one raised is gone").isFalse();
        assertThat(s.footprintAt(30, 30)).isTrue();
    }

    @Test
    void aReleaseOfAColumnNoFootprintHeldIsNoChangeToKeep() {
        SimHarness live = SimHarness.builder().size(SIZE, SIZE).yBand(0, 12, 1).build();
        live.publishAll(VoxelFixtures.flat(SIZE, SIZE, 12, 1));
        live.runTicks(2);
        MatchState s = KernelAccess.state(live.core());
        s.releaseColumn(40, 40); // nothing stood there
        assertThat(s.savePendingFootprints()).isEmpty();
        s.blockColumn(40, 40);
        s.releaseColumn(40, 40);
        assertThat(s.savePendingFootprints())
                .containsExactly(PendingFootprints.BLOCK, 40, 40, 0, PendingFootprints.RELEASE, 40, 40, 0);
        s.undoPendingFootprints(s.savePendingFootprints());
        assertThat(s.footprintAt(40, 40)).as("as before the two").isFalse();
    }

    @Test
    void aRaiseOnAFullColumnIsKeptAsTheLoweringItEvictsAndUndoGivesBackBothTops() {
        SimHarness live = SimHarness.builder().size(SIZE, SIZE).yBand(0, 12, 1).build();
        live.publishAll(VoxelFixtures.flat(SIZE, SIZE, 12, 1));
        live.runTicks(2);
        MatchState s = KernelAccess.state(live.core());
        s.blockColumn(30, 30);
        s.raiseTop(30, 30, 3, false);
        s.raiseTop(30, 30, 4, false);
        live.runTicks(8); // published: the column holds two tops, 4 above 3
        assertThat(s.savePendingFootprints()).isEmpty();
        s.raiseTop(30, 30, 5, false); // a third: 3 is evicted
        assertThat(s.topAt(30, 30, 3 * 16)).isFalse();
        assertThat(s.savePendingFootprints())
                .containsExactly(PendingFootprints.LOWER, 30, 30, 3, PendingFootprints.RAISE, 30, 30, 5);
        s.undoPendingFootprints(s.savePendingFootprints());
        assertThat(s.topAt(30, 30, 3 * 16)).as("the evicted top is back").isTrue();
        assertThat(s.topAt(30, 30, 4 * 16)).isTrue();
        assertThat(s.topAt(30, 30, 5 * 16)).as("the raised one is gone").isFalse();
    }

    @Test
    void aSavedListOfPendingChangesThatNamesNoPageNoCountNoKindOrNoColumnIsRefused() {
        SimHarness live = SimHarness.builder().size(SIZE, SIZE).yBand(0, 12, 1).build();
        live.publishAll(VoxelFixtures.flat(SIZE, SIZE, 12, 1));
        live.runTicks(2);
        restoreWith(live, "pendingEdits", 0, 1).hasMessageContaining("pending terrain edits of page 0");
        restoreWith(live, "pendingEdits", 9999, 0).hasMessageContaining("pending terrain edits of page 9999");
        restoreWith(live, "pendingEdits", -1, 0).hasMessageContaining("page -1");
        restoreWith(live, "pendingFootprints", 7, 10, 10, 0).hasMessageContaining("kind 7");
        restoreWith(live, "pendingFootprints", 0, SIZE, 10, 0).hasMessageContaining("column (" + SIZE);
        restoreWith(live, "pendingFootprints", 0, 10, -1, 0).hasMessageContaining("is none in a match");
    }

    @Test
    void aSnapshotTakenAfterARestoreSavesTheSameWaitingChangesAsTheFirstEvenWithAPageNotRestored() {
        SimHarness live = SimHarness.builder().size(SIZE, SIZE).yBand(0, 12, 1).build();
        live.publishAll(VoxelFixtures.flat(SIZE, SIZE, 12, 1));
        live.runTicks(2);
        MatchState s = KernelAccess.state(live.core());
        s.editVoxel(60, 1, 60, BlockClass.SOLID); // page (3, 3)
        s.blockColumn(61, 61);
        s.editVoxel(20, 1, 20, BlockClass.SOLID); // page (1, 1)
        live.step();
        MatchSnapshot first = live.core().snapshot();
        assertThat(first.pendingEdits()).isNotEmpty();
        assertThat(first.pendingFootprints()).isNotEmpty();

        SimHarness restored = restoreFrom(live, first, -1);
        MatchSnapshot second = restored.core().snapshot();
        assertThat(MatchSnapshotCodec.encode(JsonOps.INSTANCE, second))
                .as("save, restore, save: the same bytes")
                .isEqualTo(MatchSnapshotCodec.encode(JsonOps.INSTANCE, first));

        int missing = 3 * (SIZE / 16) + 3; // the page of the first edit and the footprint has no slice to restore from
        SimHarness partial = restoreFrom(live, first, missing);
        MatchSnapshot third = partial.core().snapshot();
        assertThat(third.pendingEdits()).isEqualTo(first.pendingEdits());
        assertThat(third.pendingFootprints()).isEqualTo(first.pendingFootprints());
        assertThat(third.pendingRebuild()).isEqualTo(first.pendingRebuild());
        assertThat(third.terrainEdits()).isEqualTo(first.terrainEdits());
    }

    @Test
    void aLargeUnitAndAShipNeverSeeAFootprintOnAPageEdgeDifferentlyAfterARestore() {
        StringBuilder bad = new StringBuilder();
        boolean kept = false;
        TemplateId horseman = new TemplateId("strategos:unit/horseman");
        TemplateId boat = new TemplateId("strategos:unit/fishing_boat");
        for (int gap = 0; gap <= 3; gap++) {
            for (int offset = 0; offset <= 4; offset++) {
                SimHarness live = SimHarness.builder()
                        .size(SIZE, SIZE)
                        .yBand(0, 12, 1)
                        .templates(TemplateSet.builtin())
                        .build();
                VoxelWorld world = VoxelFixtures.flat(SIZE, SIZE, 12, 4);
                for (int x = 70; x <= 110; x++) {
                    for (int z = 20; z <= 50; z++) {
                        world.fill(x, 2, z, x, 3, z, VoxelFixtures.WATER);
                    }
                }
                live.publishAll(world);
                live.runTicks(2);
                live.submit(PlayerSlot.ADMIN, new SpawnUnits(horseman, F0, new Vec2d(10.5, 10.5), 1, 0));
                live.submit(PlayerSlot.ADMIN, new SpawnUnits(boat, F0, new Vec2d(90.5, 35.5), 1, 0));
                live.step();
                MatchState s = KernelAccess.state(live.core());
                assertThat(s.hasLiveLargeUnits()).isTrue();
                assertThat(s.hasLiveNavalUnits()).isTrue();
                int[] rider = {live.events(UnitCreated.class).get(0).handle()};
                live.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(rider), new Vec2d(110.5, 110.5)));
                live.runTicks(gap);
                live.submit(
                        PlayerSlot.ADMIN,
                        new SpawnBuilding(
                                new TemplateId("strategos:building/house"), F0, 62, 60, 0)); // across x 63 | 64
                live.step();
                live.runTicks(offset);
                kept |= !live.core().snapshot().pendingFootprints().isEmpty();
                SimHarness restored = restoreOf(live);
                if (restored.stateHash() != live.stateHash()) {
                    bad.append("gap ")
                            .append(gap)
                            .append(" offset ")
                            .append(offset)
                            .append(" at the snapshot; ");
                    continue;
                }
                for (int t = 0; t < 40; t++) {
                    live.step();
                    restored.step();
                    if (restored.stateHash() != live.stateHash()) {
                        bad.append("gap ")
                                .append(gap)
                                .append(" offset ")
                                .append(offset)
                                .append(" at +")
                                .append(t)
                                .append("; ");
                        break;
                    }
                }
            }
        }
        assertThat(bad.toString()).as("diverging cases").isEmpty();
        assertThat(kept).as("some snapshot kept a footprint change waiting").isTrue();
    }

    /** Restores {@code live} from a snapshot whose list {@code field} is replaced by {@code values}; the refusal. */
    private static org.assertj.core.api.AbstractThrowableAssert<?, ? extends Throwable> restoreWith(
            SimHarness live, String field, int... values) {
        JsonElement json =
                MatchSnapshotCodec.encode(JsonOps.INSTANCE, live.core().snapshot());
        com.google.gson.JsonArray list = new com.google.gson.JsonArray();
        for (int v : values) {
            list.add(v);
        }
        json.getAsJsonObject().add(field, list);
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        return org.assertj.core.api.Assertions.assertThatThrownBy(() -> restoreFrom(live, decoded, -1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static SimHarness restoreOf(SimHarness live) {
        MatchSnapshot raw = live.core().snapshot();
        JsonElement json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, raw);
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        return restoreFrom(live, decoded, -1);
    }

    /** Restores {@code decoded} with the slices {@code live} holds, except page {@code skip}'s (none for -1). */
    private static SimHarness restoreFrom(SimHarness live, MatchSnapshot decoded, int skip) {
        Map<Long, byte[]> slices = new TreeMap<>();
        MatchQueries q = live.queries();
        for (int p = 0; p < (SIZE / 16) * (SIZE / 16); p++) {
            if (p != skip && q.pageState(p) == MatchQueries.PageState.RESIDENT) {
                slices.put(q.pageSliceHash(p), q.pageSlice(p));
            }
        }
        return SimHarness.restore(decoded, TemplateSet.builtin(), slices::get);
    }
}
