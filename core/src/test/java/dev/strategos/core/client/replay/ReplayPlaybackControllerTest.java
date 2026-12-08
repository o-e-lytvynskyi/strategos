package dev.strategos.core.client.replay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.client.model.ClientMatchModel;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnDeposit;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.civ.RuleCatalogue;
import dev.strategos.core.sim.journal.JournalPlayback;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import org.junit.jupiter.api.Test;

class ReplayPlaybackControllerTest {
    @Test
    void playsAtEachSpeedAndPausesOnTheLastRecordedTick() {
        var h = SimHarness.builder().build();
        h.runTicks(42);
        ReplayPlaybackController controller = controller(h);
        controller.advanceTicks(10);
        assertThat(controller.bar().currentTick()).isZero();
        controller.togglePause();
        controller.advanceTicks(2);
        assertThat(controller.bar().currentTick()).isEqualTo(2);
        controller.setSpeed(2);
        controller.advanceTicks(2);
        assertThat(controller.bar().currentTick()).isEqualTo(6);
        controller.setSpeed(4);
        controller.advanceTicks(2);
        assertThat(controller.bar().currentTick()).isEqualTo(14);
        controller.advanceTicks(Integer.MAX_VALUE);
        assertThat(controller.bar().currentTick()).isEqualTo(42);
        controller.togglePause();
        assertThat(controller.bar().paused()).isTrue();
        assertThatThrownBy(() -> controller.setSpeed(3)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.advanceTicks(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void seeksInBothDirectionsAndClearsTheOldOmniscientProjection() {
        var h = SimHarness.builder().size(64, 64).yBand(0, 31, 1).build();
        h.publishAll(VoxelFixtures.flat(64, 64, 32, 1));
        h.spawn(new FactionSlot(0), new Vec2d(6, 6), 2, 1);
        h.spawn(new FactionSlot(1), new Vec2d(50, 50), 2, 1);
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/civic_centre"), new FactionSlot(0), 4, 30, 0));
        h.submit(PlayerSlot.ADMIN, new SpawnDeposit(new TemplateId("strategos:building/iron_mine"), 20, 20));
        h.runTicks(1240);
        ReplayPlaybackController controller = controller(h);
        var model = new ClientMatchModel();
        controller.projectTo(model, 7);
        assertThat(model.tick()).isZero();
        assertThat(model.units()).isEmpty();
        int clears = model.clears();
        controller.stepSegment(1);
        assertThat(controller.bar().currentTick()).isEqualTo(1200);
        controller.projectTo(model, 7);
        assertThat(model.tick()).isEqualTo(1200);
        assertThat(model.clears()).isEqualTo(clears + 1);
        assertThat(model.units()).hasSize(4);
        assertThat(model.buildings()).hasSize(1);
        assertThat(model.deposits()).hasSize(1);
        assertThat(model.territory().grid()).isNotNull();
        assertThat(model.faction(0)).isNotNull();
        assertThat(model.faction(1)).isNotNull();
        assertThat(model.isVisible(0, 0)).isTrue();
        assertThat(model.isExplored(model.visionCellsX() - 1, model.visionCellsZ() - 1))
                .isTrue();

        controller.togglePause();
        controller.advanceTicks(1);
        controller.projectTo(model, 7);
        assertThat(model.tick()).isEqualTo(1201);
        controller.stepSegment(0);
        assertThat(controller.bar().currentTick()).isEqualTo(1201);
        assertThat(model.clears()).isEqualTo(clears + 1);
        controller.seekFraction(0);
        controller.projectTo(model, 7);
        assertThat(model.tick()).isZero();
        assertThat(model.units()).isEmpty();
        assertThat(model.buildings()).isEmpty();
        assertThat(model.deposits()).isEmpty();
        assertThat(model.territory().grid()).isNull();
        assertThat(model.clears()).isEqualTo(clears + 2);
    }

    private static ReplayPlaybackController controller(SimHarness h) {
        return new ReplayPlaybackController(
                new JournalPlayback(h.core().journal(), TemplateSet.builtin(), RuleCatalogue.DEFAULT));
    }
}
