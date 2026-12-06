package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.SetAi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.ai.ComputerPlayer;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.ArmyRecord;
import dev.strategos.core.sim.ai.board.BaseRecord;
import dev.strategos.core.sim.ai.board.JobCursor;
import dev.strategos.core.sim.ai.board.PlanRecord;
import dev.strategos.core.sim.ai.board.RequestRecord;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.testkit.Seeds;
import dev.strategos.core.testkit.SimHarness;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** M11 T5 (AI-10): the planner's state is saved only when non-empty and hashed only when non-empty. */
class AiStatePersistenceTest {
    private static final String SCRIPT = "{\"maxWorkers\":0,\"ratio\":{},\"build\":[],\"housingMargin\":0,"
            + "\"soldierQueue\":0,\"attack\":{\"first\":100000,\"every\":100000,\"min\":4,\"muster\":24,"
            + "\"announce\":30},\"sites\":[]}";

    private static AiState.Saved sample() {
        List<Integer> units = List.of(11, 12, 13);
        return new AiState.Saved(
                List.of(new BaseRecord(1, 41, 8, 9, 100), new BaseRecord(3, 42, 20, 21, 900)),
                List.of(new PlanRecord(1, 2, 3, 40, 50, 30, 35, 600, 7_000, units, 800)),
                List.of(new ArmyRecord(1, 4, 5, 6_000, units)),
                List.of(new RequestRecord(2, 1, 3, "strategos:building/house", 1, 10, 5_000, 20)),
                List.of(new JobCursor(1, 77, 5, 0)));
    }

    private static MatchState inject(SimHarness h, AiState.Saved plans) {
        MatchState s = KernelAccess.state(h.core());
        s.aiSlots().get(0).state().restore(plans);
        return s;
    }

    private static SimHarness aiMatch() {
        SimHarness h = SimHarness.builder().seed(Seeds.first("m0-200")).build();
        h.spawn(new FactionSlot(0), new Vec2d(8, 8), 6, 3.0);
        h.spawn(new FactionSlot(1), new Vec2d(24, 24), 6, 3.0);
        h.submit(PlayerSlot.ADMIN, new SetAi(new FactionSlot(0), "t", SCRIPT));
        h.runTicks(5);
        return h;
    }

    private static MatchSnapshot roundTrip(MatchSnapshot saved) {
        return MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, MatchSnapshotCodec.encode(JsonOps.INSTANCE, saved)),
                        Migrations.production())
                .getOrThrow();
    }

    private static JsonObject computer(MatchSnapshot snapshot) {
        return MatchSnapshotCodec.encode(JsonOps.INSTANCE, snapshot)
                .getAsJsonObject()
                .getAsJsonObject("play")
                .getAsJsonArray("ai")
                .get(0)
                .getAsJsonObject();
    }

    @Test
    void anEmptyStateWritesNoPlansFieldAndANonEmptyOneRoundTrips() {
        SimHarness h = aiMatch();
        assertThat(computer(h.core().snapshot()).has("plans")).isFalse();
        inject(h, sample());
        MatchSnapshot snapshot = h.core().snapshot();
        assertThat(computer(snapshot).has("plans")).isTrue();
        assertThat(roundTrip(snapshot).play().ai().get(0).plans()).isEqualTo(sample());
    }

    @Test
    void anArmysAgeAndFoesRoundTripAndAnOldArmyDecodesWithNone() {
        SimHarness h = aiMatch();
        List<Integer> units = List.of(11, 12, 13);
        ArmyRecord aged = new ArmyRecord(2, 4, 5, 6_000, units, 900, 1_000, List.of(31, 32));
        AiState.Saved withAge = new AiState.Saved(
                List.of(), List.of(), List.of(new ArmyRecord(1, 4, 5, 6_000, units), aged), List.of(), List.of());
        inject(h, withAge);
        MatchSnapshot snapshot = h.core().snapshot();
        assertThat(roundTrip(snapshot).play().ai().get(0).plans()).isEqualTo(withAge);

        JsonObject json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, snapshot).getAsJsonObject();
        JsonObject plans = json.getAsJsonObject("play")
                .getAsJsonArray("ai")
                .get(0)
                .getAsJsonObject()
                .getAsJsonObject("plans");
        for (var army : plans.getAsJsonArray("armies")) {
            JsonObject o = army.getAsJsonObject();
            o.remove("since"); // a save from before the armies were kept by age
            o.remove("seen");
            o.remove("foes");
        }
        var old = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        assertThat(old.play().ai().get(0).plans().armies().get(1)).isEqualTo(new ArmyRecord(2, 4, 5, 6_000, units));
    }

    @Test
    void anOversizedListFailsDecodingWithAClearMessage() {
        SimHarness h = aiMatch();
        List<BaseRecord> nine = new ArrayList<>();
        for (int k = 0; k <= AiState.MAX_BASES; k++) {
            nine.add(new BaseRecord(k, k, 0, 0, 0));
        }
        MatchSnapshot snapshot = h.core().snapshot();
        JsonObject json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, snapshot).getAsJsonObject();
        JsonObject slot =
                json.getAsJsonObject("play").getAsJsonArray("ai").get(0).getAsJsonObject();
        JsonObject plans = new JsonObject();
        com.google.gson.JsonArray bases = new com.google.gson.JsonArray();
        for (BaseRecord b : nine) {
            JsonObject o = new JsonObject();
            o.addProperty("id", b.id());
            o.addProperty("centre", 0);
            o.addProperty("x", 0);
            o.addProperty("z", 0);
            o.addProperty("founded", 0);
            bases.add(o);
        }
        plans.add("bases", bases);
        slot.add("plans", plans);
        var result = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production());
        assertThat(result.error()).isPresent();
        assertThat(result.error().get().message()).contains("8");
    }

    @Test
    void anEmptyStateLeavesTheSlotsHashAsItWas() {
        AiSlots slots = new AiSlots();
        ComputerPlayer p = new ComputerPlayer(0, "t", SCRIPT);
        slots.set(0, p);
        long expected = 17;
        expected = Hasher.mix(expected, 0);
        expected = Hasher.mix(expected, "t".hashCode());
        expected = Hasher.mix(expected, SCRIPT.hashCode());
        for (long v : p.memory().copy()) {
            expected = Hasher.mix(expected, v);
        }
        expected = Hasher.mix(expected, 0L); // the wake mask
        assertThat(slots.mix(17)).isEqualTo(expected);
        p.state().restore(sample());
        assertThat(slots.mix(17)).isNotEqualTo(expected);
        p.state().restore(AiState.Saved.EMPTY);
        assertThat(slots.mix(17)).isEqualTo(expected);
    }

    @Test
    void aMatchSavedMidRunWithAStateContinuesToTheLiveHashes() {
        SimHarness live = aiMatch();
        long before = live.stateHash();
        inject(live, sample());
        assertThat(live.stateHash()).as("the state is hashed").isNotEqualTo(before);
        SimHarness restored = SimHarness.restore(roundTrip(live.core().snapshot()), TemplateSet.builtin());
        assertThat(KernelAccess.state(restored.core()).aiSlots().get(0).state().save())
                .isEqualTo(sample());
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
        for (int t = 0; t < 200; t++) {
            live.step();
            restored.step();
            assertThat(restored.stateHash()).as("tick %d", live.tick()).isEqualTo(live.stateHash());
        }
    }
}
