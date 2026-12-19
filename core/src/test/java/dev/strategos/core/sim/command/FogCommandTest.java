package dev.strategos.core.sim.command;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.ai.ComputerPlayer;
import dev.strategos.core.sim.ai.HeadlessMatch;
import dev.strategos.core.sim.ai.Levels;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.testkit.SimHarness;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** FOW-01: a command cannot tell a hidden enemy from a handle that never existed. */
class FogCommandTest {
    @ParameterizedTest
    @CsvSource({
        "true, " + Levels.TOP + ", NOT_OWNER",
        "false, " + Levels.TOP + ", UNKNOWN_TARGET",
        "true, hard, UNKNOWN_TARGET"
    })
    void aiVisionFollowsThePrimaryFactionEvenForItsSecondController(
            boolean aiVision, String level, RejectReason expected) {
        var match = SimHarness.builder()
                .size(128, 128)
                .factions(2)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, false, aiVision)))
                .build();
        var second = new PlayerSlot(2);
        var ours = new FactionSlot(0);
        var enemy = new FactionSlot(1);
        var seats = DiplomacyState.identity(2).bind(second, ours).lockTeams();
        match.schedule(1, new DiplomacySetup(seats.snapshot()));
        match.submit(PlayerSlot.ADMIN, new SpawnBuilding(new TemplateId("strategos:building/house"), enemy, 96, 96, 0));
        int unit = match.spawn(enemy, new Vec2d(90, 90), 1, 0)[0];
        var kernel = KernelAccess.state(match.core());
        int house = kernel.buildings().handles()[0];
        assertThat(Ownership.check(second, unit, kernel)).isEqualTo(RejectReason.UNKNOWN_TARGET);
        assertThat(Ownership.building(second, house, kernel)).isEqualTo(RejectReason.UNKNOWN_TARGET);

        String script = Levels.resolve(HeadlessMatch.read("ai/skirmish.json"), level);
        kernel.aiSlots().set(0, new ComputerPlayer(0, Levels.PROFILE, script));
        assertThat(Ownership.check(second, unit, kernel)).isEqualTo(expected);
        assertThat(Ownership.building(second, house, kernel)).isEqualTo(expected);
    }

    @Test
    void hiddenIsUnknownTargetVisibleIsNotOwner() {
        var h = SimHarness.builder().size(384, 384).factions(2).build();
        MatchState state = KernelAccess.state(h.core());
        h.spawn(new FactionSlot(0), new Vec2d(50, 50), 2, 2.0);
        int enemy = h.spawn(new FactionSlot(1), new Vec2d(300, 300), 1, 0.0)[0];
        PlayerSlot player = new PlayerSlot(0);

        assertThat(Ownership.check(player, enemy, state)).isEqualTo(RejectReason.UNKNOWN_TARGET);

        int i = Handle.index(enemy);
        state.motion().set(i, 54, state.motion().y(i), 50, 0);
        h.step();

        assertThat(Ownership.check(player, enemy, state)).isEqualTo(RejectReason.NOT_OWNER);
        state.motion().set(i, 300, state.motion().y(i), 300, 0);
        for (int k = 0; k < 11; k++) {
            h.step();
        }
        assertThat(Ownership.check(PlayerSlot.ADMIN, enemy, state)).isNull();
    }
}
