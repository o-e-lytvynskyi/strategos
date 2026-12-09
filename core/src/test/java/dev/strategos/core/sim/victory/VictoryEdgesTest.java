package dev.strategos.core.sim.victory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.protocol.Resign;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.shared.Victory.Flag;
import dev.strategos.core.sim.CountdownCancelled;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchEnded;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * MATCH-10 (M14 T11): the branches of the victory modes {@link VictoryModesTest} leaves out — a resignation in a
 * wonder-only match, a rule change that drops the wonder condition mid-countdown, the restore refusals of
 * {@link VictoryState}, and a defeated locked ally left out of a wonder win.
 */
class VictoryEdgesTest {
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final TemplateId WONDER = new TemplateId("strategos:building/wonder");
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);
    private static final FactionSlot F2 = new FactionSlot(2);
    private static final FactionSlot F3 = new FactionSlot(3);
    private static final VictoryRules SHORT_HOLD = new VictoryRules(30, 30, 5);

    private static SimHarness match(int factions, Victory victory) {
        SimHarness h = SimHarness.builder()
                .size(128, 128)
                .yBand(0, 31, 1)
                .factions(factions)
                .rules(MatchRules.DEFAULTS.withPlay(
                        new PlayRules(victory, false, true, false, false, false, SHORT_HOLD)))
                .build();
        h.publishAll(VoxelFixtures.flat(128, 128, 32, 1));
        return h;
    }

    private static MatchState state(SimHarness h) {
        return KernelAccess.state(h.core());
    }

    private static int spawnBuilding(SimHarness h, TemplateId id, FactionSlot faction, int x, int z) {
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(id, faction, x, z, 0));
        h.step();
        int[] handles = state(h).buildings().handles();
        return handles[handles.length - 1];
    }

    @Test
    void aResignationInAWonderOnlyMatchLeavesTheOtherFactionTheWinner() {
        SimHarness h = match(2, Victory.of(Flag.WONDER));
        spawnBuilding(h, CENTRE, F0, 12, 12);
        spawnBuilding(h, CENTRE, F1, 90, 90);
        h.runTicks(5);
        assertThat(state(h).outcome().ended()).isFalse();

        h.submit(new PlayerSlot(1), new Resign(F1));
        h.step();
        assertThat(state(h).outcome().ended()).isTrue();
        assertThat(h.events(MatchEnded.class))
                .singleElement()
                .satisfies(end -> assertThat(end.winners()).containsExactly(0));
    }

    @Test
    void aRuleChangeThatDropsTheWonderConditionCancelsItsCountdown() {
        for (String to : List.of("conquest", "none")) {
            SimHarness h = match(2, Victory.of(Flag.CONQUEST, Flag.WONDER));
            spawnBuilding(h, CENTRE, F0, 12, 12);
            spawnBuilding(h, CENTRE, F1, 90, 90);
            spawnBuilding(h, WONDER, F0, 32, 12);
            assertThat(h.core().queries().countdowns()).as(to).hasSize(1);

            h.runTicks(5);
            h.submit(PlayerSlot.ADMIN, new RuleChange("victory", to));
            h.step();
            assertThat(h.events(CountdownCancelled.class))
                    .as(to)
                    .containsExactly(new CountdownCancelled(Flag.WONDER.code(), F0));
            assertThat(h.core().queries().countdowns()).as(to).isEmpty();

            h.runTicks(40);
            assertThat(state(h).outcome().ended())
                    .as(to + ": no wonder win past the old end tick")
                    .isFalse();
        }
    }

    @Test
    void restoreRefusesAHolderOutOfRangeADuplicateAndATargetThatIsNoLiveBuildingOfItsHolder() {
        SimHarness h = match(2, Victory.of(Flag.CONQUEST, Flag.WONDER));
        spawnBuilding(h, CENTRE, F0, 12, 12);
        spawnBuilding(h, CENTRE, F1, 90, 90);
        int wonder = spawnBuilding(h, WONDER, F0, 32, 12);
        BuildingStore buildings = state(h).buildings();
        int code = Flag.WONDER.code();

        VictoryState ok = new VictoryState();
        ok.restore(new VictoryState.Saved(List.of(new VictoryState.Row(code, 0, 100, wonder))), 2, buildings);
        assertThat(ok.empty()).isFalse();

        assertThatThrownBy(() -> new VictoryState()
                        .restore(
                                new VictoryState.Saved(List.of(new VictoryState.Row(code, 2, 100, Handle.NONE))),
                                2,
                                buildings))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("out of range");
        assertThatThrownBy(() -> new VictoryState()
                        .restore(
                                new VictoryState.Saved(List.of(
                                        new VictoryState.Row(code, 0, 100, Handle.NONE),
                                        new VictoryState.Row(code, 0, 120, Handle.NONE))),
                                2,
                                buildings))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate");
        assertThatThrownBy(() -> new VictoryState()
                        .restore(
                                new VictoryState.Saved(List.of(new VictoryState.Row(code, 1, 100, wonder))),
                                2,
                                buildings))
                .as("F0's wonder is no building of holder 1")
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not a live building");
    }

    @Test
    void aDefeatedLockedAllyIsLeftOutOfAWonderWin() {
        SimHarness h = match(4, Victory.of(Flag.CONQUEST, Flag.WONDER));
        DiplomacyState locked =
                DiplomacyState.identity(4).withTeam(F1, 0).withTeam(F3, 2).lockTeams();
        h.schedule(1, new DiplomacySetup(locked.snapshot()));
        spawnBuilding(h, CENTRE, F0, 10, 10);
        spawnBuilding(h, CENTRE, F1, 30, 10);
        spawnBuilding(h, CENTRE, F2, 90, 90);
        spawnBuilding(h, CENTRE, F3, 110, 90);

        h.submit(new PlayerSlot(1), new Resign(F1));
        h.step();
        assertThat(state(h).outcome().defeated(1)).isTrue();
        assertThat(state(h).outcome().ended()).isFalse();

        spawnBuilding(h, WONDER, F0, 50, 30);
        assertThat(h.core().queries().countdowns()).hasSize(1);
        h.runTicks(30);
        assertThat(state(h).outcome().ended()).isTrue();
        assertThat(h.events(MatchEnded.class))
                .singleElement()
                .satisfies(end -> assertThat(end.winners()).containsExactly(0));
    }
}
