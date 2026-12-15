package dev.strategos.core.sim.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.ScenarioScript;
import dev.strategos.core.content.ScenarioScript.State;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.InstallScenario;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.ScenarioObjectivesView.ObjectiveView;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchEnded;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.SliceSource;
import dev.strategos.core.sim.TickInputs;
import dev.strategos.core.sim.civ.RuleCatalogue;
import dev.strategos.core.sim.command.ScenarioSetup;
import dev.strategos.core.sim.econ.Amount;
import dev.strategos.core.sim.journal.JournalExport;
import dev.strategos.core.sim.journal.JournalFormat;
import dev.strategos.core.sim.journal.ReplayDriver;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

class ScenarioEngineTest {
    private static final TemplateSet TEMPLATES = TemplateSet.builtin();

    @Test
    void validationRejectsCanonicalScriptOverInstallLimit() {
        var conditions = new ArrayList<ScenarioScript.Condition>();
        for (int i = 0; i < 32; i++) {
            conditions.add(new ScenarioScript.Condition.OwnCount(0, "x".repeat(192), 1));
        }
        var triggers = new ArrayList<ScenarioScript.TriggerDef>();
        for (int i = 0; i < ScenarioScript.MAX_TRIGGERS; i++) {
            triggers.add(new ScenarioScript.TriggerDef(
                    "t" + i,
                    false,
                    0,
                    ScenarioScript.Event.TICK,
                    conditions,
                    List.of(new ScenarioScript.Action.Grant(0, "food", 1))));
        }
        var script = new ScenarioScript(List.of(), triggers);
        assertThat(script.canonicalJson().getBytes(StandardCharsets.UTF_8).length)
                .isGreaterThan(InstallScenario.SCRIPT_BYTES);
        var h = SimHarness.builder().build();
        assertThat(ScenarioValidation.problems(
                        script,
                        "test",
                        2,
                        TEMPLATES,
                        h.core().queries().config().rules().economy()))
                .anySatisfy(problem -> assertThat(problem.message()).contains("256 KiB"));
    }

    @Test
    void scriptCodecEnforcesListAndUtf8Caps() {
        String objective = "{\"id\":\"a\",\"titleKey\":\"a\"}";
        String tooMany =
                "{\"objectives\":[" + (objective + ",").repeat(ScenarioScript.MAX_OBJECTIVES) + objective + "]}";
        assertThat(ScenarioScript.CODEC
                        .parse(JsonOps.INSTANCE, JsonParser.parseString(tooMany))
                        .result())
                .isEmpty();
        String tooLong = "{\"objectives\":[{\"id\":\"" + "\u0410".repeat(49) + "\",\"titleKey\":\"a\"}]}";
        assertThat(ScenarioScript.CODEC
                        .parse(JsonOps.INSTANCE, JsonParser.parseString(tooLong))
                        .result())
                .isEmpty();
    }

    @Test
    void installationRejectsUnauthorizedDuplicateOversizedAndMalformedScripts() {
        String valid = "{\"objectives\":[{\"id\":\"a\",\"titleKey\":\"a\"}]}";
        var h = SimHarness.builder().build();
        h.submit(new PlayerSlot(0), new InstallScenario(valid));
        h.step();
        assertThat(h.results().getLast().firstReason()).isEqualTo(RejectReason.NOT_PERMITTED);
        h.submit(PlayerSlot.ADMIN, new InstallScenario("x".repeat(InstallScenario.SCRIPT_BYTES + 1)));
        h.step();
        assertThat(h.results().getLast().firstReason()).isEqualTo(RejectReason.INVALID_ARGUMENT);
        h.submit(PlayerSlot.ADMIN, new InstallScenario("{"));
        h.step();
        assertThat(h.results().getLast().firstReason()).isEqualTo(RejectReason.INVALID_ARGUMENT);
        h.submit(PlayerSlot.ADMIN, new InstallScenario(valid));
        h.step();
        assertThat(h.results().getLast().firstReason()).isNull();
        h.submit(PlayerSlot.ADMIN, new InstallScenario(valid));
        h.step();
        assertThat(h.results().getLast().firstReason()).isEqualTo(RejectReason.INVALID_ARGUMENT);
    }

