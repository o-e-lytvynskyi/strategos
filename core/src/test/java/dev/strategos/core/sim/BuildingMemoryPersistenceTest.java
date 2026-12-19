package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.replicate.BuildingMemory;
import dev.strategos.core.testkit.SimHarness;
import java.util.List;
import org.junit.jupiter.api.Test;

class BuildingMemoryPersistenceTest {
    private static final FactionSlot A = new FactionSlot(0);
    private static final FactionSlot B = new FactionSlot(1);
    private static final TemplateId HOUSE = new TemplateId("strategos:building/house");

    @Test
    void continuousSightOnlyAdvancesTheRememberedTickWhenAnObservedValueChanges() {
        var h = SimHarness.builder().size(128, 128).factions(2).build();
        h.spawn(A, new Vec2d(60, 64), 1, 0);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, B, 64, 64, 0));
        h.step();
        var first = h.core().buildingMemory(A).buildings().getFirst();
        h.runTicks(2);
        assertThat(h.core().buildingMemory(A).buildings()).containsExactly(first);

        KernelAccess.state(h.core()).buildings().setDamage(first.handle(), 100);
        h.step();
        var changed = h.core().buildingMemory(A).buildings().getFirst();
        assertThat(changed.health()).isLessThan(first.health());
        assertThat(changed.tick()).isEqualTo(h.tick()).isGreaterThan(first.tick());
    }

    @Test
    void unseenDestructionSurvivesSaveAndItsMemoryContributesToTheHash() {
        SimHarness original = withUnseenDestruction();
        BuildingMemory memory = original.core().buildingMemory(A);
        assertThat(memory.buildings()).hasSize(1);
        assertThat(original.core().queries().buildings()).isEmpty();

        SimHarness restored = restore(encode(original));
        assertThat(restored.core().buildingMemory(A)).isEqualTo(memory);
        assertThat(restored.stateHash()).isEqualTo(original.stateHash());
        KernelAccess.state(restored.core()).buildingMemories().restore(List.of(), restored.tick());
        assertThat(restored.stateHash()).isNotEqualTo(original.stateHash());
    }

    @Test
    void schemaEightDropsUnknownMemoriesAndRetainsTheLegacyHashAtRestore() {
        SimHarness h = withUnseenDestruction();
        JsonObject old = encode(h);
        old.addProperty("v", 8);
        KernelAccess.state(h.core()).buildingMemories().restore(List.of(), h.tick());

        SimHarness restored = restore(old);
        assertThat(restored.core().buildingMemory(A)).isEqualTo(BuildingMemory.empty());
        assertThat(restored.stateHash()).isEqualTo(h.stateHash());
    }

    @Test
    void malformedFutureOrOutsideMemoriesAreRejectedAtDecode() {
        SimHarness h = withUnseenDestruction();
        JsonObject baseline = encode(h);

        JsonObject malformed = baseline.deepCopy();
        JsonArray shortList = new JsonArray();
        shortList.add(rows(malformed).get(0));
        malformed.getAsJsonObject("play").getAsJsonObject("fog").add("memories", shortList);
        assertRejected(malformed);

        JsonObject future = baseline.deepCopy();
        rows(future).get(0).getAsJsonObject().addProperty("updatedAt", h.tick() + 1);
        assertRejected(future);

        JsonObject outside = baseline.deepCopy();
        var entry = rows(outside)
                .get(0)
                .getAsJsonObject()
                .getAsJsonArray("buildings")
                .get(0)
                .getAsJsonObject();
        entry.addProperty("x", 255);
        assertRejected(outside);
        entry.addProperty("x", 64);
        entry.addProperty("owner", 2);
        assertRejected(outside);
        entry.addProperty("owner", 1);
        entry.addProperty("y", Integer.MAX_VALUE);
        assertRejected(outside);
    }

    private static SimHarness withUnseenDestruction() {
        SimHarness h = SimHarness.builder().size(256, 256).factions(2).build();
        int viewer = h.spawn(A, new Vec2d(60, 64), 1, 0)[0];
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, B, 64, 64, 0));
        h.step();
        MatchState state = KernelAccess.state(h.core());
        int house = state.buildings().handles()[0];
        var unit = h.core().queries().unit(viewer);
        assertThat(unit).isNotNull();
        int index = dev.strategos.core.shared.Handle.index(viewer);
        state.motion().set(index, 200, state.motion().y(index), 200, 0);
        state.buildings().remove(house);
        h.step();
        return h;
    }

    private static JsonObject encode(SimHarness h) {
        return MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot()).getAsJsonObject();
    }

    private static JsonArray rows(JsonObject document) {
        return document.getAsJsonObject("play").getAsJsonObject("fog").getAsJsonArray("memories");
    }

    private static SimHarness restore(JsonObject json) {
        var snapshot = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        return SimHarness.restore(snapshot, TemplateSet.builtin());
    }

    private static void assertRejected(JsonObject json) {
        assertThat(MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                        .error())
                .isPresent();
    }
}
