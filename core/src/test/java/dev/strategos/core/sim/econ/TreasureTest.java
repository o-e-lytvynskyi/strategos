package dev.strategos.core.sim.econ;

import static org.assertj.core.api.Assertions.assertThat;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnTreasure;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.unitai.UnitAi;
import dev.strategos.core.testkit.SimHarness;
import org.junit.jupiter.api.Test;

/** ECO-11: map rewards go to one living worker in contact during the economy phase. */
class TreasureTest {
    private static final TemplateId CACHE = new TemplateId("strategos:treasure/iron_cache");
    private static final Vec2d CENTER = new Vec2d(12.5, 12.5);
    private final EconScene e = EconScene.flat(32, 32).build();

    private void spawn(PlayerSlot player, TemplateId id, int x, int y, int z) {
        e.h.submit(player, new SpawnTreasure(id, x, y, z));
        e.h.step();
    }

    @Test
    void dataDefinedRewardGoesToOneWorkerAndBothBlockWritesKeepTheirOrder() {
        e.workers(0, new Vec2d(13, 12.5), 1, 0);
        e.workers(1, CENTER, 1, 0);
        spawn(PlayerSlot.ADMIN, CACHE, 12, 1, 12);
        var effects = e.h.events(WorldEffect.class);
        assertThat(effects).hasSize(2);
        assertThat(effects.get(0).removes()).isFalse();
        assertThat(effects.get(1).removes()).isTrue();
        assertThat(effects.get(0).priority()).isEqualTo(effects.get(1).priority());
        assertThat(effects.get(0).site()).isEqualTo(effects.get(1).site());
        e.h.runTicks(5);
        int iron = e.s.config().rules().economy().indexOf("iron");
        long yield = Amount.of(e.s.templates()
                .value(
                        e.s.templates().byId(CACHE).netIndex(),
                        e.s.templates().valuePaths().byPath("Treasure/amount").id()));
        assertThat(yield).isEqualTo(Amount.of(50));
        assertThat(e.s.treasury().looted(1, iron)).isEqualTo(yield);
        assertThat(e.s.treasury().looted(0, iron)).isZero();
        assertThat(e.s.treasury().gathered(1, iron)).isZero();
        assertThat(e.h.queries().treasures()).isEmpty();
        assertThat(e.h.replay().finalHash()).isEqualTo(e.h.stateHash());
    }

    @Test
    void exactContactTiesRotateBetweenFactionsOnConsecutiveTicks() {
        // Separate matches keep pile ID fixed while varying the contact tick and worker spawn order.
        long[] factionZeroLoot = new long[2];
        for (int delay = 0; delay < factionZeroLoot.length; delay++) {
            factionZeroLoot[delay] = factionZeroLootFromTiedContact(delay, 0);
            assertThat(factionZeroLootFromTiedContact(delay, 1)).isEqualTo(factionZeroLoot[delay]);
        }
        assertThat(factionZeroLoot).containsExactlyInAnyOrder(0, Amount.of(50));
    }

    private static long factionZeroLootFromTiedContact(int delay, int firstFaction) {
        var scene = EconScene.flat(32, 32).build();
        scene.workers(firstFaction, new Vec2d(12, 12.5), 1, 0);
        scene.workers(1 - firstFaction, new Vec2d(13, 12.5), 1, 0);
        scene.h.runTicks(delay);
        scene.h.submit(PlayerSlot.ADMIN, new SpawnTreasure(CACHE, 12, 1, 12));
        scene.h.step();
        int iron = scene.s.config().rules().economy().indexOf("iron");
        long factionZeroLoot = scene.s.treasury().looted(0, iron);
        assertThat(factionZeroLoot + scene.s.treasury().looted(1, iron)).isEqualTo(Amount.of(50));
        return factionZeroLoot;
    }