    private static InstallScenario rejectedWave() {
        return new InstallScenario("""
            {"objectives":[{"id":"muster","titleKey":"test.muster"}],
             "triggers":[{"id":"arrival","actions":[
               {"type":"SHOW_OBJECTIVE","objectiveId":"muster"},
               {"type":"GRANT","faction":0,"resource":"food","amount":1},
               {"type":"SPAWN_WAVE","faction":0,"template":"strategos:unit/worker","x":8,"z":8,"count":2},
               {"type":"COMPLETE_OBJECTIVE","objectiveId":"muster"},
               {"type":"END_MATCH","winnerFaction":0}
             ]}]}
            """);
    }

    @Test
    void legacyOneShotKeepsTheObjectiveAndGrantBeforeARejectedWave() {
        var start =
                SimHarness.builder().size(64, 64).rules(new MatchRules(64, 1)).build();
        var core = MatchCore.restoreReplay(
                start.core().snapshot(),
                TEMPLATES,
                RuleCatalogue.DEFAULT,
                CorePorts.of(() -> 0L),
                SliceSource.NONE,
                true);
        core.step(new TickInputs(1, List.of(new CommandEnvelope(PlayerSlot.ADMIN, 0, 0, rejectedWave()))));

        assertThat(core.snapshot().play().scenario().lastFired()).containsExactly(ScenarioRuntime.FAILED);
        assertThat(core.queries().scenarioObjectives(0, false))
                .containsExactly(new ObjectiveView("muster", "test.muster", State.ACTIVE));
        var faction = new FactionSlot(0);
        assertThat(core.queries().unitHandlesOf(faction)).isEmpty();
        int food = core.queries().config().rules().economy().indexOf("food");
        assertThat(core.queries().treasury(faction).granted().get(food)).isEqualTo(Amount.UNIT);
    }

    @Test
    void aRejectedWaveStopsTheOneShotAndItsFailureSurvivesRestore() {
        var live =
                SimHarness.builder().size(64, 64).rules(new MatchRules(64, 1)).build();
        live.submit(PlayerSlot.ADMIN, rejectedWave());
        live.step();
        var snapshot = live.core().snapshot();
        assertThat(snapshot.play().scenario().lastFired()).containsExactly(ScenarioRuntime.FAILED);
        assertThat(live.core().queries().scenarioObjectives(0, false)).isEmpty();
        assertThat(live.core().queries().unitHandlesOf(new FactionSlot(0))).isEmpty();

        var restored = SimHarness.restore(snapshot, TEMPLATES);
        live.runTicks(3);
        restored.runTicks(3);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
        assertThat(restored.core().snapshot().play().scenario().lastFired()).containsExactly(ScenarioRuntime.FAILED);
        assertThat(restored.core().queries().scenarioObjectives(0, false)).isEmpty();
        assertThat(restored.core().queries().unitHandlesOf(new FactionSlot(0))).isEmpty();
        int food = restored.core().queries().config().rules().economy().indexOf("food");
        assertThat(restored.core()
                        .queries()
                        .treasury(new FactionSlot(0))
                        .granted()
                        .get(food))
                .isZero();
    }

