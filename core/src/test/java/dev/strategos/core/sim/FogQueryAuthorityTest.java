package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.Capture;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.ScoutKnowledge;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.replicate.BuildingMemory;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import org.junit.jupiter.api.Test;

/** Public faction queries are not an AI omniscience or implicit observer channel. */
class FogQueryAuthorityTest {
    private static SimHarness scene(boolean revealed) {
        var rules = MatchRules.DEFAULTS.withPlay(new PlayRules(PlayRules.Victory.NONE, revealed, false, true));
        var h = SimHarness.builder()
                .size(128, 128)
                .factions(2)
                .yBand(0, 31, 1)
                .rules(rules)
                .build();
        h.publishAll(VoxelFixtures.flat(128, 128, 32, 1));
        h.schedule(
                1,
                new DiplomacySetup(new DiplomacyState(2)
                        .bind(new PlayerSlot(0), new FactionSlot(0))
                        .bind(new PlayerSlot(1), new FactionSlot(1))
                        .lockTeams()
                        .snapshot()));
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/civic_centre"), new FactionSlot(1), 96, 96, 0));
        h.spawn(new FactionSlot(0), new Vec2d(8.5, 8.5), 1, 0);
        h.runTicks(2);
        return h;
    }

    private static BuildingView enemyBuilding(SimHarness h) {
        return h.core().queries().buildings().stream()
                .filter(b -> b.faction() == 1)
                .findFirst()
                .orElseThrow();
    }

    @Test
    void aiVisionFlagDoesNotGrantHumansHiddenUnitOrBuildingSight() {
        var h = scene(false);
        int hidden = h.spawn(new FactionSlot(1), new Vec2d(100.5, 100.5), 1, 0)[0];
        assertThat(h.core().queries().visibleUnit(0, hidden)).isFalse();
        assertThat(h.core().queries().visibleBuilding(0, enemyBuilding(h))).isFalse();
        var ai = new AiView(
                h.core().queries(), 0, new AiBudget(AiBudget.CAP), (faction, wave) -> 0, BuildingMemory.empty(), true);
        assertThat(ai.enemyUnits()).extracting(ScoutKnowledge.Target::handle).contains(hidden);
        assertThat(ai.enemyBuildings())
                .extracting(BuildingView::handle)
                .contains(enemyBuilding(h).handle());
    }

    @Test
    void aiVisionFlagDoesNotBypassHumanBuildingTargetValidation() {
        var h = scene(false);
        int own = h.spawn(new FactionSlot(0), new Vec2d(10.5, 8.5), 1, 0)[0];
        h.submit(
                new PlayerSlot(0),
                Attack.replace(UnitSet.of(own), enemyBuilding(h).handle()));
        h.step();
        assertThat(h.results().getLast().firstReason()).isEqualTo(RejectReason.UNKNOWN_TARGET);

        h.submit(
                new PlayerSlot(0), new Capture(UnitSet.of(own), enemyBuilding(h).handle()));
        h.step();
        assertThat(h.results().getLast().firstReason()).isEqualTo(RejectReason.UNKNOWN_TARGET);
    }

    @Test
    void invalidFactionsAreNotImplicitObserversEvenOnRevealedMaps() {
        var h = scene(true);
        int unit = h.spawn(new FactionSlot(1), new Vec2d(100.5, 100.5), 1, 0)[0];
        for (int faction : new int[] {-1, 2, 16}) {
            assertThat(h.core().queries().visibleUnit(faction, unit)).isFalse();
            assertThat(h.core().queries().explored(faction, 8, 8)).isFalse();
            assertThat(h.core().queries().visibleBuilding(faction, enemyBuilding(h)))
                    .isFalse();
        }
        assertThat(h.core().queries().visibleUnit(0, unit)).isTrue();
        assertThat(h.core().queries().explored(0, Double.NaN, 8)).isFalse();
        assertThat(h.core().queries().explored(0, -1, 8)).isFalse();
        assertThat(h.core().queries().visibleBuilding(0, enemyBuilding(h))).isTrue();
    }
}