    @Test
    void neverAllocatesForRejectedCommands() {
        spawn(EconScene.P0, CACHE, 10, 1, 10);
        assertThat(e.h.results().getLast().firstReason()).isEqualTo(RejectReason.NOT_PERMITTED);
        spawn(PlayerSlot.ADMIN, new TemplateId("strategos:treasure/missing"), 10, 1, 10);
        assertThat(e.h.results().getLast().firstReason()).isEqualTo(RejectReason.UNKNOWN_TEMPLATE);
        spawn(PlayerSlot.ADMIN, TemplateSet.WORKER, 10, 1, 10);
        assertThat(e.h.results().getLast().firstReason()).isEqualTo(RejectReason.UNSUPPORTED);
        for (int[] pos : new int[][] {{32, 1, 10}, {5, -1, 5}, {5, 32, 5}, {5, 1, -1}}) {
            spawn(PlayerSlot.ADMIN, CACHE, pos[0], pos[1], pos[2]);
            assertThat(e.h.results().getLast().firstReason()).isEqualTo(RejectReason.OUT_OF_BOUNDS);
        }
        spawn(PlayerSlot.ADMIN, CACHE, 10, 1, 10);
        spawn(PlayerSlot.ADMIN, CACHE, 10, 1, 10);
        assertThat(e.h.results().getLast().firstReason()).isEqualTo(RejectReason.BLOCKED);
        assertThat(e.h.queries().treasures())
                .singleElement()
                .satisfies(p -> assertThat(p.id()).isOne());
    }

    @Test
    void nonWorkerDeadGarrisonedAndVerticallySeparatedWorkersCannotCollect() {
        e.units(TemplateSet.INFANTRY, 0, CENTER, 1, 0);
        int dead = e.workers(0, CENTER, 1, 0)[0];
        e.s.removeUnit(dead);
        int inside = e.workers(0, CENTER, 1, 0)[0];
        e.s.ai().set(e.index(inside), UnitAi.GARRISONED);
        spawn(PlayerSlot.ADMIN, CACHE, 12, 1, 12);
        assertThat(e.h.queries().treasures()).hasSize(1);
        e.world.set(20, 6, 20, dev.strategos.core.sim.nav.BlockClass.SOLID);
        e.h.publishAll(e.world);
        e.h.step();
        e.workers(0, new Vec2d(20.5, 20.5), 1, 0);
        spawn(PlayerSlot.ADMIN, CACHE, 20, 7, 20);
        assertThat(e.h.queries().treasures()).hasSize(2);
    }

    @Test
    void optionalSnapshotFieldPreservesOutstandingPilesAndSpentIds() {
        assertThat(encoded().toString()).doesNotContain("\"treasures\"");
        spawn(PlayerSlot.ADMIN, CACHE, 12, 1, 12);
        assertThat(e.h.queries().worldClaims()).anyMatch(w -> w.x() == 12 && w.z() == 12 && w.owner() != 0);
        assertRoundTrip();
        e.workers(0, CENTER, 1, 0);
        assertThat(e.h.queries().treasures()).isEmpty();
        assertThat(e.h.queries().spentTreasures()).hasSize(1);
        var back = assertRoundTrip();
        back.submit(PlayerSlot.ADMIN, new SpawnTreasure(CACHE, 20, 1, 20));
        back.step();
        assertThat(back.queries().treasures())
                .singleElement()
                .satisfies(p -> assertThat(p.id()).isEqualTo(2));
    }

    @Test
    void aFullTreasuryKeepsThePileAvailable() {
        int iron = e.s.config().rules().economy().indexOf("iron");
        e.s.treasury().grant(0, iron, Long.MAX_VALUE - e.s.treasury().stock(0, iron));
        e.workers(0, CENTER, 1, 0);
        spawn(PlayerSlot.ADMIN, CACHE, 12, 1, 12);
        assertThat(e.h.queries().treasures()).hasSize(1);
        assertThat(e.s.treasury().stock(0, iron)).isEqualTo(Long.MAX_VALUE);
        assertThat(e.s.treasury().looted(0, iron)).isZero();
    }

    @Test
    void customTemplateChangesBothResourceAndYield() {
        var set = EconScene.edited((id, json) -> {
            if (id.equals(CACHE)) {
                var reward = json.getAsJsonObject("Treasure");
                reward.addProperty("amount", 7.25);
                reward.addProperty("resource", "wood");
            }
        });
        var scene = EconScene.flat(32, 32).build(set, SimHarness.DEFAULT_SEED);
        scene.workers(0, CENTER, 1, 0);
        scene.h.submit(PlayerSlot.ADMIN, new SpawnTreasure(CACHE, 12, 1, 12));
        scene.h.step();
        assertThat(scene.s.treasury().looted(0, EconScene.WOOD)).isEqualTo(7_250);
    }

