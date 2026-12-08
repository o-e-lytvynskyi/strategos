package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.vision.VisionGrid;
import dev.strategos.core.testkit.SimHarness;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

class ReceivedExplorationPersistenceTest {
    private static final FactionSlot A = new FactionSlot(0);
    private static final FactionSlot B = new FactionSlot(1);
    private static final int ALLIED_CELL = VisionGrid.cellOf(120);

    private static SimHarness exploredWithAnAlly() {
        SimHarness h = SimHarness.builder().size(192, 192).factions(2).build();
        h.schedule(
                1,
                new DiplomacySetup(
                        DiplomacyState.identity(2).withTeam(B, 0).lockTeams().snapshot()));
        h.spawn(A, new Vec2d(36, 36), 1, 0);
        h.spawn(B, new Vec2d(120, 120), 1, 0);
        return h;
    }

    private static JsonObject encode(SimHarness h) {
        return MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot()).getAsJsonObject();
    }

    private static SimHarness restore(JsonObject json) {
        MatchSnapshot snapshot = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        return SimHarness.restore(snapshot, TemplateSet.builtin());
    }

    @Test
    void lostAllyExplorationSurvivesSaveAndAffectsTheHash() {
        SimHarness h = exploredWithAnAlly();
        MatchStateIo.restoreDiplomacy(
                KernelAccess.state(h.core()), DiplomacyState.identity(2).lockTeams());
        h.step();
        long retained = h.stateHash();
        var restored = restore(encode(h));
        var grid = Objects.requireNonNull(restored.core().vision()).grid(A.value());
        assertThat(grid.count(ALLIED_CELL, ALLIED_CELL)).isZero();
        assertThat(grid.isExplored(ALLIED_CELL, ALLIED_CELL)).isTrue();
        assertThat(restored.stateHash()).isEqualTo(retained);
        Objects.requireNonNull(h.core().vision()).restoreReceived(List.of());
        assertThat(h.stateHash()).isNotEqualTo(retained);
    }

    @Test
    void schemaEightIgnoresFutureFogAndDoesNotCreateHistoryAtRestore() {
        SimHarness h = exploredWithAnAlly();
        Objects.requireNonNull(h.core().vision()).restoreReceived(List.of());
        long legacyHash = h.stateHash();
        JsonObject legacy = encode(h);
        legacy.addProperty("v", 8);
        legacy.getAsJsonObject("play").addProperty("fog", "unknown historical field");

        SimHarness restored = restore(legacy);
        var vision = Objects.requireNonNull(restored.core().vision());
        assertThat(vision.saveReceived()).isEmpty();
        assertThat(vision.grid(A.value()).isExplored(ALLIED_CELL, ALLIED_CELL)).isTrue();
        assertThat(restored.stateHash()).isEqualTo(legacyHash);
        restored.step();
        assertThat(vision.saveReceived()).isNotEmpty();
    }

    @Test
    void malformedCurrentFogDoesNotDecode() {
        JsonObject snapshot = encode(exploredWithAnAlly());
        JsonObject fog = new JsonObject();
        JsonArray tooShort = new JsonArray();
        tooShort.add(1);
        fog.add("received", tooShort);
        snapshot.getAsJsonObject("play").add("fog", fog);
        assertThat(MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, snapshot), Migrations.production())
                        .error())
                .isPresent();
    }
}
