package dev.strategos.core.sim.map;

import com.google.gson.GsonBuilder;
import dev.strategos.core.content.CivRoles;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.TickOutputs;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.map.MapGenerationRequest.Script;
import dev.strategos.core.testkit.SimHarness;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** An opening-supply probe using MAP-04's setup and AI. The symmetric wood grant is diagnostic evidence only. */
public final class MapOpeningDiagnostic {
    private static final long SEED = 0;
    private static final int WOOD_RADIUS = 128;
    private static final List<Long> CHECKPOINT_TICKS = List.of(2L, 1_200L, 3_600L, 7_200L, 18_000L);
    private static final List<String> BUILDING_ROLES = List.of(
            CivRoles.CENTRE,
            CivRoles.HOUSE,
            CivRoles.STOREHOUSE,
            CivRoles.FARMSTEAD,
            CivRoles.FIELD,
            CivRoles.BARRACKS,
            CivRoles.TOWER,
            CivRoles.WALL,
            CivRoles.GATE);

    private MapOpeningDiagnostic() {}

    private record Side(
            int slot,
            Map<String, Long> stockMillis,
            long woodGatheredMillis,
            int populationUsed,
            int populationCap,
            int workers,
            int army,
            Map<String, Integer> buildingsByRoleAndStage,
            long woodWithinCentreRadiusMillis,
            Map<String, Integer> cumulativeCommandsByKind,
            Map<String, Integer> cumulativeFirstRefusalsByKindAndReason) {}

    private record Checkpoint(long tick, boolean terminal, List<Side> sides) {}

    private record Trial(int extraWoodPerSlot, MapBiasMatrix.Row outcome, List<Checkpoint> checkpoints) {}

    private record Report(long tickLimit, int woodRadiusBlocks, List<Trial> trials) {}

    private static final class CommandCounts {
        private final Map<String, Integer> commands = new TreeMap<>();
        private final Map<String, Integer> refusals = new TreeMap<>();

        void record(CommandResult result) {
            commands.merge(result.kind(), 1, Integer::sum);
            if (result.outcome() != CommandOutcome.ACCEPTED) {
                var reason = result.firstReason();
                String label = reason == null ? result.outcome().name() : reason.name();
                refusals.merge(result.kind() + "/" + label, 1, Integer::sum);
            }
        }
    }

    private static Side sample(MatchQueries q, int slot, CommandCounts counts) {
        FactionSlot faction = new FactionSlot(slot);
        AiView view = new AiView(q, slot, new AiBudget(AiBudget.CAP));
        int workers = 0;
        int army = 0;
        TemplateId worker = q.role(faction, CivRoles.WORKER);
        for (int handle : q.unitHandlesOf(faction)) {
            var unit = q.unit(handle);
            if (unit != null && unit.template().equals(worker)) {
                workers++;
            } else if (unit != null && view.role(unit) != AiView.ROLE_NONE) {
                army++;
            }
        }

        List<BuildingView> centres = new ArrayList<>();
        Map<String, Integer> buildings = new TreeMap<>();
        for (BuildingView building : q.buildings()) {
            if (building.faction() == slot) {
                String stage = switch (building.state()) {
                    case BuildingStore.FOUNDATION -> "foundation";
                    case BuildingStore.CONSTRUCTING -> "constructing";
                    case BuildingStore.COMPLETE -> "complete";
                    default -> Integer.toString(building.state());
                };
                String role = BUILDING_ROLES.stream()
                        .filter(r -> building.template().equals(q.role(faction, r)))
                        .findFirst()
                        .orElse(building.template().value());
                buildings.merge(role + "/" + stage, 1, Integer::sum);
                if (building.state() == BuildingStore.COMPLETE && view.isCentre(building)) {
                    centres.add(building);
                }
            }
        }

        var treasury = q.treasury(faction);
        var economy = q.config().rules().economy();
        Map<String, Long> stock = new TreeMap<>();
        for (int i = 0; i < economy.size(); i++) {
            stock.put(economy.resources().get(i).id(), treasury.stock().get(i));
        }
        // The radius matches EconomyManager.FAR_NODE. This is a geometric total across all known map
        // nodes.
        long localWood = q.nodes().stream()
                .filter(n -> n.resource().equals("wood") && n.hasBlock())
                .filter(n -> centres.stream().anyMatch(b -> withinRadius(n, b)))
                .mapToLong(NodeView::amount)
                .sum();
        return new Side(
                slot,
                stock,
                treasury.gathered().get(economy.indexOf("wood")),
                q.populationUsed(faction),
                q.populationCap(faction),
                workers,
                army,
                buildings,
                localWood,
                new TreeMap<>(counts.commands),
                new TreeMap<>(counts.refusals));
    }

    private static boolean withinRadius(NodeView node, BuildingView centre) {
        var footprint = centre.footprint();
        return DetMath.length(
                        node.anchorX() - (footprint.anchorX() + footprint.spanX() / 2.0),
                        node.anchorZ() - (footprint.anchorZ() + footprint.spanZ() / 2.0))
                <= WOOD_RADIUS;
    }

    private static Trial run(Script script, int extraWood, TemplateSet templates, String normalScript) {
        List<Checkpoint> checkpoints = new ArrayList<>();
        List<CommandCounts> counts = List.of(new CommandCounts(), new CommandCounts());
        MapBiasMatrix.Observer observer = (SimHarness harness, TickOutputs output, boolean terminal) -> {
            for (var event : output.events()) {
                if (event instanceof CommandResult result && !result.issuer().isAdmin()) {
                    int slot = result.issuer().value();
                    if (slot >= 0 && slot < counts.size()) {
                        counts.get(slot).record(result);
                    }
                }
            }
            long tick = harness.tick();
            if (terminal || CHECKPOINT_TICKS.contains(tick)) {
                MatchQueries q = harness.queries();
                checkpoints.add(new Checkpoint(
                        tick, terminal, List.of(sample(q, 0, counts.get(0)), sample(q, 1, counts.get(1)))));
            }
        };
        MapBiasMatrix.Row row = MapBiasMatrix.play(
                script, SEED, MapBiasMatrix.LIMIT, templates, normalScript, null, extraWood, observer);
        return new Trial(extraWood, row, checkpoints);
    }

    public static void main(String[] args) throws IOException {
        Path dir = Path.of(args[0]);
        TemplateSet templates = TemplateSet.builtin();
        String normal = MapBiasMatrix.normalSkirmishScript();
        List<Trial> trials = List.of(
                run(Script.RIVER, 0, templates, normal),
                run(Script.FOREST, 0, templates, normal),
                run(Script.MAINLAND, 0, templates, normal),
                run(Script.RIVER, 400, templates, normal),
                run(Script.RIVER, 2_000, templates, normal));
        Files.createDirectories(dir);
        Path report = dir.resolve("summary.json");
        Files.writeString(
                report,
                new GsonBuilder()
                        .setPrettyPrinting()
                        .create()
                        .toJson(new Report(MapBiasMatrix.LIMIT, WOOD_RADIUS, trials)));
        System.out.println("mapOpeningDiagnostic: " + report);
        if (trials.stream().anyMatch(trial -> trial.outcome().failed())) {
            System.exit(1);
        }
    }
}