    @Test
    void aScriptWithAnOutOfBoundsActionCannotRunEarlierActionsEither() {
        var h = SimHarness.builder().size(64, 64).build();
        h.submit(PlayerSlot.ADMIN, new InstallScenario("""
            {"objectives":[{"id":"muster","titleKey":"test.muster","initialState":"ACTIVE"}],
             "triggers":[{"id":"arrival","actions":[
               {"type":"GRANT","faction":0,"resource":"food","amount":1},
               {"type":"SPAWN_WAVE","faction":0,"template":"strategos:unit/worker","x":64,"z":8,"count":1}
             ]}]}
            """));
        h.step();
        assertThat(h.results())
                .singleElement()
                .satisfies(result -> assertThat(result.firstReason()).isEqualTo(RejectReason.INVALID_ARGUMENT));
        assertThat(h.core().queries().scenarioObjectives(0, false)).isEmpty();
        assertThat(h.core().queries().unitHandlesOf(new FactionSlot(0))).isEmpty();
        int food = h.core().queries().config().rules().economy().indexOf("food");
        assertThat(h.core().queries().treasury(new FactionSlot(0)).granted().get(food))
                .isZero();
    }

    @Test
    void oneShotPreflightsAllWavesBeforeApplyingAnyAction() {
        var h = SimHarness.builder().rules(new MatchRules(32, 1)).size(32, 32).build();
        var faction = new FactionSlot(0);
        h.submit(PlayerSlot.ADMIN, new InstallScenario("""
            {"triggers":[{"id":"arrival","actions":[
              {"type":"SPAWN_WAVE","faction":0,"template":"strategos:unit/worker","x":8,"z":8,"count":1},
              {"type":"SPAWN_WAVE","faction":0,"template":"strategos:unit/worker","x":10,"z":8,"count":1}
            ]}]}
            """));
        h.runTicks(2);

        assertThat(h.results())
                .singleElement()
                .satisfies(result -> assertThat(result.firstReason()).isNull());
        assertThat(h.queries().unitHandlesOf(faction)).isEmpty();
        assertThat(h.core().snapshot().play().scenario().lastFired()).containsExactly(ScenarioRuntime.FAILED);
    }

    @Test
    void installationChecksPairsAgainstAnIrregularArea() {
        var mask = ChunkMask.of(3, 3, (x, z) -> x == 0 || (z == 0 && x == 1) || z == 2);
        var bounds = new MatchBounds(48, 48, 0, 31, 1, mask);
        var h = SimHarness.builder().bounds(bounds).build();
        String script = """
            {"triggers":[{"id":"arrival","conditions":[
              {"type":"AREA_ENTERED","faction":0,"x1":32,"z1":32,"x2":39,"z2":39,"minCount":1}
            ],"actions":[
              {"type":"SPAWN_WAVE","faction":0,"template":"strategos:unit/worker","x":%d,"z":%d,"count":1}
            ]}]}
            """;
        h.submit(PlayerSlot.ADMIN, new InstallScenario(script.formatted(20, 20)));
        h.step();
        assertThat(h.results().getLast().firstReason()).isEqualTo(RejectReason.INVALID_ARGUMENT);
        h.submit(PlayerSlot.ADMIN, new InstallScenario(script.formatted(35, 35)));
        h.step();
        assertThat(h.results().getLast().firstReason()).isNull();
    }