    @Test
    void malformedSavedRecordsAreRefusedBeforeRestore() {
        spawn(PlayerSlot.ADMIN, CACHE, 12, 1, 12);
        var json = encoded().getAsJsonObject();
        var saved = json.getAsJsonObject("play").getAsJsonObject("treasures");
        var first = saved.getAsJsonArray("active").get(0).getAsJsonObject();
        saved.addProperty("nextId", 3);
        saved.getAsJsonArray("spent").add(first.deepCopy());
        assertThat(MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                        .error())
                .isPresent();
        saved.getAsJsonArray("spent").remove(0);
        saved.addProperty("nextId", 2);
        first.addProperty("resource", 19);
        assertThat(MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                        .error())
                .isPresent();
    }

    @Test
    void noMoreThanTheMapObjectBudgetOfIdsMayBeIssued() {
        var store = e.s.play().treasures();
        var reward =
                TreasureTemplate.resolve(e.s.templates(), e.s.config().rules().economy(), CACHE);
        assertThat(reward).isNotNull();
        for (int k = 0; k < TreasureStore.LIMIT; k++) {
            store.spawn(new SpawnTreasure(CACHE, k / 32, 1, k % 32), reward);
        }
        spawn(PlayerSlot.ADMIN, CACHE, 12, 1, 12);
        assertThat(e.h.results().getLast().firstReason()).isEqualTo(RejectReason.LIMIT);
        assertThat(e.h.queries().treasures()).hasSize(TreasureStore.LIMIT);
    }

    @Test
    void aMissingFloorOrOccupiedMarkerVoxelNeverAllocates() {
        var markerObstacle = dev.strategos.core.sim.nav.BlockClass.of(
                0,
                dev.strategos.core.sim.nav.BlockClass.PASSABLE | dev.strategos.core.sim.nav.BlockClass.NO_REPLACEMENT);
        short[] voxels = new short[256];
        voxels[3] = (short) (markerObstacle | dev.strategos.core.sim.nav.BlockClass.POSITION_DEPENDENT);
        var slice = new dev.strategos.core.sim.nav.VoxelSlice(1, voxels);
        assertThat(dev.strategos.core.sim.nav.VoxelSlice.decode(slice.encode()).get(0, 0, 3))
                .isEqualTo(markerObstacle);
        e.world.set(4, 1, 4, markerObstacle);
        e.world.set(5, 1, 5, dev.strategos.core.sim.nav.BlockClass.SOLID);
        e.h.publishAll(e.world);
        e.h.step();
        for (int[] p : new int[][] {{4, 1, 4}, {5, 1, 5}, {6, 7, 6}, {6, 0, 6}}) {
            spawn(PlayerSlot.ADMIN, CACHE, p[0], p[1], p[2]);
            assertThat(e.h.results().getLast().firstReason()).isEqualTo(RejectReason.BLOCKED);
        }
        spawn(PlayerSlot.ADMIN, CACHE, 10, 1, 10);
        assertThat(e.h.queries().treasures())
                .singleElement()
                .satisfies(p -> assertThat(p.id()).isOne());
    }

    @Test
    void republishingTheSamePageInvalidatesTheMarkerSupportCache() {
        spawn(PlayerSlot.ADMIN, CACHE, 3, 1, 3);
        e.world.set(4, 0, 4, dev.strategos.core.sim.nav.BlockClass.AIR);
        e.h.publishAll(e.world);
        e.h.step();
        spawn(PlayerSlot.ADMIN, CACHE, 4, 1, 4);
        assertThat(e.h.results().getLast().firstReason()).isEqualTo(RejectReason.BLOCKED);
        assertThat(e.h.queries().treasures()).hasSize(1);
    }

    private com.google.gson.JsonElement encoded() {
        return MatchSnapshotCodec.encode(JsonOps.INSTANCE, e.h.core().snapshot());
    }

    private SimHarness assertRoundTrip() {
        MatchSnapshot saved = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, encoded()), Migrations.production())
                .getOrThrow();
        var back = SimHarness.restore(
                saved, e.s.templates(), e.h.core().journal().segments().getFirst()::slice);
        assertThat(back.stateHash()).isEqualTo(e.h.stateHash());
        assertThat(back.queries().treasures()).isEqualTo(e.h.queries().treasures());
        return back;
    }
}
