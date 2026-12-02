package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.diag.MatchLog;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.replicate.BuildingMemories;
import dev.strategos.core.sim.replicate.BuildingMemory;
import dev.strategos.core.sim.vision.VisionGrid;
import dev.strategos.core.sim.vision.VisionSystem;
import dev.strategos.core.testkit.SimHarness;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

class BuildingMemoriesTest {
    private static final FactionSlot A = new FactionSlot(0);
    private static final FactionSlot B = new FactionSlot(1);
    private static final FactionSlot C = new FactionSlot(2);
    private static final TemplateId FARMSTEAD = new TemplateId("strategos:building/farmstead");
    private static final int X = 64;
    private static final int Z = 64;

    private final SimHarness h = SimHarness.builder().size(256, 256).factions(3).build();
    private final MatchState state = KernelAccess.state(h.core());
    private final BuildingMemories memory = new BuildingMemories(state.config());

    @Test
    void hiddenDestructionAndPartialRescoutRetainTheRotatedFootprint() {
        int first = create(B);
        h.step();
        sight(A, true);
        memory.run(state);
        var seen = memory.get(A).buildings().getFirst();
        assertThat(seen.spanX()).isEqualTo(5);
        assertThat(seen.spanZ()).isEqualTo(6);
        assertThat(seen.health()).isEqualTo(255);
        assertThat(memory.get(C).buildings()).isEmpty();

        state.buildings().remove(first);
        h.step();
        grid(A).clearCounts();
        memory.run(state);
        assertThat(memory.get(A).buildings()).containsExactly(seen);
        assertThat(grid(A).isExplored(VisionGrid.cellOf(X), VisionGrid.cellOf(Z)))
                .isTrue();

        h.step();
        sight(A, false);
        memory.run(state);
        assertThat(memory.get(A).buildings()).containsExactly(seen);

        h.step();
        sight(A, true);
        memory.run(state);
        assertThat(memory.get(A).buildings()).isEmpty();
        assertThat(memory.get(A).cleared()).containsExactly(first);
    }

    @Test
    void hiddenCaptureAndDamageStayFrozenUntilThatViewerCanSeeThem() {
        int handle = create(B);
        h.step();
        sight(A, true);
        memory.run(state);
        var before = memory.get(A).buildings().getFirst();

        var saved = state.buildings().save(i -> null).getFirst();
        var captured = new MatchState(
                state.config(),
                state.templates(),
                new EntityStore(),
                MatchLog.forSim(state.config().id()));
        captured.setTick(state.tick() + 1);
        captured.buildings()
                .restore(
                        List.of(new BuildingStore.Saved(
                                saved.generation(),
                                saved.alive(),
                                saved.template(),
                                C.value(),
                                saved.anchorX(),
                                saved.anchorZ(),
                                saved.rotation(),
                                saved.baseY(),
                                saved.state(),
                                saved.progress(),
                                state.buildingMaxHp(handle) / 2,
                                saved.site(),
                                saved.production(),
                                saved.rally(),
                                saved.field(),
                                saved.stage())),
                        ignored -> -1);
        var vision = new VisionSystem(captured.config());
        captured.setVisionSystem(vision);
        vision.rebuild(captured);
        VisionGrid grid = vision.grid(A.value());
        grid.clearCounts();
        memory.run(captured);
        assertThat(memory.get(A).buildings()).containsExactly(before);

        captured.setTick(captured.tick() + 1);
        sight(grid, true);
        memory.run(captured);
        var after = memory.get(A).buildings().getFirst();
        assertThat(after.owner()).isEqualTo(C.value());
        assertThat(after.health()).isEqualTo(128);
        assertThat(after.handle()).isEqualTo(handle);
    }