    @Test
    void orderedActionsAndPendingEventsSurviveSaveRestoreAndJournalReplay() {
        Scenario scenario = Scenario.CODEC
                .parse(JsonOps.INSTANCE, JsonParser.parseString("""
                    {
                      "map": "test:flat", "victory": "none", "slots": [],
                      "objectives": [
                        {"id":"final","titleKey":"test.final","order":3},
                        {"id":"muster","titleKey":"test.muster","order":1},
                        {"id":"optional","titleKey":"test.optional","order":2,"faction":1}
                      ],
                      "triggers": [
                        {"id":"arrival","actions":[
                          {"type":"SHOW_OBJECTIVE","objectiveId":"muster"},
                          {"type":"SPAWN_WAVE","faction":0,"template":"strategos:unit/worker","x":8,"z":8,"count":2},
                          {"type":"REVEAL_AREA","faction":0,"x":48,"z":48,"radius":4}
                        ]},
                        {"id":"muster","conditions":[
                          {"type":"OWN_COUNT","faction":0,"target":"strategos:unit/worker","minCount":2},
                          {"type":"AREA_ENTERED","faction":0,"x1":7,"z1":7,"x2":9,"z2":9,"minCount":2},
                          {"type":"OBJECTIVE_STATE","objectiveId":"muster","state":"ACTIVE"}
                        ],"actions":[{"type":"COMPLETE_OBJECTIVE","objectiveId":"muster"}]},
                        {"id":"new_units","event":"UNIT_CREATED","actions":[
                          {"type":"SHOW_OBJECTIVE","objectiveId":"final"},
                          {"type":"FAIL_OBJECTIVE","objectiveId":"optional"}
                        ]},
                        {"id":"stipend","repeatable":true,"cooldownTicks":2,
                          "actions":[{"type":"GRANT","faction":0,"resource":"food","amount":1}]},
                        {"id":"victory","conditions":[
                          {"type":"ELAPSED_TICKS","minTick":4},
                          {"type":"OBJECTIVE_STATE","objectiveId":"final","state":"ACTIVE"}
                        ],"actions":[{"type":"COMPLETE_OBJECTIVE","objectiveId":"final"},
                                     {"type":"END_MATCH","winnerFaction":0}]}
                      ]
                    }
                    """))
                .getOrThrow();
        SimHarness live =
                SimHarness.builder().size(64, 64).rules(MatchRules.DEFAULTS).build();
        for (var command : ScenarioSetup.commands(scenario, List.of(), TEMPLATES)) {
            live.submit(PlayerSlot.ADMIN, command);
        }
        live.step();
        assertThat(live.core().queries().scenarioObjectives(0, false))
                .containsExactly(new ObjectiveView("muster", "test.muster", State.COMPLETED));
        assertThat(live.core().queries().unitHandlesOf(new FactionSlot(0))).hasSize(2);
        assertThat(Objects.requireNonNull(live.core().vision()).grid(0).isExplored(12, 12))
                .isTrue();

        assertThat(Objects.requireNonNull(live.core().vision()).grid(1).isExplored(12, 12))
                .isFalse();

        var encoded = MatchSnapshotCodec.encode(JsonOps.INSTANCE, live.core().snapshot());
        var snapshot = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, encoded), Migrations.production())
                .getOrThrow();
        SimHarness restored = SimHarness.restore(snapshot, TEMPLATES);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());

        for (int tick = 2; tick <= 4; tick++) {
            var outputs = live.step();
            restored.step();
            assertThat(restored.stateHash()).isEqualTo(live.stateHash());
            if (tick == 4) assertThat(outputs.events()).contains(new MatchEnded(0, 4));
        }
        assertThat(live.core().queries().scenarioObjectives(0, false))
                .extracting(ObjectiveView::state)
                .containsExactly(State.COMPLETED, State.COMPLETED);
        assertThat(live.core().queries().scenarioObjectives(1, false))
                .extracting(ObjectiveView::state)
                .containsExactly(State.COMPLETED, State.FAILED, State.COMPLETED);
        assertThat(live.core().queries().scenarioObjectives(-1, true))
                .isEqualTo(live.core().queries().scenarioObjectives(1, false));
        int food = live.core().queries().config().rules().economy().indexOf("food");
        assertThat(live.core().queries().treasury(new FactionSlot(0)).granted().get(food))
                .isEqualTo(2_000L);

        byte[] bytes = JournalFormat.encode(new JournalExport(live.core().journal(), 4, live.stateHash()));
        var replay = ReplayDriver.seekToTick(JournalFormat.decode(bytes).journal(), 4, TEMPLATES);
        assertThat(replay.checkpointsMatched()).isTrue();
        assertThat(replay.stateHash()).isEqualTo(live.stateHash());
        var terminal = MatchSnapshotCodec.encode(JsonOps.INSTANCE, live.core().snapshot());
        assertThat(MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, terminal), Migrations.production())
                        .getOrThrow()
                        .play()
                        .ended())
                .isTrue();
    }
}
