package dev.strategos.core.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import java.util.List;
import org.junit.jupiter.api.Test;

final class GeneratedMultiplayerSceneTest {
    private static final int[] FOOTPRINT = {1 << 16 | 3, 1 << 16 | 4, 2 << 16 | 3, 2 << 16 | 4};

    @Test
    void requiresAnEligibleLevelSurfaceAtEveryFootprintColumn() {
        assertThat(GeneratedMultiplayerScene.flatFootprint(FOOTPRINT, cell -> 13 * 16))
                .isTrue();
        assertThat(GeneratedMultiplayerScene.flatFootprint(
                        FOOTPRINT, cell -> cell == FOOTPRINT[3] ? 14 * 16 : 13 * 16))
                .isFalse();
        assertThat(GeneratedMultiplayerScene.flatFootprint(
                        FOOTPRINT, cell -> cell == FOOTPRINT[0] ? -1 : 13 * 16))
                .isFalse();
        assertThat(GeneratedMultiplayerScene.flatFootprint(new int[0], cell -> 13 * 16))
                .isFalse();
    }

    @Test
    void aCombatLossCanRecoverOnTheFirstTickAfterScheduledRefill() {
        var proof = new GeneratedMultiplayerScene.PopulationRecovery(150);
        for (int tick = 101; tick <= 105; tick++) {
            proof.observe(tick, 149, 149, 150, true);
        }
        assertThat(proof.pending()).isTrue();
        proof.observe(106, 150, 150, 150, false);
        assertThat(proof.sustained()).isTrue();
        assertThat(proof.samples()).isEqualTo(5);
        assertThat(proof.longestDeficit()).isEqualTo(5);
    }

    @Test
    void trainingReservationsCannotHideALivingUnitDeficitPastTheDeadline() {
        var proof = new GeneratedMultiplayerScene.PopulationRecovery(300);
        proof.observe(105, 299, 300, 300, true);
        proof.observe(106, 299, 300, 300, false);
        proof.observe(107, 300, 300, 300, false);
        assertThat(proof.sustained()).isFalse();
        assertThat(proof.missedDeadlines()).isEqualTo(1);
    }

    @Test
    void overshootOrChangedCapInvalidatesAnOtherwiseFullCohort() {
        var proof = new GeneratedMultiplayerScene.PopulationRecovery(150);
        proof.observe(100, 150, 150, 151, true);
        proof.observe(101, 151, 151, 150, true);
        assertThat(proof.sustained()).isFalse();
        assertThat(proof.overshootTicks()).isEqualTo(1);
        assertThat(proof.wrongCapTicks()).isEqualTo(1);
    }

    @Test
    void countsOnlyUnitsThatActuallyReceivedTravelOrders() {
        var target = new Vec2d(80, 80);
        var attack = new CommandEnvelope(PlayerSlot.ADMIN, 1, 10,
                AttackMove.replace(UnitSet.of(101, 102, 103), target));
        var partial = new CommandResult(
                attack, "attack_move", CommandOutcome.PARTIAL, 2, 1, RejectReason.NOT_PERMITTED, List.of());
        var rejected = new CommandResult(
                attack, "attack_move", CommandOutcome.REJECTED, 0, 3, RejectReason.NOT_PERMITTED, List.of());
        var refill = new CommandEnvelope(PlayerSlot.ADMIN, 2, 10,
                new SpawnUnits(TemplateSet.WORKER, new FactionSlot(0), target, 4, 4));
        var spawned = new CommandResult(refill, "spawn_units", CommandOutcome.ACCEPTED, 4, 0, null, List.of());

        assertThat(GeneratedMultiplayerScene.acceptedTravelOrders(partial)).isEqualTo(2);
        assertThat(GeneratedMultiplayerScene.acceptedTravelOrders(rejected)).isZero();
        assertThat(GeneratedMultiplayerScene.acceptedTravelOrders(spawned)).isZero();
    }
}
