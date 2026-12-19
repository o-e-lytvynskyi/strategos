package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.Request;
import dev.strategos.core.sim.ai.board.Treasury;
import dev.strategos.core.sim.civ.RuleCatalogue;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

class ScriptedPlacementTest {
    private static SimHarness selfBuildingMatch() {
        var templates = AiHintsTest.variant("""
            {"construction":{"id":"self","params":{"rate":1}}}
            """);
        var h = SimHarness.builder()
                .templates(templates)
                .civs(List.of(AiHintsTest.VARIANT, CivId.DEFAULT))
                .size(64, 64)
                .yBand(0, 31, 1)
                .build();
        h.publishAll(VoxelFixtures.flat(64, 64, 32, 1));
        var faction = new FactionSlot(0);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(BattleBotTest.CENTRE, faction, 8, 8, 0));
        h.submit(PlayerSlot.ADMIN, new Grant(faction, "wood", 1000));
        h.step();
        return h;
    }

    private static StrategyScript nearbySites() {
        return StrategyScript.parse("""
            {"maxWorkers":0,"ratio":{},"build":[],"housingMargin":0,"soldierQueue":0,
             "attack":{"first":100000,"every":100000,"min":4,"muster":24,"announce":30},
             "sites":[[10,0],[0,10]]}
            """);
    }

    @Test
    void onlyLegacyReplayAdvancesTheScriptForAnUnseenSelfBuildingSite() {
        var h = selfBuildingMatch();
        var templates = h.queries().templates();
        var snapshot = h.core().snapshot();
        var segment = h.core().journal().segments().getLast();
        var script = nearbySites();
        var house = new TemplateId("strategos:building/house");
        for (boolean legacy : List.of(false, true)) {
            var core = MatchCore.restoreReplay(
                    snapshot, templates, RuleCatalogue.DEFAULT, CorePorts.of(() -> 0L), segment::slice, legacy);
            Objects.requireNonNull(core.vision()).grid(0).clearCounts();
            var memory = new AiMemory();
            var budget = new AiBudget(AiBudget.CAP);
            var view = new AiView(core.queries(), 0, budget);
            var board = Blackboard.of(script, memory, view);
            var placement = new Placement(script, memory, board);
            var request = new Request(0, Treasury.HOUSE, 1, house.value(), board.price(house));
            var commands = new ArrayList<Command>();
            var base = Objects.requireNonNull(Base.of(view));
            placement.place(view, budget, commands::add, base, 0, house, "", request);
            if (legacy) {
                assertThat(commands).singleElement().isInstanceOf(PlaceBuilding.class);
            } else {
                assertThat(commands).isEmpty();
            }
            assertThat(memory.get(Slots.SITE)).isEqualTo(legacy ? 1 : 0);
            assertThat(memory.get(Slots.PLACED)).isEqualTo(legacy ? view.tick() + 1 : 0);
        }
    }

    @Test
    void aSelfBuildingSiteWaitsForSightWithoutAdvancingTheScript() {
        var h = selfBuildingMatch();
        var script = nearbySites();
        var memory = new AiMemory();
        var budget = new AiBudget(AiBudget.CAP);
        var view = new AiView(h.queries(), 0, budget);
        var base = Objects.requireNonNull(Base.of(view));
        var board = Blackboard.of(script, memory, view);
        var placement = new Placement(script, memory, board);
        var house = new TemplateId("strategos:building/house");
        var request = new Request(0, Treasury.HOUSE, 1, house.value(), board.price(house));
        var commands = new ArrayList<Command>();
        var grid = Objects.requireNonNull(h.core().vision()).grid(0);
        grid.clearCounts();
        placement.place(view, budget, commands::add, base, 0, house, "", request);
        assertThat(commands).isEmpty();
        assertThat(memory.get(Slots.SITE)).isZero();
        assertThat(memory.get(Slots.PLACED)).isZero();

        grid.revealAll();
        placement.place(view, budget, commands::add, base, 0, house, "", request);
        assertThat(memory.get(Slots.SITE)).isOne();
        assertThat(memory.get(Slots.PLACED)).isEqualTo(view.tick() + 1);
        assertThat(commands).singleElement().isInstanceOf(PlaceBuilding.class);
        var command = (PlaceBuilding) commands.getFirst();
        assertThat(command.x()).isGreaterThan((int) base.x());
        h.submit(new PlayerSlot(0), command);
        h.step();
        assertThat(h.queries().buildings())
                .anyMatch(building -> building.template().equals(house));
    }

    @Test
    void visibleOffLandSiteIsSkippedAndTheNextSiteIsTried() {
        var templates = AiHintsTest.variant("""
            {"construction":{"id":"self","params":{"rate":1}}}
            """);
        var h = SimHarness.builder()
                .templates(templates)
                .civs(List.of(AiHintsTest.VARIANT, CivId.DEFAULT))
                .size(128, 128)
                .yBand(0, 31, 1)
                .build();
        h.publishAll(VoxelFixtures.flat(128, 128, 32, 1));
        var faction = new FactionSlot(0);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(BattleBotTest.CENTRE, faction, 8, 8, 0));
        h.submit(PlayerSlot.ADMIN, new Grant(faction, "wood", 1000));
        h.runTicks(2);
        var script = StrategyScript.parse("""
            {"maxWorkers":0,"ratio":{},"build":[],"housingMargin":0,"soldierQueue":0,
             "attack":{"first":100000,"every":100000,"min":4,"muster":24,"announce":30},
             "sites":[[80,0],[0,10]]}
            """);
        var memory = new AiMemory();
        var budget = new AiBudget(AiBudget.CAP);
        var view = new AiView(h.queries(), 0, budget);
        var base = Objects.requireNonNull(Base.of(view));
        var board = Blackboard.of(script, memory, view);
        var placement = new Placement(script, memory, board);
        var house = new TemplateId("strategos:building/house");
        var request = new Request(0, Treasury.HOUSE, 1, house.value(), board.price(house));
        var commands = new ArrayList<Command>();
        Objects.requireNonNull(h.core().vision()).grid(0).revealAll();
        var houseTemplate = Objects.requireNonNull(templates.byId(house));
        var blueprint = Objects.requireNonNull(templates.blueprint(houseTemplate.netIndex()));
        int x = (int) Math.floor(base.x() + base.mirror() * 80) - blueprint.sizeX() / 2;
        int z = (int) Math.floor(base.z()) - blueprint.sizeZ() / 2;
        assertThat(view.placementRefusal(house, x, z)).isEqualTo("TERRITORY");

        placement.place(view, budget, commands::add, base, 0, house, "", request);
        assertThat(commands).isEmpty();
        assertThat(memory.get(Slots.SITE)).isOne();
        assertThat(memory.get(Slots.PLACED)).isEqualTo(view.tick() + 1);

        placement.place(view, budget, commands::add, base, 0, house, "", request);
        assertThat(memory.get(Slots.SITE)).isEqualTo(2);
        assertThat(commands).singleElement().isInstanceOf(PlaceBuilding.class);
        var command = (PlaceBuilding) commands.getFirst();
        assertThat(command.z()).isGreaterThan((int) base.z());
    }
}
