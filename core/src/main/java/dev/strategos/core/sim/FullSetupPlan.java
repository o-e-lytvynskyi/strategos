package dev.strategos.core.sim;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.MapGeneration;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.SetAi;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.protocol.SkirmishSetup.Visibility;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.ai.Levels;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.command.ScenarioSetup;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.map.MapGenerationRequest;
import dev.strategos.core.sim.map.MapGenerationRequest.Script;
import dev.strategos.core.sim.scenario.ScenarioValidation;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import org.jspecify.annotations.Nullable;

/** A validated full setup ready to apply to an authored or seeded map. */
@CoreApi
public final class FullSetupPlan {
    private final FullSetup setup;
    private final MatchRules rules;
    private final DiplomacySetup authority;
    private final Optional<MapGenerationRequest> generation;
    private final String templateSetHash;
    private final List<CivId> civs;

    private FullSetupPlan(
            FullSetup setup,
            MatchRules rules,
            DiplomacySetup authority,
            Optional<MapGenerationRequest> generation,
            String templateSetHash,
            List<CivId> civs) {
        this.setup = setup;
        this.rules = rules;
        this.authority = authority;
        this.generation = generation;
        this.templateSetHash = templateSetHash;
        this.civs = List.copyOf(civs);
    }

    /**
     * Validates a {@link FullSetup} against {@code templates}. When computer slots are present, {@code base.level()}
     * must match the first computer slot so no base setting is silently dropped while allowing per-slot levels in
     * larger matches.
     */
    public static FullSetupPlan create(FullSetup setup, MatchRules inherited, TemplateSet templates) {
        SkirmishSetup base = setup.base();
        if (!setup.ai().isEmpty() && setup.ai().getFirst().level() != base.level()) {
            throw new IllegalArgumentException("base level " + base.level() + " differs from first computer slot");
        }
        PlayRules play = new PlayRules(
                setup.victory(),
                base.visibility() == Visibility.REVEALED,
                base.visibility() == Visibility.EXPLORED,
                false,
                base.dayNight(),
                base.commanderHero(),
                inherited.play().victoryRules(),
                inherited.play().territoryRules(),
                base.techVision());
        MatchRules rules = inherited
                .withEconomy(new EconomyRules(inherited.economy().resources(), base.populationCap()))
                .withPlay(play);
        List<CivId> civs = new ArrayList<>(setup.players());
        if (!setup.victory().equals(Victory.NONE)) {
            int firstTeam = setup.teams().getFirst();
            boolean opponentFound = false;
            for (int i = 1; i < setup.teams().size(); i++) {
                if (setup.teams().get(i) != firstTeam) {
                    opponentFound = true;
                    break;
                }
            }
            if (!opponentFound) {
                throw new IllegalArgumentException(
                        "at least two teams are required for " + setup.victory().id() + " victory");
            }
        }
        DiplomacyState authority = DiplomacyState.identity(setup.players());
        for (int faction = 0; faction < setup.players(); faction++) {
            CivId civ = base.civ(faction);
            if (templates.civ(civ) == null) {
                throw new IllegalArgumentException("no civilisation " + civ.value());
            }
            civs.add(civ);
            authority =
                    authority.withTeam(new FactionSlot(faction), setup.teams().get(faction));
        }
        return new FullSetupPlan(
                setup,
                rules,
                new DiplomacySetup(
                        (base.openDiplomacy() ? authority.openRelations() : authority.lockTeams()).snapshot()),
                generationFor(setup),
                templates.version(),
                civs);
    }

    public MatchRules rules() {
        return rules;
    }

    public DiplomacySetup authority() {
        return authority;
    }

    public Optional<MapGenerationRequest> generation() {
        return generation;
    }

    /** Full SHA-256 version of the templates against which the plan was validated. */
    public String templateSetHash() {
        return templateSetHash;
    }

    /** The selected civilisation of each faction in slot order. */
    public List<CivId> civs() {
        return civs;
    }

