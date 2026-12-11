package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import dev.strategos.core.client.model.ClientMatchModel;
import dev.strategos.core.content.MapObject;
import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Garrison;
import dev.strategos.core.protocol.MatchNews;
import dev.strategos.core.protocol.PickUp;
import dev.strategos.core.protocol.RelicState;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnRelics;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.shared.Victory.Flag;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.victory.RelicStore;
import dev.strategos.core.sim.victory.VictoryRules;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.gametest.net.MockViewer;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.net.payload.MatchEventPayload;
import dev.strategos.mod.server.net.payload.RelicStatePayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;

/**
 * MATCH-10 relics in a real server match (M14 T12): an infantry unit picks a relic up and garrisons it in its own
 * centre; the relic's position reaches every seated player as it goes from the ground to the carrier to the building,
 * and the relics countdown starts for them all.
 */
public final class RelicTests {
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final PlayerSlot P0 = new PlayerSlot(0);

    private RelicTests() {}

    /** MATCH-10: pick-up, deposit and the countdown, seen by two players' client views. */
    @StrategosTest(arena = "arena_flat_48", timeoutTicks = 1_200)
    public static void relicGoesFromGroundToCentreAndEveryPlayerSees(GameTestHelper h) {
        PlayRules rules = new PlayRules(Victory.of(Flag.CONQUEST, Flag.RELICS), false, true, false);
        MatchRuntime rt = MatchFixture.create(
                h, MatchFixture.options(SimHarness.DEFAULT_SEED, h).withPlay(rules));
        int matchId = rt.id().value();
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, F0, 6, 10, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(1), 34, 34, 0));
        MockViewer a = BuildingTests.seated(h, rt, "strat-rl-a", 0);
        MockViewer b = BuildingTests.seated(h, rt, "strat-rl-b", 1);
        ClientMatchModel modelA = new ClientMatchModel();
        ClientMatchModel modelB = new ClientMatchModel();
        List<MatchNews> news = new ArrayList<>();
        int[] ids = {-1, -1};

        h.startSequence()
                .thenExecute(() -> {
                    rt.submit(PlayerSlot.ADMIN, new SpawnRelics(List.of(new SpawnRelics.Cell(28, 8)), 0));
                    rt.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.INFANTRY, F0, new Vec2d(30, 10), 1, 0));
                })
                .thenWaitUntil(() -> {
                    drain(a, modelA, matchId, news);
                    drain(b, modelB, matchId, news);
                    var buildings = core(rt).queries().buildings();
                    check(
                            buildings.size() == 2
                                    && buildings.stream().allMatch(v -> v.state() == BuildingStore.COMPLETE),
                            "centres are not complete yet");
                    int[] units = core(rt).queries().unitHandlesOf(F0);
                    check(units.length == 1, "the infantry has not spawned yet");
                    check(core(rt).queries().relics().size() == 1, "the relic has not been placed yet");
                    check(
                            modelA.relics().size() == 1 && modelB.relics().size() == 1,
                            "both players did not see the relic on the ground yet");
                    check(
                            modelA.relics().getFirst().kind() == RelicState.GROUND
                                    && modelB.relics().getFirst().kind() == RelicState.GROUND,
                            "the relic is not on the ground for both players");
                    ids[0] = units[0];
                    ids[1] = buildings.stream()
                            .filter(v -> v.faction() == 0)
                            .findFirst()
                            .orElseThrow()
                            .handle();
                })
                .thenExecute(() -> rt.submit(P0, PickUp.replace(UnitSet.of(ids[0]), 0)))
                .thenWaitUntil(() -> {
                    drain(a, modelA, matchId, news);
                    drain(b, modelB, matchId, news);
                    check(
                            core(rt).queries().relics().getFirst().kind() == RelicStore.CARRIED,
                            "the unit has not picked the relic up yet");
                    check(
                            modelA.relics().getFirst().kind() == RelicState.CARRIED
                                    && modelB.relics().getFirst().kind() == RelicState.CARRIED
                                    && modelA.relics().getFirst().holder() == ids[0],
                            "the players did not see the relic carried: " + modelA.relics());
                })
                .thenExecute(() -> rt.submit(P0, new Garrison(UnitSet.of(ids[0]), ids[1])))
                .thenWaitUntil(() -> {
                    drain(a, modelA, matchId, news);
                    drain(b, modelB, matchId, news);
                    check(
                            core(rt).queries().relics().getFirst().kind() == RelicStore.HELD,
                            "the relic has not been deposited yet");
                    check(
                            modelA.relics().getFirst().kind() == RelicState.HELD
                                    && modelB.relics().getFirst().kind() == RelicState.HELD
                                    && modelA.relics().getFirst().holder() == ids[1],
                            "the players did not see the relic held: " + modelA.relics());
                    check(
                            modelA.countdowns().size() == 1
                                    && modelB.countdowns().size() == 1
                                    && modelA.countdowns().getFirst().condition() == Flag.RELICS.code(),
                            "the players did not see the relics countdown: " + modelA.countdowns());
                    check(
                            news.stream()
                                    .anyMatch(n -> n.kind() == MatchNews.COUNTDOWN_START
                                            && n.condition() == Flag.RELICS.code()),
                            "missing countdown start news");
                })
                .thenExecute(() -> {
                    a.close();
                    b.close();
                })
                .thenSucceed();
    }

    private static MatchRuntime mapMatch(
            GameTestHelper h, int lane, int size, MapPopulation population, int relicCount) {
        MatchSpace space = MapTests.startupSpace(h, lane, size);
        PlayRules rules = new PlayRules(
                Victory.RELICS, false, true, false, false, false, new VictoryRules(12_000, 12_000, relicCount));
        MatchOptions options =
                MatchOptions.gameTest(SimHarness.DEFAULT_SEED, space.minY() + 1).withPlay(rules);
        return StrategosServer.get()
                .matches()
                .create(h.getLevel(), space, options, MapTests.flatStartupMap(size, population));
    }

    /** MATCH-10: a map match whose rules name relics gets as many as the rules say through the real start. */
    @StrategosTest(batch = "relic_map_seeded", solo = true, timeoutTicks = 40_000)
    public static void mapMatchPlacesTheRulesSeededRelicsAtStart(GameTestHelper h) {
        MatchRuntime rt = mapMatch(h, 45, 33, MapPopulation.EMPTY, 3);
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "preparing"))
                .thenExecute(() -> {
                    h.assertTrue(rt.lifecycle() == MatchLifecycle.RUNNING, "launch fault: " + rt.faultMessage());
                    var relics = core(rt).queries().relics();
                    h.assertTrue(relics.size() == 3, "expected three relics, found " + relics.size());
                    h.assertTrue(
                            relics.stream().allMatch(r -> r.kind() == RelicStore.GROUND),
                            "every relic starts on the ground");
                })
                .thenSucceed();
    }

    /** MATCH-10: the map's own relic cells are used as they are, and the rules' count is not added to them. */
    @StrategosTest(batch = "relic_map_authored", solo = true, timeoutTicks = 40_000)
    public static void mapMatchPlacesTheMapsAuthoredRelics(GameTestHelper h) {
        MapPopulation population = new MapPopulation(
                List.of(),
                List.of(),
                List.of(
                        new MapObject(MapPopulation.DEFAULT_RELIC, 10, 1, 10),
                        new MapObject(MapPopulation.DEFAULT_RELIC, 20, 1, 22)));
        MatchRuntime rt = mapMatch(h, 46, 33, population, 5);
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "preparing"))
                .thenExecute(() -> {
                    h.assertTrue(rt.lifecycle() == MatchLifecycle.RUNNING, "launch fault: " + rt.faultMessage());
                    var relics = core(rt).queries().relics();
                    h.assertTrue(relics.size() == 2, "expected the two authored relics, found " + relics.size());
                    h.assertTrue(
                            relics.get(0).x() == 10.5
                                    && relics.get(0).z() == 10.5
                                    && relics.get(1).x() == 20.5
                                    && relics.get(1).z() == 22.5,
                            "the relics are not on their authored cells: " + relics);
                })
                .thenSucceed();
    }

    /** MATCH-10: a map too narrow for the margin still gets its relics, and the match starts. */
    @StrategosTest(batch = "relic_map_tiny", solo = true, timeoutTicks = 40_000)
    public static void aTinyMapStillGetsItsRelicsAndStarts(GameTestHelper h) {
        MatchRuntime rt = mapMatch(h, 47, 12, MapPopulation.EMPTY, 3);
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "preparing"))
                .thenExecute(() -> {
                    h.assertTrue(rt.lifecycle() == MatchLifecycle.RUNNING, "launch fault: " + rt.faultMessage());
                    h.assertTrue(core(rt).queries().relics().size() == 3, "a 12-column map placed no relics");
                })
                .thenSucceed();
    }

    /** MATCH-10: no valid cell for the one authored relic is no fault: the match starts without relics. */
    @StrategosTest(batch = "relic_map_blocked", solo = true, timeoutTicks = 40_000)
    public static void aRelicCellNoOneCanStandOnDoesNotFaultTheStart(GameTestHelper h) {
        MapPopulation population = new MapPopulation(
                List.of(new MapObject(MapPopulation.DEFAULT_QUARRY, 8, 1, 8)),
                List.of(),
                List.of(new MapObject(MapPopulation.DEFAULT_RELIC, 8, 2, 8)));
        MatchRuntime rt = mapMatch(h, 48, 16, population, 3);
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "preparing"))
                .thenExecute(() -> {
                    h.assertTrue(rt.lifecycle() == MatchLifecycle.RUNNING, "launch fault: " + rt.faultMessage());
                    h.assertTrue(core(rt).queries().relics().isEmpty(), "a relic was put under the deposit");
                })
                .thenSucceed();
    }

    /**
     * MATCH-10: a scenario's startup victory change to {@code conquest+relics}, on a match made with conquest alone,
     * turns the rule on and the relics are placed: the start's own relics come last, and a startup change is not
     * refused for the store being empty then.
     */
    @StrategosTest(batch = "relic_scenario_victory", solo = true, timeoutTicks = 40_000)
    public static void aScenarioVictoryWithRelicsOnAConquestMatchTurnsTheRuleOnAndPlacesThem(GameTestHelper h) {
        MatchSpace space = MapTests.startupSpace(h, 49, 33);
        PlayRules rules =
                new PlayRules(Victory.CONQUEST, false, true, false, false, false, new VictoryRules(12_000, 12_000, 3));
        MatchOptions options =
                MatchOptions.gameTest(SimHarness.DEFAULT_SEED, space.minY() + 1).withPlay(rules);
        MatchRuntime rt = StrategosServer.get()
                .matches()
                .create(h.getLevel(), space, options, MapTests.flatStartupMap(33, MapPopulation.EMPTY));
        rt.initializeDiplomacy(
                new DiplomacySetup(DiplomacyState.identity(2).lockTeams().snapshot()));
        rt.submit(PlayerSlot.ADMIN, new RuleChange("victory", "conquest+relics"));
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "preparing"))
                .thenExecute(() -> {
                    h.assertTrue(rt.lifecycle() == MatchLifecycle.RUNNING, "launch fault: " + rt.faultMessage());
                    h.assertTrue(
                            core(rt).queries().config().rules().play().victory().hasRelics(),
                            "the scenario's victory rule was refused");
                    h.assertTrue(core(rt).queries().relics().size() == 3, "the relics were not placed");
                })
                .thenSucceed();
    }

    /** MATCH-10: relics wanted by a scenario on a map where none fits is no fault: the rule is on, the store empty. */
    @StrategosTest(batch = "relic_scenario_none_fit", solo = true, timeoutTicks = 40_000)
    public static void aScenarioWithRelicsWhereNoneFitsStartsWithoutAFault(GameTestHelper h) {
        MapPopulation population = new MapPopulation(
                List.of(new MapObject(MapPopulation.DEFAULT_QUARRY, 8, 1, 8)),
                List.of(),
                List.of(new MapObject(MapPopulation.DEFAULT_RELIC, 8, 2, 8)));
        MatchSpace space = MapTests.startupSpace(h, 50, 16);
        PlayRules rules =
                new PlayRules(Victory.CONQUEST, false, true, false, false, false, new VictoryRules(12_000, 12_000, 3));
        MatchOptions options =
                MatchOptions.gameTest(SimHarness.DEFAULT_SEED, space.minY() + 1).withPlay(rules);
        MatchRuntime rt = StrategosServer.get()
                .matches()
                .create(h.getLevel(), space, options, MapTests.flatStartupMap(16, population));
        rt.initializeDiplomacy(
                new DiplomacySetup(DiplomacyState.identity(2).lockTeams().snapshot()));
        rt.submit(PlayerSlot.ADMIN, new RuleChange("victory", "conquest+relics"));
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "preparing"))
                .thenExecute(() -> {
                    h.assertTrue(rt.lifecycle() == MatchLifecycle.RUNNING, "launch fault: " + rt.faultMessage());
                    h.assertTrue(
                            core(rt).queries().config().rules().play().victory().hasRelics(),
                            "the scenario's victory rule was refused");
                    h.assertTrue(core(rt).queries().relics().isEmpty(), "a relic was put under the deposit");
                })
                .thenSucceed();
    }

    /** MATCH-10: a scenario's start building is set up before the relics, so no relic is placed on its footprint. */
    @StrategosTest(batch = "relic_scenario_building", solo = true, timeoutTicks = 40_000)
    public static void aScenarioStartBuildingsFootprintGetsNoRelic(GameTestHelper h) {
        MatchSpace space = MapTests.startupSpace(h, 51, 48);
        PlayRules rules =
                new PlayRules(Victory.CONQUEST, false, true, false, false, false, new VictoryRules(12_000, 12_000, 40));
        MatchOptions options =
                MatchOptions.gameTest(SimHarness.DEFAULT_SEED, space.minY() + 1).withPlay(rules);
        MatchRuntime rt = StrategosServer.get()
                .matches()
                .create(h.getLevel(), space, options, MapTests.flatStartupMap(48, MapPopulation.EMPTY));
        rt.initializeDiplomacy(
                new DiplomacySetup(DiplomacyState.identity(2).lockTeams().snapshot()));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, F0, 20, 20, 0));
        rt.submit(PlayerSlot.ADMIN, new RuleChange("victory", "conquest+relics"));
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(rt.lifecycle() != MatchLifecycle.PREPARING, "preparing"))
                .thenExecute(() -> {
                    h.assertTrue(rt.lifecycle() == MatchLifecycle.RUNNING, "launch fault: " + rt.faultMessage());
                    var buildings = core(rt).queries().buildings();
                    h.assertTrue(buildings.size() == 1, "the start building was not placed");
                    h.assertTrue(!core(rt).queries().relics().isEmpty(), "no relic was placed at all");
                    var b = buildings.getFirst();
                    for (var r : core(rt).queries().relics()) {
                        var f = b.footprint();
                        boolean inside = r.x() >= f.anchorX()
                                && r.x() < f.anchorX() + f.spanX()
                                && r.z() >= f.anchorZ()
                                && r.z() < f.anchorZ() + f.spanZ();
                        h.assertTrue(!inside, "a relic was placed on the start building: " + r);
                    }
                })
                .thenSucceed();
    }

    private static void drain(MockViewer viewer, ClientMatchModel model, int matchId, List<MatchNews> news) {
        viewer.poll();
        for (ClientboundCustomPayloadPacket p : viewer.capture().of(ClientboundCustomPayloadPacket.class)) {
            if (p.payload() instanceof RelicStatePayload r && r.state().matchId() == matchId) {
                model.accept(r.state(), matchId);
            } else if (p.payload() instanceof MatchEventPayload m && m.news().matchId() == matchId) {
                model.accept(m.news(), matchId);
                news.add(m.news());
            }
        }
    }
}