    @Test
    void replacementHasDistinctIdentityAndOldGhostClearsOnlyWhenItsWholeSiteIsSeen() {
        int first = create(B);
        h.step();
        sight(A, true);
        memory.run(state);
        state.buildings().remove(first);
        int replacement = create(C);
        assertThat(Handle.index(replacement)).isEqualTo(Handle.index(first));
        assertThat(replacement).isNotEqualTo(first);

        h.step();
        grid(A).clearCounts();
        memory.run(state);
        assertThat(memory.get(A).buildings())
                .extracting(BuildingMemory.Seen::handle)
                .containsExactly(first);

        h.step();
        sight(A, true);
        memory.run(state);
        assertThat(memory.get(A).buildings())
                .extracting(BuildingMemory.Seen::handle)
                .containsExactly(replacement);
        assertThat(memory.get(A).cleared()).containsExactly(first);

        var restored = new BuildingMemories(state.config());
        var snapshot = memory.save();
        restored.restore(snapshot, state.tick());
        assertThat(restored.save()).isEqualTo(snapshot);
        assertThatThrownBy(() -> restored.restore(snapshot, state.tick() - 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(restored.save()).isEqualTo(snapshot);
        assertThatThrownBy(() -> restored.restore(List.of(BuildingMemory.empty()), state.tick()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void outOfMatchOwnerAndHeightRejectTheWholeRestoredSection() {
        int handle = create(B);
        h.step();
        sight(A, true);
        memory.run(state);
        var original = memory.save();
        assertThat(original).hasSize(3);
        assertThat(original.getFirst().buildings()).isNotEmpty();

        long tick = state.tick();
        var earlierValidChange = BuildingMemory.empty()
                .observe(new BuildingMemory.Seen(handle, FARMSTEAD, B.value(), X, 4, Z, 1, 200, tick, 5, 6));
        for (var bad : List.of(
                new BuildingMemory.Seen(handle, FARMSTEAD, state.gaia(), X, 4, Z, 1, 200, tick, 5, 6),
                new BuildingMemory.Seen(
                        handle, FARMSTEAD, B.value(), X, state.config().bounds().minY() - 1, Z, 1, 200, tick, 5, 6),
                new BuildingMemory.Seen(
                        handle, FARMSTEAD, B.value(), X, state.config().bounds().maxY() + 1, Z, 1, 200, tick, 5, 6))) {
            var laterInvalid = BuildingMemory.empty().observe(bad);
            assertThatThrownBy(() ->
                            memory.restore(List.of(earlierValidChange, BuildingMemory.empty(), laterInvalid), tick))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(memory.save()).isEqualTo(original);
        }
    }

    @Test
    void sightDoesNotRememberLiveRowsOutsideTheMatchOwnerOrHeightBounds() {
        int valid = create(B);
        create(new FactionSlot(state.gaia()));
        create(B, state.config().bounds().maxY() + 1);
        sight(A, true);
        memory.run(state);
        assertThat(memory.get(A).buildings())
                .extracting(BuildingMemory.Seen::handle)
                .containsExactly(valid);
    }

    private int create(FactionSlot owner) {
        return create(owner, 4);
    }

    private int create(FactionSlot owner, int y) {
        return state.buildings()
                .create(
                        Objects.requireNonNull(state.templates().byId(FARMSTEAD))
                                .netIndex(),
                        owner.value(),
                        new Footprint(X, Z, 1, 6, 5),
                        y,
                        BuildingStore.COMPLETE,
                        1000);
    }

    private VisionGrid grid(FactionSlot viewer) {
        return Objects.requireNonNull(state.visionSystem()).grid(viewer.value());
    }

    private void sight(FactionSlot viewer, boolean whole) {
        sight(grid(viewer), whole);
    }

    private static void sight(VisionGrid grid, boolean whole) {
        grid.clearCounts();
        int x = VisionGrid.cellOf(X);
        int z = VisionGrid.cellOf(Z);
        grid.stamp(x, z, 0);
        if (whole) {
            grid.stamp(x + 1, z, 0);
            grid.stamp(x, z + 1, 0);
            grid.stamp(x + 1, z + 1, 0);
        }
    }
}
