package dev.strategos.core.sim.scenario;

import dev.strategos.core.content.ScenarioScript;
import dev.strategos.core.content.ScenarioScript.Action;
import dev.strategos.core.content.ScenarioScript.Condition;
import dev.strategos.core.content.TemplateProblem;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.InstallScenario;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.econ.Livestock;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Cross-references that cannot be checked by a standalone scenario codec. */
@CoreApi
public final class ScenarioValidation {
    private ScenarioValidation() {}

    /** Only a validation refusal may be relayed to the player, never an arbitrary setup exception. */
    @CoreApi
    public static final class Rejected extends IllegalArgumentException {
        private Rejected(TemplateProblem problem) {
            super("Scenario rejected at " + (problem.pointer().isEmpty() ? "/" : problem.pointer()) + ": "
                    + problem.message().replaceAll("[\\p{Cntrl}§]", " "));
        }
    }

    /** Validate before any setup command is queued. Lint retains the complete list of problems. */
    public static void requireValid(
            ScenarioScript script, int factions, TemplateSet templates, EconomyRules economy, MatchBounds bounds) {
        if (script.empty()) return;
        var failures = problems(script, "scenario", factions, templates, economy, bounds);
        if (!failures.isEmpty()) throw new Rejected(failures.getFirst());
    }

    public static List<TemplateProblem> problems(
            ScenarioScript script, String file, int factions, TemplateSet templates, EconomyRules economy) {
        return problems(script, file, factions, templates, economy, null);
    }

    /** Also validates match-local coordinates when the arena dimensions are available. */
    public static List<TemplateProblem> problems(
            ScenarioScript script,
            String file,
            int factions,
            TemplateSet templates,
            EconomyRules economy,
            @Nullable MatchBounds bounds) {
        List<TemplateProblem> problems = new ArrayList<>();
        if (script.canonicalJson().getBytes(StandardCharsets.UTF_8).length > InstallScenario.SCRIPT_BYTES) {
            problems.add(TemplateProblem.error(file, "", "scenario script exceeds the 256 KiB install limit"));
        }
        Set<String> objectives = new LinkedHashSet<>();
        for (int i = 0; i < script.objectives().size(); i++) {
            var def = script.objectives().get(i);
            String path = "/objectives/" + i;
            if (!objectives.add(def.id())) {
                problems.add(TemplateProblem.error(file, path + "/id", "duplicate objective ID " + def.id()));
            }
            if (def.faction() != -1) {
                faction(file, path + "/faction", factions, def.faction(), problems);
            }
        }
        Set<String> triggers = new LinkedHashSet<>();
        for (int i = 0; i < script.triggers().size(); i++) {
            var def = script.triggers().get(i);
            String path = "/triggers/" + i;
            if (!triggers.add(def.id())) {
                problems.add(TemplateProblem.error(file, path + "/id", "duplicate trigger ID " + def.id()));
            }
            for (int c = 0; c < def.conditions().size(); c++) {
                String at = path + "/conditions/" + c;
                switch (def.conditions().get(c)) {
                    case Condition.OwnCount count -> {
                        faction(file, at + "/faction", factions, count.faction(), problems);
                        if (templates.all().stream().noneMatch(t -> matches(t, count.target()))) {
                            problems.add(TemplateProblem.error(
                                    file, at + "/target", "unknown template or class " + count.target()));
                        }
                    }
                    case Condition.AreaEntered area -> {
                        faction(file, at + "/faction", factions, area.faction(), problems);
                        coordinates(file, at, "x1", "z1", area.x1(), area.z1(), bounds, problems);
                        coordinates(file, at, "x2", "z2", area.x2(), area.z2(), bounds, problems);
                        if (area.x1() > area.x2() || area.z1() > area.z2()) {
                            problems.add(TemplateProblem.error(file, at, "area bounds are inverted"));
                        }
                    }
                    case Condition.TechResearched tech -> {
                        faction(file, at + "/faction", factions, tech.faction(), problems);
                        if (templates.tech(tech.techId()) == null) {
                            problems.add(TemplateProblem.error(file, at + "/techId", "unknown tech " + tech.techId()));
                        }
                    }
                    case Condition.ObjectiveState state ->
                        objective(file, at, objectives, state.objectiveId(), problems);
                    case Condition.ElapsedTicks ignored -> {}
                }
            }
            for (int a = 0; a < def.actions().size(); a++) {
                String at = path + "/actions/" + a;
                switch (def.actions().get(a)) {
                    case Action.ShowObjective show -> objective(file, at, objectives, show.objectiveId(), problems);
                    case Action.CompleteObjective end -> objective(file, at, objectives, end.objectiveId(), problems);
                    case Action.FailObjective fail -> objective(file, at, objectives, fail.objectiveId(), problems);
                    case Action.SpawnWave wave -> {
                        faction(file, at + "/faction", factions, wave.faction(), problems);
                        coordinates(file, at, "x", "z", wave.x(), wave.z(), bounds, problems);
                        UnitTemplate unit = templates.byId(wave.template());
                        if (unit == null || unit.isBuilding() || Livestock.isFauna(templates, unit.netIndex())) {
                            problems.add(TemplateProblem.error(
                                    file, at + "/template", "expected a player unit template, got " + wave.template()));
                        }
                    }
                    case Action.Grant grant -> {
                        faction(file, at + "/faction", factions, grant.faction(), problems);
                        if (economy.indexOf(grant.resource()) < 0) {
                            problems.add(TemplateProblem.error(
                                    file, at + "/resource", "unknown resource " + grant.resource()));
                        }
                    }
                    case Action.RevealArea reveal -> {
                        faction(file, at + "/faction", factions, reveal.faction(), problems);
                        coordinates(file, at, "x", "z", reveal.x(), reveal.z(), bounds, problems);
                    }
                    case Action.EndMatch end ->
                        faction(file, at + "/winnerFaction", factions, end.winnerFaction(), problems);
                }
            }
        }
        return List.copyOf(problems);
    }

    public static boolean matches(UnitTemplate template, String target) {
        return template.id().value().equals(target) || template.classes().contains(target);
    }

    private static void coordinates(
            String file,
            String at,
            String xField,
            String zField,
            double x,
            double z,
            @Nullable MatchBounds bounds,
            List<TemplateProblem> problems) {
        if (bounds == null || bounds.contains(x, z)) return;
        String space = bounds.mask() == null ? "arena" : "area";
        boolean xInBox = x >= 0 && x < bounds.sizeX();
        boolean zInBox = z >= 0 && z < bounds.sizeZ();
        if (!xInBox) {
            problems.add(TemplateProblem.error(file, at + "/" + xField, "x coordinate is outside the " + space));
        }
        if (!zInBox) {
            problems.add(TemplateProblem.error(file, at + "/" + zField, "z coordinate is outside the " + space));
        }
        if (xInBox && zInBox) {
            problems.add(TemplateProblem.error(
                    file,
                    at,
                    "coordinates " + xField + "=" + x + ", " + zField + "=" + z + " are outside the " + space));
        }
    }

    private static void objective(
            String file, String at, Set<String> objectives, String id, List<TemplateProblem> problems) {
        if (!objectives.contains(id)) {
            problems.add(TemplateProblem.error(file, at + "/objectiveId", "unknown objective " + id));
        }
    }

    private static void faction(String file, String at, int factions, int faction, List<TemplateProblem> problems) {
        if (faction < 0 || faction >= factions) {
            problems.add(TemplateProblem.error(file, at, "unknown faction " + faction));
        }
    }
}