    public MatchConfig config(MatchId id, MatchBounds bounds, MapManifest map) {
        validateMap(map);
        long height = (long) bounds.maxY() - bounds.minY() + 1;
        if (bounds.sizeX() != map.sizeX() || bounds.sizeZ() != map.sizeZ() || height != map.height()) {
            throw new IllegalArgumentException("match bounds differ from map manifest " + map.id());
        }
        List<CivId> configCivs = civs.stream().allMatch(CivId.DEFAULT::equals) ? List.of() : civs;
        return new MatchConfig(
                id,
                setup.seed(),
                bounds,
                setup.players(),
                rules,
                map.startSlots().subList(0, setup.players()),
                configCivs);
    }

    /** Resolves the exact strategy JSON to pin in each computer faction's journaled setup command. */
    @FunctionalInterface
    public interface AiScripts {
        String resolve(int faction, CivId civ, FullSetup.AiChoice choice);
    }

    /**
     * Loads the profile with the requested personality. Profiles with a level table use {@link Levels}; a fixed
     * script must already declare the requested level.
     */
    public static AiScripts levelScripts(
            TemplateSet templates, BiFunction<String, String, @Nullable String> composedScripts) {
        Objects.requireNonNull(templates);
        Objects.requireNonNull(composedScripts);
        return (faction, civ, choice) -> {
            CivDef definition = templates.civ(civ);
            if (definition == null) {
                throw new IllegalArgumentException("no civilisation " + civ.value());
            }
            String profile = definition.aiProfile();
            String personality = choice.personalityId().orElse("");
            String script;
            try {
                String composed = composedScripts.apply(profile, personality);
                if (composed == null) {
                    throw new IllegalArgumentException("missing computer strategy");
                }
                JsonElement root = JsonParser.parseString(composed);
                if (!root.isJsonObject()) {
                    throw new IllegalArgumentException("invalid computer strategy: expected an object");
                }
                JsonObject json = root.getAsJsonObject();
                // An inline profile can carry its own pin. Full setup always supplies the selection.
                if (personality.isEmpty() && json.has("personality")) {
                    json.remove("personality");
                    composed = json.toString();
                }
                if (json.has("levels")) {
                    if (!json.get("levels").isJsonObject()) {
                        throw new IllegalArgumentException("invalid computer strategy: levels must be an object");
                    }
                    script = Levels.resolve(composed, choice.level().id(), "", personality);
                } else if (!personality.isEmpty()) {
                    json.addProperty("personality", personality);
                    script = json.toString();
                } else {
                    script = composed;
                }
            } catch (JsonParseException | IllegalArgumentException | IllegalStateException e) {
                throw new IllegalArgumentException(
                        "invalid computer strategy for profile " + profile + ": " + e.getMessage(), e);
            }
            validateAiScript(profile, script, faction, choice);
            return script;
        };
    }

    /**
     * Applies the selected victory, starts and computer players. A map without a scenario uses each civilisation's
     * start kit. The map adapter supplies the separate population data for map nodes and treasures.
     */
    public List<Command> commands(
            @Nullable Scenario source, MapManifest map, TemplateSet templates, AiScripts scripts) {
        validateMap(map);
        if (!templates.version().equals(templateSetHash)) {
            throw new IllegalArgumentException("the template set changed after full setup validation");
        }
        Scenario scenario = scenario(source, map);
        if (!scenario.script().empty()) {
            // Placement can shift the terrain band in Y. Script coordinates are local to the map in X/Z.
            var bounds =
                    new MatchBounds(map.sizeX(), map.sizeZ(), map.minY(), map.minY() + map.height() - 1, map.minY());
            ScenarioValidation.requireValid(scenario.script(), setup.players(), templates, rules.economy(), bounds);
        }
        List<Command> out = new ArrayList<>(ScenarioSetup.commands(
                scenario, map.startSlots(), templates, profile -> null, civs, setup.base()::startResources));
        for (Command command : out) {
            if (command instanceof Grant grant
                    && (rules.economy().indexOf(grant.resource()) < 0
                            || grant.faction().value() >= setup.players()
                            || grant.amount() < 1
                            || grant.amount() > Grant.MAX)) {
                throw new IllegalArgumentException("invalid starting grant: " + grant);
            }
        }
        out.addAll(ScenarioSetup.herds(scenario, map.herds(), templates));
        if (setup.base().commanderHero() || setup.victory().hasRegicide()) {
            out.addAll(ScenarioSetup.commanderHeroes(setup.players(), map.startSlots(), templates, civs));
        }
        for (int faction = 1; faction < setup.players(); faction++) {
            CivId civ = civs.get(faction);
            CivDef definition = templates.civ(civ);
            if (definition == null) {
                throw new IllegalArgumentException("no civilisation " + civ.value());
            }
            String profile = definition.aiProfile();
            FullSetup.AiChoice choice = setup.ai().get(faction - 1);
            String script = scripts.resolve(faction, civ, choice);
            validateAiScript(profile, script, faction, choice);
            out.add(new SetAi(new FactionSlot(faction), profile, script));
        }
        return List.copyOf(out);
    }

