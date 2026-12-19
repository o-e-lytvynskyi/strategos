package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.MapGeneration;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.RawCiv;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.ScenarioScript;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.FullSetup.AiChoice;
import dev.strategos.core.protocol.FullSetup.MapKind;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SetAi;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.protocol.SkirmishSetup.Level;
import dev.strategos.core.protocol.SkirmishSetup.StartResources;
import dev.strategos.core.protocol.SkirmishSetup.Visibility;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Rng;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.ai.Levels;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.map.MapGenerationRequest;
import dev.strategos.core.testkit.AiProfileFiles;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class FullSetupPlanTest {
    private static final String MAP = "test:arena";
    private static final String GENERATED = "strategos:generated/river";
    private static final TemplateSet TEMPLATES = TemplateSet.builtin();
    private static final MatchId ID = new MatchId(12);
    private static final MatchBounds BOUNDS = new MatchBounds(384, 384, -64, -33, -50);
    private static final List<StartSlot> STARTS = List.of(
            new StartSlot(40, 14, 40, 270),
            new StartSlot(320, 14, 320, 90),
            new StartSlot(40, 14, 320, 0),
            new StartSlot(320, 14, 40, 180));
    private static final Path DATA = Path.of(System.getProperty("strategos.repoRoot", ".."))
            .resolve("mod/src/main/resources/data/strategos/strategos");
    private static final String SHIPPED_SCRIPT = AiProfileFiles.script(DATA, Levels.PROFILE);
    private static final String SKIRMISH_SCRIPT = """
        {
          "ratio": {"food": 2, "wood": 2},
          "build": [],
          "attack": {"first": 600, "every": 150, "min": 10},
          "levels": {
            "easy": {
              "think": 40,
              "reaction": 100,
              "commands": 8,
              "wave": 0.6,
              "tactics": false,
              "handicap": {"gather": 0.85, "train": 1.15}
            },
            "normal": {
              "think": 20,
              "reaction": 60,
              "commands": 16,
              "wave": 1.0,
              "tactics": true
            },
            "hard": {
              "think": 20,
              "reaction": 20,
              "commands": 32,
              "wave": 1.0,
              "tactics": true
            },
            "very_hard": {
              "think": 20,
              "reaction": 20,
              "commands": 32,
              "wave": 1.0,
              "tactics": true,
              "handicap": {"gather": 1.25, "train": 0.85}
            }
          }
        }
        """;
    private static final String CUSTOM_SCRIPT = """
        {"ratio":{"food":3,"wood":1},"build":[],"attack":{"first":480,"every":120,"min":8},
         "level":{"name":"normal"}}
        """;

    @Test
    void appliesSelectedRulesAndLockedTeamsToTheActualAuthoredMatch() {
        MatchRules inherited = new MatchRules(13, 2048)
                .withSearchCap(42)
                .withPlay(new PlayRules(Victory.CONQUEST, false, true, true, false));
        FullSetup selected = setup(Visibility.REVEALED, true, List.of(CivId.DEFAULT));
        FullSetupPlan plan = FullSetupPlan.create(selected, inherited, TEMPLATES);
        MatchConfig config = plan.config(ID, BOUNDS, manifest(MAP, 384, STARTS, Optional.empty()));

        assertThat(plan.generation()).isEmpty();
        assertThat(plan.templateSetHash()).isEqualTo(TEMPLATES.version());
        assertThat(config.id()).isEqualTo(ID);
        assertThat(config.seed()).isEqualTo(Long.MIN_VALUE);
        assertThat(config.bounds()).isEqualTo(BOUNDS);
        assertThat(config.factions()).isEqualTo(2);
        assertThat(config.starts()).containsExactlyElementsOf(STARTS.subList(0, 2));
        assertThat(plan.civs()).containsExactly(CivId.DEFAULT, CivId.DEFAULT);
        assertThat(config.civs()).isEmpty();
        assertThat(config.civ(0)).isEqualTo(CivId.DEFAULT);
        assertThat(config.civ(1)).isEqualTo(CivId.DEFAULT);
        assertThat(config.rules())
                .isEqualTo(inherited
                        .withEconomy(new EconomyRules(inherited.economy().resources(), 175))
                        .withPlay(new PlayRules(Victory.CIVIC_CENTRE, true, false, false, true)));
        assertThat(plan.authority().snapshot().teams()).containsExactly(1, 0);
        assertThat(plan.authority().snapshot().teamsLocked()).isTrue();
    }

    @Test
    void allowsAlternateYBandOfTheSameHeightAndRejectsMismatchedDimensions() {
        FullSetupPlan plan =
                FullSetupPlan.create(setup(Visibility.FOG, false, List.of()), MatchRules.DEFAULTS, TEMPLATES);
        MapManifest map = manifest(MAP, 384, STARTS, Optional.empty());
        MatchBounds shifted = new MatchBounds(384, 384, 64, 95, 78);

        MatchConfig config = plan.config(ID, shifted, map);
        assertThat(config.bounds()).isEqualTo(shifted);
        assertThat(config.starts()).containsExactlyElementsOf(STARTS.subList(0, 2));

        assertThatThrownBy(() -> plan.config(ID, new MatchBounds(384, 384, 64, 96, 78), map))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plan.config(ID, new MatchBounds(256, 384, -64, -33, -50), map))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plan.config(ID, new MatchBounds(384, 256, -64, -33, -50), map))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void distinguishesAllVisibilityOptions() {
        for (Visibility visibility : Visibility.values()) {
            PlayRules rules = FullSetupPlan.create(setup(visibility, false, List.of()), MatchRules.DEFAULTS, TEMPLATES)
                    .rules()
                    .play();
            assertThat(rules.revealMap()).as("%s reveal", visibility).isEqualTo(visibility == Visibility.REVEALED);
            assertThat(rules.explored()).as("%s explored", visibility).isEqualTo(visibility == Visibility.EXPLORED);
            assertThat(rules.dayNight()).isFalse();
        }
    }

    @Test
    void retainsGeneratedSeedAndRequiresTheRequestedPackageIdentity() {
        for (long seed : new long[] {Long.MIN_VALUE, Long.MAX_VALUE}) {
            FullSetup setup = new FullSetup(
                    FullSetup.DEFAULTS.base(),
                    MapKind.RIVER,
                    384,
                    seed,
                    4,
                    Victory.NONE,
                    List.of(0, 1, 0, 1),
                    List.of(choice(Level.NORMAL), choice(Level.EASY), choice(Level.HARD)));
            FullSetupPlan plan = FullSetupPlan.create(setup, MatchRules.DEFAULTS, TEMPLATES);
            MapGenerationRequest request = new MapGenerationRequest(MapGenerationRequest.Script.RIVER, 384, seed, 4);
            assertThat(plan.generation()).contains(request);
            MapGeneration metadata = new MapGeneration("river", seed, request.version());
            MapManifest generated = manifest(GENERATED, 384, STARTS, Optional.of(metadata));
            MatchConfig config = plan.config(ID, BOUNDS, generated);
            assertThat(config.seed()).isEqualTo(seed);
            assertThat(config.starts()).containsExactlyElementsOf(STARTS);
            assertThat(config.rules().play().victory()).isEqualTo(Victory.NONE);
            assertThatThrownBy(() -> plan.config(ID, BOUNDS, manifest(MAP, 384, STARTS, Optional.of(metadata))))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> plan.config(ID, BOUNDS, manifest(GENERATED, 384, STARTS, Optional.empty())))
                    .isInstanceOf(IllegalArgumentException.class);
            MapGeneration otherSeed = new MapGeneration("river", seed ^ 1, request.version());
            assertThatThrownBy(() -> plan.config(ID, BOUNDS, manifest(GENERATED, 384, STARTS, Optional.of(otherSeed))))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> plan.config(ID, BOUNDS, manifest(GENERATED, 512, STARTS, Optional.of(metadata))))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> plan.config(
                            ID, BOUNDS, manifest(GENERATED, 384, STARTS.subList(0, 2), Optional.of(metadata))))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void initializesAuthoredSlotsWithSelectedVictoryAndExactlyOneResourceScale() {
        List<AiChoice> choices = List.of(
                new AiChoice(Level.EASY, Optional.of("defensive")), choice(Level.NORMAL), choice(Level.VERY_HARD));
        FullSetup selection = new FullSetup(
                base(Level.EASY, Visibility.FOG, false, List.of()),
                MapKind.AUTHORED,
                256,
                0,
                0,
                4,
                Victory.NONE,
                List.of(2, 2, 3, 3),
                choices);
        FullSetupPlan plan = FullSetupPlan.create(selection, MatchRules.DEFAULTS, TEMPLATES);
        Scenario.Slot slot = new Scenario.Slot(
                "ai:old_profile",
                Map.of("wood", 37L),
                List.of(new Scenario.Entity(TemplateSet.WORKER, 2, 3, 2, 0, 0, true)));
        Scenario scenario = new Scenario(MAP, "conquest", List.of(slot, slot, slot, slot));
        List<AiChoice> actualChoices = new ArrayList<>();
        List<Command> commands = plan.commands(
                scenario, manifest(MAP, 384, STARTS, Optional.empty()), TEMPLATES, (faction, civ, choice) -> {
                    assertThat(faction).isEqualTo(actualChoices.size() + 1);
                    assertThat(civ).isEqualTo(CivId.DEFAULT);
                    actualChoices.add(choice);
                    return Levels.resolve(
                            SHIPPED_SCRIPT,
                            choice.level().id(),
                            "",
                            choice.personalityId().orElse(""));
                });

        assertThat(actualChoices).containsExactlyElementsOf(choices);
        assertThat(commands.getFirst()).isEqualTo(new RuleChange("victory", "none"));
        assertThat(commands)
                .filteredOn(Grant.class::isInstance)
                .containsExactly(
                        new Grant(new FactionSlot(0), "wood", 74),
                        new Grant(new FactionSlot(1), "wood", 74),
                        new Grant(new FactionSlot(2), "wood", 74),
                        new Grant(new FactionSlot(3), "wood", 74));
        assertThat(commands)
                .contains(new SpawnUnits(TemplateSet.WORKER, new FactionSlot(0), new Vec2d(42.5, 43.5), 2, 0));
        assertThat(commands)
                .filteredOn(SetAi.class::isInstance)
                .containsExactly(
                        new SetAi(
                                new FactionSlot(1),
                                Levels.PROFILE,
                                Levels.resolve(SHIPPED_SCRIPT, "easy", "", "defensive")),
                        new SetAi(new FactionSlot(2), Levels.PROFILE, Levels.resolve(SHIPPED_SCRIPT, "normal")),
                        new SetAi(new FactionSlot(3), Levels.PROFILE, Levels.resolve(SHIPPED_SCRIPT, "very_hard")));
    }

    @Test
    void rejectsOutOfArenaScriptBeforeProducingAnySetupCommands() {
        FullSetupPlan plan =
                FullSetupPlan.create(setup(Visibility.FOG, false, List.of()), MatchRules.DEFAULTS, TEMPLATES);
        MapManifest map = manifest(MAP, 384, STARTS, Optional.empty());
        var slot = new Scenario.Slot("human", Map.of(), List.of());
        var trigger = new ScenarioScript.TriggerDef(
                "start",
                false,
                0,
                ScenarioScript.Event.TICK,
                List.of(),
                List.of(new ScenarioScript.Action.RevealArea(0, 384, 0, 1)));
        var scenario = new Scenario(MAP, "none", List.of(slot, slot), new ScenarioScript(List.of(), List.of(trigger)));
        assertThatThrownBy(() -> plan.commands(
                        scenario,
                        map,
                        TEMPLATES,
                        FullSetupPlan.levelScripts(TEMPLATES, (profile, personality) -> SKIRMISH_SCRIPT)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Scenario rejected at /triggers/0/actions/0/x: x coordinate is outside the arena");
    }

    @Test
    void usesTheCivilisationKitForAMapWithoutAnAuthoredScenario() {
        FullSetupPlan plan =
                FullSetupPlan.create(setup(Visibility.FOG, false, List.of()), MatchRules.DEFAULTS, TEMPLATES);
        List<Command> commands = plan.commands(
                null,
                manifest(MAP, 384, STARTS, Optional.empty()),
                TEMPLATES,
                FullSetupPlan.levelScripts(TEMPLATES, (profile, personality) -> SKIRMISH_SCRIPT));

        TemplateId centre = new TemplateId("strategos:building/civic_centre");
        assertThat(commands.stream().filter(SpawnBuilding.class::isInstance).map(SpawnBuilding.class::cast))
                .extracting(SpawnBuilding::template)
                .containsExactly(centre, centre);
        assertThat(commands).contains(new Grant(new FactionSlot(0), "food", 600));
        SetAi expectedAi = new SetAi(new FactionSlot(1), Levels.PROFILE, Levels.resolve(SKIRMISH_SCRIPT, "easy"));
        assertThat(commands).filteredOn(SetAi.class::isInstance).containsExactly(expectedAi);
    }

    @Test
    void refusesCustomComputerProfilesThatDoNotImplementTheSelectedLevel() {
        CivId nomad = new CivId("test:nomad");
        TemplateSet templates = withCustomCiv(nomad, "nomad");
        var scripts = FullSetupPlan.levelScripts(templates, (profile, personality) -> CUSTOM_SCRIPT);
        assertThat(scripts.resolve(1, nomad, choice(Level.NORMAL))).isEqualTo(CUSTOM_SCRIPT);
        assertThatThrownBy(() -> scripts.resolve(1, nomad, choice(Level.HARD)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("computer strategy does not support hard in slot 1");

        var malformed = FullSetupPlan.levelScripts(templates, (profile, personality) -> "[");
        assertThatThrownBy(() -> malformed.resolve(1, nomad, choice(Level.NORMAL)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("invalid computer strategy for profile nomad");
        assertThatThrownBy(() -> scripts.resolve(1, nomad, new AiChoice(Level.NORMAL, Optional.of("economic"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("nomad")
                .hasMessageContaining("economic");
    }

    @Test
    void refusesNonObjectComputerProfilesAndLevelTables() {
        CivId nomad = new CivId("test:nomad");
        TemplateSet templates = withCustomCiv(nomad, "nomad");
        for (String json : List.of("[]", "null", "{\"levels\":[]}", "{\"levels\":null}", "{\"levels\":1}")) {
            var scripts = FullSetupPlan.levelScripts(templates, (profile, personality) -> json);
            String detail = json.startsWith("{") ? "levels must be an object" : "expected an object";
            assertThatThrownBy(() -> scripts.resolve(1, nomad, choice(Level.NORMAL)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("invalid computer strategy for profile nomad")
                    .hasMessageContaining(detail);
            assertThatThrownBy(() -> Levels.resolve(json, Level.NORMAL.id()))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(json.startsWith("{") ? detail : "script must be an object");
        }
    }

    @Test
    void appliesFullSetupPlanWithCustomCivilisationAndLevelsToARealMatchCore() {
        CivId nomad = new CivId("test:nomad");
        TemplateSet templates = withCustomCiv(nomad, "test:nomad");
        List<CivId> civs = List.of(CivId.DEFAULT, CivId.DEFAULT, nomad, CivId.DEFAULT);
        List<AiChoice> ai = List.of(
                new AiChoice(Level.VERY_EASY, Optional.of("defensive")), choice(Level.NORMAL), choice(Level.VERY_HARD));
        FullSetup selection = new FullSetup(
                base(Level.VERY_EASY, Visibility.EXPLORED, true, civs),
                MapKind.AUTHORED,
                384,
                42L,
                4,
                Victory.CIVIC_CENTRE,
                List.of(0, 0, 1, 1),
                ai);
        FullSetupPlan plan = FullSetupPlan.create(selection, MatchRules.DEFAULTS, templates);
        MapManifest map = manifest(MAP, 384, STARTS, Optional.empty());
        MatchBounds placed = new MatchBounds(384, 384, 64, 95, 78);
        MatchConfig config = plan.config(ID, placed, map);
        assertThat(config.civs()).containsExactlyElementsOf(civs);

        FullSetupPlan.AiScripts scripts = FullSetupPlan.levelScripts(templates, (profile, personality) -> {
            if (profile.equals("test:nomad")) {
                return CUSTOM_SCRIPT;
            }
            assertThat(profile).isEqualTo(Levels.PROFILE);
            return AiProfileFiles.script(DATA, profile, personality);
        });
        List<Command> commands = plan.commands(null, map, templates, scripts);

        MatchCore core = MatchCore.create(config, templates, CorePorts.of(() -> 0L));
        List<InputEvent> events = new ArrayList<>();
        events.add(plan.authority());
        for (int i = 0; i < commands.size(); i++) {
            events.add(new CommandEnvelope(PlayerSlot.ADMIN, i + 1, 1, commands.get(i)));
        }
        TickOutputs first = core.step(new TickInputs(1, events));

        List<CommandResult> results = first.events().stream()
                .filter(CommandResult.class::isInstance)
                .map(CommandResult.class::cast)
                .toList();
        assertThat(results).hasSize(commands.size());
        assertThat(results).extracting(CommandResult::outcome).containsOnly(CommandOutcome.ACCEPTED);

        MatchQueries queries = core.queries();
        assertThat(queries.config().rules().play())
                .isEqualTo(new PlayRules(Victory.CIVIC_CENTRE, false, true, false, true));
        assertThat(queries.config().rules().economy().populationMax()).isEqualTo(175);
        assertThat(queries.populationCap(new FactionSlot(0))).isBetween(1, 175);
        assertThat(queries.config().civs()).containsExactlyElementsOf(civs);
        assertThat(queries.config().civ(2)).isEqualTo(nomad);

        assertThat(queries.diplomacy().teamsLocked()).isTrue();
        assertThat(queries.diplomacy().teamOf(new FactionSlot(0))).isEqualTo(0);
        assertThat(queries.diplomacy().teamOf(new FactionSlot(1))).isEqualTo(0);
        assertThat(queries.diplomacy().teamOf(new FactionSlot(2))).isEqualTo(1);
        assertThat(queries.diplomacy().teamOf(new FactionSlot(3))).isEqualTo(1);
        assertThat(queries.diplomacy().allied(new FactionSlot(0), new FactionSlot(1)))
                .isTrue();
        assertThat(queries.diplomacy().allied(new FactionSlot(2), new FactionSlot(3)))
                .isTrue();
        assertThat(queries.diplomacy().allied(new FactionSlot(0), new FactionSlot(2)))
                .isFalse();

        assertThat(queries.treasury(new FactionSlot(0)).stock()).containsExactly(600_000L, 0L, 200_000L, 200_000L);
        assertThat(queries.treasury(new FactionSlot(1)).stock()).containsExactly(600_000L, 0L, 200_000L, 200_000L);
        assertThat(queries.treasury(new FactionSlot(2)).stock()).containsExactly(800_000L, 300_000L, 0L, 0L);
        assertThat(queries.treasury(new FactionSlot(3)).stock()).containsExactly(600_000L, 0L, 200_000L, 200_000L);
        assertThat(queries.buildings()).hasSize(4);

        assertThat(queries.computerControlled(new FactionSlot(0))).isFalse();
        assertThat(queries.computerControlled(new FactionSlot(1))).isTrue();
        assertThat(queries.computerControlled(new FactionSlot(2))).isTrue();
        assertThat(queries.computerControlled(new FactionSlot(3))).isTrue();

        List<AiSlots.Saved> savedAi = core.snapshot().play().ai();
        assertThat(savedAi).hasSize(3);
        assertThat(savedAi.get(0).faction()).isEqualTo(1);
        assertThat(savedAi.get(0).profile()).isEqualTo(Levels.PROFILE);
        assertThat(JsonParser.parseString(savedAi.get(0).script()))
                .isEqualTo(JsonParser.parseString(Levels.resolve(SHIPPED_SCRIPT, "very_easy", "", "defensive")));
        assertThat(savedAi.get(1).faction()).isEqualTo(2);
        assertThat(savedAi.get(1).profile()).isEqualTo("test:nomad");
        assertThat(savedAi.get(1).script()).isEqualTo(CUSTOM_SCRIPT);
        assertThat(savedAi.get(2).faction()).isEqualTo(3);
        assertThat(savedAi.get(2).profile()).isEqualTo(Levels.PROFILE);
        assertThat(savedAi.get(2).script()).isEqualTo(Levels.resolve(SHIPPED_SCRIPT, "very_hard"));

        MatchCore replay = MatchCore.create(config, templates, CorePorts.of(() -> 0L));
        replay.step(new TickInputs(1, events));
        for (int tick = 2; tick <= 80; tick++) {
            core.step(TickInputs.empty(tick));
            replay.step(TickInputs.empty(tick));
        }
        FactionSlot randomSlot = new FactionSlot(3);
        var personalities = StrategyScript.parse(savedAi.get(2).script()).personalities();
        int draw = Rng.below(config.seed(), Streams.PERSONALITY, 0, randomSlot.value(), 0, personalities.size());
        assertThat(core.queries().computerStyle(new FactionSlot(1)).personality())
                .isEqualTo("defensive");
        assertThat(core.queries().computerStyle(randomSlot).personality())
                .isEqualTo(personalities.get(draw).name());
        assertThat(replay.queries().computerStyle(randomSlot))
                .isEqualTo(core.queries().computerStyle(randomSlot));
        MatchCore reloaded = MatchCore.restore(core.snapshot(), templates, CorePorts.of(() -> 0L));
        reloaded.step(TickInputs.empty(81));
        assertThat(reloaded.queries().computerStyle(randomSlot))
                .isEqualTo(core.queries().computerStyle(randomSlot));
    }

    @Test
    void rejectsUnknownCivilisationBaseLevelMismatchAndIncompatibleMatchInputs() {
        FullSetup unfamiliar = setup(Visibility.FOG, false, List.of(new CivId("test:unknown")));
        assertThatThrownBy(() -> FullSetupPlan.create(unfamiliar, MatchRules.DEFAULTS, TEMPLATES))
                .isInstanceOf(IllegalArgumentException.class);
        FullSetup mismatchedTwoPlayer = new FullSetup(
                base(Level.HARD, Visibility.FOG, false, List.of()),
                MapKind.AUTHORED,
                256,
                0,
                2,
                Victory.CONQUEST,
                List.of(0, 1),
                List.of(choice(Level.EASY)));
        assertThatThrownBy(() -> FullSetupPlan.create(mismatchedTwoPlayer, MatchRules.DEFAULTS, TEMPLATES))
                .isInstanceOf(IllegalArgumentException.class);
        FullSetup mismatchedFourPlayer = new FullSetup(
                base(Level.HARD, Visibility.FOG, false, List.of()),
                MapKind.AUTHORED,
                256,
                0,
                4,
                Victory.CONQUEST,
                List.of(0, 1, 2, 3),
                List.of(choice(Level.EASY), choice(Level.HARD), choice(Level.NORMAL)));
        assertThatThrownBy(() -> FullSetupPlan.create(mismatchedFourPlayer, MatchRules.DEFAULTS, TEMPLATES))
                .isInstanceOf(IllegalArgumentException.class);

        FullSetupPlan plan =
                FullSetupPlan.create(setup(Visibility.FOG, false, List.of()), MatchRules.DEFAULTS, TEMPLATES);
        MapManifest map = manifest(MAP, 384, STARTS, Optional.empty());
        Scenario.Slot slot = new Scenario.Slot("human", Map.of(), List.of());
        FullSetupPlan.AiScripts validScripts =
                FullSetupPlan.levelScripts(TEMPLATES, (profile, personality) -> SKIRMISH_SCRIPT);

        assertThatThrownBy(() -> plan.config(ID, new MatchBounds(384, 384, -64, -32, -50), map))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () -> plan.config(ID, BOUNDS, manifest(MAP, 384, List.of(STARTS.getFirst()), Optional.empty())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plan.commands(
                        new Scenario("test:other", "none", List.of(slot, slot)), map, TEMPLATES, validScripts))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plan.commands(new Scenario(MAP, "none", List.of(slot)), map, TEMPLATES, validScripts))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plan.commands(null, map, new TemplateSet(List.of()), validScripts))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plan.commands(null, map, TEMPLATES, (faction, civ, choice) -> ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plan.commands(null, map, TEMPLATES, (faction, civ, choice) -> "{}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plan.commands(null, map, TEMPLATES, (faction, civ, choice) -> "{"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plan.commands(
                        null, map, TEMPLATES, FullSetupPlan.levelScripts(TEMPLATES, (profile, personality) -> null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void resolvesEveryShippedDifficultyAndPersonalityWithinTheJournalLimit() {
        var scripts = FullSetupPlan.levelScripts(
                TEMPLATES, (profile, personality) -> AiProfileFiles.script(DATA, profile, personality));
        for (Level level : Level.values()) {
            for (String personality : List.of("", "balanced", "aggressive", "defensive", "economic")) {
                var choice = new AiChoice(level, Optional.of(personality).filter(id -> !id.isEmpty()));
                var json = scripts.resolve(1, CivId.DEFAULT, choice);
                var script = StrategyScript.parse(json);
                assertThat(script.level().name()).isEqualTo(level.id());
                assertThat(script.personality()).isEqualTo(personality);
                assertThat(script.personalities())
                        .extracting(StrategyScript.Personality::name)
                        .containsExactlyElementsOf(FullSetup.personalityIds());
            }
        }
    }

    @Test
    void replacesAnAuthoredPinWhenChoosingARandomOrDifferentPersonality() {
        CivId nomad = new CivId("test:nomad");
        TemplateSet templates = withCustomCiv(nomad, "test:nomad");
        String authored = Levels.resolve(SHIPPED_SCRIPT, "normal", "", "balanced");
        var scripts = FullSetupPlan.levelScripts(templates, (profile, personality) -> authored);
        assertThat(StrategyScript.parse(scripts.resolve(1, nomad, choice(Level.NORMAL)))
                        .personality())
                .isEmpty();
        var pinned = new AiChoice(Level.NORMAL, Optional.of("economic"));
        assertThat(StrategyScript.parse(scripts.resolve(1, nomad, pinned)).personality())
                .isEqualTo("economic");
    }

    @Test
    void enforcesTheResolvedScriptUtf8Limit() {
        CivId nomad = new CivId("test:nomad");
        TemplateSet templates = withCustomCiv(nomad, "test:nomad");
        String custom = CUSTOM_SCRIPT.replace("\"build\":[]", "\"build\":[],\"note\":\"example\"");
        String exact = custom + " ".repeat(SetAi.SCRIPT_BYTES - custom.length());
        var atLimit = FullSetupPlan.levelScripts(templates, (profile, personality) -> exact);
        assertThat(atLimit.resolve(1, nomad, choice(Level.NORMAL))).isEqualTo(exact);

        String oversized = exact.replace("example", "\u00e9xample");
        var tooLarge = FullSetupPlan.levelScripts(templates, (profile, personality) -> oversized);
        assertThatThrownBy(() -> tooLarge.resolve(1, nomad, choice(Level.NORMAL)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("oversized");
    }

    @Test
    void rejectsScaledStartingGrantsOutsideThePinnedEconomyBeforeLaunch() {
        FullSetupPlan plan =
                FullSetupPlan.create(setup(Visibility.FOG, false, List.of()), MatchRules.DEFAULTS, TEMPLATES);
        MapManifest map = manifest(MAP, 384, STARTS, Optional.empty());
        FullSetupPlan.AiScripts scripts =
                FullSetupPlan.levelScripts(TEMPLATES, (profile, personality) -> SKIRMISH_SCRIPT);
        for (Map<String, Long> resources : List.of(Map.of("wood", Grant.MAX / 2 + 1), Map.of("unknown", 1L))) {
            Scenario.Slot slot = new Scenario.Slot("human", resources, List.of());
            Scenario scenario = new Scenario(MAP, "none", List.of(slot, slot));
            assertThatThrownBy(() -> plan.commands(scenario, map, TEMPLATES, scripts))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("starting grant");
        }
        Scenario.Slot boundary = new Scenario.Slot("human", Map.of("wood", Grant.MAX / 2), List.of());
        assertThat(plan.commands(new Scenario(MAP, "none", List.of(boundary, boundary)), map, TEMPLATES, scripts))
                .contains(new Grant(new FactionSlot(0), "wood", Grant.MAX));
    }

    @Test
    void rejectsSingleTeamWhenVictoryRequiresOpponents() {
        FullSetup allOneTeam = new FullSetup(
                base(Level.EASY, Visibility.FOG, false, List.of()),
                MapKind.AUTHORED,
                256,
                0L,
                255,
                2,
                Victory.CIVIC_CENTRE,
                List.of(1, 1),
                List.of(choice(Level.EASY)));
        assertThatThrownBy(() -> FullSetupPlan.create(allOneTeam, MatchRules.DEFAULTS, TEMPLATES))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("teams");

        FullSetup fourSameTeam = new FullSetup(
                base(Level.EASY, Visibility.FOG, false, List.of()),
                MapKind.AUTHORED,
                256,
                0L,
                255,
                4,
                Victory.CONQUEST,
                List.of(0, 0, 0, 0),
                List.of(choice(Level.EASY), choice(Level.NORMAL), choice(Level.HARD)));
        assertThatThrownBy(() -> FullSetupPlan.create(fourSameTeam, MatchRules.DEFAULTS, TEMPLATES))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("teams");

        FullSetup sandbox = new FullSetup(
                base(Level.EASY, Visibility.FOG, false, List.of()),
                MapKind.AUTHORED,
                256,
                0L,
                255,
                2,
                Victory.NONE,
                List.of(1, 1),
                List.of(choice(Level.EASY)));
        assertThat(FullSetupPlan.create(sandbox, MatchRules.DEFAULTS, TEMPLATES)
                        .authority()
                        .snapshot()
                        .teams())
                .containsExactly(1, 1);
    }

    @Test
    void regicideSpawnsOneCommanderHeroEvenWhenCommanderHeroIsAlsoEnabled() {
        Victory regicide = Victory.of(Victory.Flag.CONQUEST, Victory.Flag.REGICIDE);
        for (boolean commanderHero : new boolean[] {false, true}) {
            FullSetup selected = new FullSetup(
                    new SkirmishSetup(
                            MAP, Level.EASY, StartResources.HIGH, 175, Visibility.FOG, List.of(), false, commanderHero),
                    MapKind.AUTHORED,
                    256,
                    0L,
                    255,
                    2,
                    regicide,
                    List.of(0, 1),
                    List.of(choice(Level.EASY)));
            MatchRules inherited = new MatchRules(13, 2048)
                    .withPlay(new PlayRules(
                            Victory.CONQUEST,
                            false,
                            false,
                            false,
                            false,
                            false,
                            new dev.strategos.core.sim.victory.VictoryRules(9_000, 9_000, 5)));
            FullSetupPlan plan = FullSetupPlan.create(selected, inherited, TEMPLATES);
            MatchConfig config = plan.config(ID, BOUNDS, manifest(MAP, 384, STARTS, Optional.empty()));
            assertThat(config.rules().play().victory().hasRegicide()).isTrue();
            assertThat(config.rules().play().victory().hasConquest()).isTrue();
            assertThat(config.rules().play().victoryRules().wonderHoldTicks()).isEqualTo(9_000);
            List<Command> commands = plan.commands(
                    null,
                    manifest(MAP, 384, STARTS, Optional.empty()),
                    TEMPLATES,
                    FullSetupPlan.levelScripts(TEMPLATES, (profile, personality) -> SHIPPED_SCRIPT));
            List<SpawnUnits> heroes = commands.stream()
                    .filter(SpawnUnits.class::isInstance)
                    .map(SpawnUnits.class::cast)
                    .filter(s -> {
                        var t = TEMPLATES.byId(s.template());
                        return t != null && TEMPLATES.isHero(t.netIndex());
                    })
                    .toList();
            assertThat(heroes).hasSize(2);
            assertThat(heroes).extracting(s -> s.faction().value()).containsExactly(0, 1);
        }
    }

    @Test
    void acceptsRelicsVictoryAloneOrCombined() {
        for (Victory relics : List.of(Victory.RELICS, Victory.of(Victory.Flag.CONQUEST, Victory.Flag.RELICS))) {
            FullSetup selected = new FullSetup(
                    base(Level.EASY, Visibility.FOG, false, List.of()),
                    MapKind.AUTHORED,
                    256,
                    0L,
                    255,
                    2,
                    relics,
                    List.of(0, 1),
                    List.of(choice(Level.EASY)));
            FullSetupPlan plan = FullSetupPlan.create(selected, MatchRules.DEFAULTS, TEMPLATES);
            assertThat(plan.rules().play().victory()).isEqualTo(relics);
            assertThat(plan.rules().play().victory().hasRelics()).isTrue();
        }
    }

    @Test
    void regicideSkipsCivWithoutHeroTemplateAndFallsBackToRosterHero() {
        CivId noHeroCiv = new CivId("test:no_hero");
        CivId fallbackHeroCiv = new CivId("test:fallback_hero");
        TemplateSet builtin = TEMPLATES;
        List<TemplateCompiler.Flat> flats = builtin.all().stream()
                .map(t -> new TemplateCompiler.Flat(t.id(), t.netIndex(), builtin.flattened(t.id())))
                .toList();
        List<TemplateCompiler.TechFlat> techs =
                builtin.techs().stream().map(TemplateCompiler.TechFlat::of).toList();
        CivDef defaultCiv = builtin.civ(CivId.DEFAULT);
        JsonObject defaultJson = defaultCiv.toJson();

        JsonObject noHeroJson = defaultJson.deepCopy();
        noHeroJson.addProperty("name", "civ.test.no_hero");
        noHeroJson.getAsJsonObject("roles").remove("hero");
        var baseTemplates = new com.google.gson.JsonArray();
        for (UnitTemplate t : builtin.all()) {
            if (!builtin.isHero(t.netIndex())) {
                baseTemplates.add(t.id().value());
            }
        }
        noHeroJson.getAsJsonObject("roster").add("templates", baseTemplates.deepCopy());

        JsonObject fallbackJson = defaultJson.deepCopy();
        fallbackJson.addProperty("name", "civ.test.fallback_hero");
        fallbackJson.getAsJsonObject("roles").remove("hero");
        var fallbackTemplates = baseTemplates.deepCopy();
        fallbackTemplates.add("strategos:unit/hero_quartermaster");
        fallbackJson.getAsJsonObject("roster").add("templates", fallbackTemplates);

        TemplateCompiler.Result compiled = TemplateCompiler.fromFlattened(
                flats,
                techs,
                List.of(
                        new RawCiv(CivId.DEFAULT, "default.json", defaultJson),
                        new RawCiv(noHeroCiv, "no_hero.json", noHeroJson),
                        new RawCiv(fallbackHeroCiv, "fallback_hero.json", fallbackJson)));
        assertThat(compiled.problems()).isEmpty();
        TemplateSet custom = compiled.set();

        FullSetup setup = new FullSetup(
                base(Level.EASY, Visibility.FOG, false, List.of(fallbackHeroCiv, noHeroCiv)),
                MapKind.AUTHORED,
                384,
                0L,
                2,
                Victory.REGICIDE,
                List.of(0, 1),
                List.of(choice(Level.EASY)));
        FullSetupPlan plan = FullSetupPlan.create(setup, MatchRules.DEFAULTS, custom);
        List<Command> commands = plan.commands(
                null,
                manifest(MAP, 384, STARTS, Optional.empty()),
                custom,
                FullSetupPlan.levelScripts(custom, (p, pers) -> SHIPPED_SCRIPT));
        List<SpawnUnits> heroes = commands.stream()
                .filter(SpawnUnits.class::isInstance)
                .map(SpawnUnits.class::cast)
                .filter(s -> {
                    var t = custom.byId(s.template());
                    return t != null && custom.isHero(t.netIndex());
                })
                .toList();
        assertThat(heroes).singleElement().satisfies(s -> {
            assertThat(s.faction()).isEqualTo(new FactionSlot(0));
            assertThat(s.template()).isEqualTo(new TemplateId("strategos:unit/hero_quartermaster"));
        });
    }

    private static TemplateSet withCustomCiv(CivId id, String aiProfile) {
        TemplateSet builtin = TemplateSet.builtin();
        List<TemplateCompiler.Flat> flats = new ArrayList<>();
        for (UnitTemplate template : builtin.all()) {
            JsonObject flattened = builtin.flattened(template.id());
            if (flattened == null) {
                throw new AssertionError("missing flattened template " + template.id());
            }
            flats.add(new TemplateCompiler.Flat(template.id(), template.netIndex(), flattened));
        }
        List<TemplateCompiler.TechFlat> techs =
                builtin.techs().stream().map(TemplateCompiler.TechFlat::of).toList();
        CivDef defaultCiv = builtin.civ(CivId.DEFAULT);
        if (defaultCiv == null) {
            throw new AssertionError("missing default civilisation");
        }
        JsonObject defaultJson = defaultCiv.toJson();
        JsonObject customJson = defaultJson.deepCopy();
        customJson.addProperty("name", "civ.test.nomad");
        JsonObject resources = new JsonObject();
        resources.addProperty("food", 400);
        resources.addProperty("wood", 150);
        customJson.getAsJsonObject("start").add("resources", resources);
        JsonObject ai = new JsonObject();
        ai.addProperty("profile", aiProfile);
        customJson.add("ai", ai);
        RawCiv baseCiv = new RawCiv(CivId.DEFAULT, "default.json", defaultJson);
        RawCiv customCiv = new RawCiv(id, "nomad.json", customJson);
        TemplateCompiler.Result compiled = TemplateCompiler.fromFlattened(flats, techs, List.of(baseCiv, customCiv));
        if (!compiled.problems().isEmpty()) {
            throw new AssertionError(compiled.problems().toString());
        }
        return compiled.set();
    }

    private static FullSetup setup(Visibility visibility, boolean dayNight, List<CivId> civs) {
        return new FullSetup(
                base(Level.EASY, visibility, dayNight, civs),
                MapKind.AUTHORED,
                256,
                Long.MIN_VALUE,
                255,
                2,
                Victory.CIVIC_CENTRE,
                List.of(1, 0),
                List.of(choice(Level.EASY)));
    }

    private static SkirmishSetup base(Level level, Visibility visibility, boolean dayNight, List<CivId> civs) {
        return new SkirmishSetup(MAP, level, StartResources.HIGH, 175, visibility, civs, dayNight);
    }

    private static AiChoice choice(Level level) {
        return new AiChoice(level, Optional.empty());
    }

    private static MapManifest manifest(String id, int size, List<StartSlot> starts, Optional<MapGeneration> metadata) {
        return new MapManifest(
                id,
                size,
                size,
                -64,
                32,
                "minecraft:stone",
                32,
                List.of("minecraft:air", "minecraft:stone"),
                starts,
                Map.of(),
                1,
                "0".repeat(64),
                List.of(),
                List.of(),
                MapPopulation.EMPTY,
                metadata);
    }
}