    private Scenario scenario(@Nullable Scenario source, MapManifest map) {
        String victory = rules.play().victory().id();
        if (source == null) {
            Scenario.Slot slot = new Scenario.Slot("human", Collections.emptyMap(), List.of(), CivId.DEFAULT, true);
            return new Scenario(map.id(), victory, Collections.nCopies(setup.players(), slot));
        }
        if (!source.map().equals(map.id()) || source.slots().size() < setup.players()) {
            throw new IllegalArgumentException("scenario does not supply the requested slots on map " + map.id());
        }
        List<Scenario.Slot> slots = source.slots().subList(0, setup.players()).stream()
                .map(slot -> slot.with("human", slot.resources()))
                .toList();
        return new Scenario(map.id(), victory, slots, source.script());
    }

    private void validateMap(MapManifest map) {
        if (map.startSlots().size() < setup.players()) {
            throw new IllegalArgumentException("map has too few start slots " + map.id());
        }
        if (generation.isEmpty()) {
            if (!map.id().equals(setup.base().map())) {
                throw new IllegalArgumentException("map does not match the authored selection "
                        + setup.base().map());
            }
            return;
        }
        MapGenerationRequest request = generation.get();
        String script = request.script().id();
        MapGeneration metadata = new MapGeneration(script, request.seed(), request.version());
        if (!map.id().equals("strategos:generated/" + script)
                || !map.generation().equals(Optional.of(metadata))
                || map.sizeX() != request.size()
                || map.sizeZ() != request.size()
                || map.startSlots().size() != request.players()) {
            throw new IllegalArgumentException("map does not match the generation request " + request);
        }
    }

    private static Optional<MapGenerationRequest> generationFor(FullSetup setup) {
        if (setup.mapKind() == FullSetup.MapKind.AUTHORED) {
            return Optional.empty();
        }
        Script script = Arrays.stream(Script.values())
                .filter(candidate -> candidate.id().equals(setup.mapKind().id()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "unsupported map kind " + setup.mapKind().id()));
        return Optional.of(new MapGenerationRequest(
                script, setup.size(), setup.seed(), setup.players(), setup.generatorVersion()));
    }

    private static void validateAiScript(String profile, String script, int faction, FullSetup.AiChoice choice) {
        if (!validAiText(profile, SetAi.PROFILE_BYTES) || !validAiText(script, SetAi.SCRIPT_BYTES)) {
            throw new IllegalArgumentException(
                    "missing or oversized computer profile or strategy for faction " + faction);
        }
        StrategyScript parsed;
        try {
            parsed = StrategyScript.parse(script);
        } catch (JsonParseException | IllegalArgumentException | IllegalStateException e) {
            throw new IllegalArgumentException(
                    "invalid computer strategy for profile " + profile + ": " + e.getMessage(), e);
        }
        String level = choice.level().id();
        if (!parsed.level().name().equals(level)) {
            throw new IllegalArgumentException("computer strategy does not support " + level + " in slot " + faction);
        }
        if (!parsed.personality().equals(choice.personalityId().orElse(""))) {
            throw new IllegalArgumentException(
                    "computer strategy does not match the personality choice in slot " + faction);
        }
    }

    private static boolean validAiText(@Nullable String value, int byteLimit) {
        return value != null
                && value.length() <= byteLimit
                && !value.isBlank()
                && value.getBytes(StandardCharsets.UTF_8).length <= byteLimit;
    }
}
