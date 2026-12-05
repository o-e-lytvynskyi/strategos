package dev.strategos.core.sim.map;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.CivRoles;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.econ.Amount;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.econ.GatherSlots;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.map.MapGenerationRequest.Script;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.prod.Population;
import dev.strategos.core.testkit.SimHarness;
import java.util.BitSet;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

final class MapOpeningResourcesTest {
    // Normal's node search radius and the home area reserved for another start.
    private static final int SEARCH_RADIUS = 128;
    private static final int ENEMY_HOME_RADIUS = 64;
    private static final String WOOD_COST = "Cost/resources/wood";

    @TestFactory
    Stream<DynamicTest> enoughReachableNativeWoodForTheNormalOpening() {
        TemplateSet templates = TemplateSet.builtin();
        StrategyScript normal = StrategyScript.parse(MapBiasMatrix.normalSkirmishScript());
        long required = IntStream.range(-1, normal.openings().size())
                .mapToLong(index -> openingWood(templates, normal.opened(index)))
                .max()
                .orElseThrow();

        return Stream.of(Script.values())
                .flatMap(script -> LongStream.of(0, 17)
                        .boxed()
                        .flatMap(seed -> IntStream.of(2, 4)
                                .mapToObj(players -> DynamicTest.dynamicTest(
                                        script.id() + " seed " + seed + ", " + players + " starts",
                                        () -> check(
                                                new MapGenerationRequest(script, 256, seed, players),
                                                templates,
                                                required)))));
    }

    private static void check(MapGenerationRequest request, TemplateSet templates, long required) {
        GeneratedMap map = SeededMaps.generate(
                request, templates, MapBiasMatrix.BLOCK_YIELDS, MapBiasMatrix.BLOCK_CLASSES, EconomyRules.DEFAULTS);
        var manifest = map.manifest();
        List<StartSlot> starts = manifest.startSlots();
        int minY = manifest.minY();
        SimHarness harness = SimHarness.builder()
                .templates(templates)
                .size(manifest.sizeX(), manifest.sizeZ())
                .yBand(
                        minY,
                        minY + manifest.height() - 1,
                        minY + starts.getFirst().y())
                .seed(request.seed())
                .factions(starts.size())
                .starts(starts)
                .build();
        MapBiasMatrix.publishTerrain(harness, map);
        harness.step();

        MatchQueries queries = harness.queries();
        SurfaceGrid grid = queries.surfaces();
        List<BitSet> reachable = starts.stream()
                .map(start -> grid.reachableFrom(grid.node(start.x(), start.z(), 0)))
                .toList();
        long[] wood = new long[starts.size()];
        for (NodeView node : queries.nodes()) {
            if (node.kind() != MaterialKind.LOG || !node.resource().equals("wood") || node.freeSlots() == 0) {
                continue;
            }
            int owner = -1;
            double nearest = SEARCH_RADIUS * SEARCH_RADIUS;
            for (int slot = 0; slot < starts.size(); slot++) {
                double distance = distanceSquared(starts.get(slot), node);
                if (distance <= nearest
                        && outsideOtherHomes(starts, slot, node)
                        && hasReachableWorkCell(map, queries, node, reachable.get(slot))) {
                    owner = slot;
                    nearest = distance;
                }
            }
            // Attribute each native node to one reachable base, even when search radii overlap.
            if (owner >= 0) {
                wood[owner] += node.amount();
            }
        }
        for (int slot = 0; slot < wood.length; slot++) {
            assertThat(wood[slot])
                    .as(
                            "start %d native reachable wood (%s units), opening needs %s units",
                            slot, Amount.format(wood[slot]), Amount.format(required))
                    .isGreaterThanOrEqualTo(required);
        }
    }

    private static boolean outsideOtherHomes(List<StartSlot> starts, int slot, NodeView node) {
        return IntStream.range(0, starts.size())
                .allMatch(other -> other == slot
                        || distanceSquared(starts.get(other), node) > ENEMY_HOME_RADIUS * ENEMY_HOME_RADIUS);
    }

    private static double distanceSquared(StartSlot start, NodeView node) {
        double dx = start.x() + 0.5 - node.anchorX();
        double dz = start.z() + 0.5 - node.anchorZ();
        return dx * dx + dz * dz;
    }

    private static boolean hasReachableWorkCell(
            GeneratedMap map, MatchQueries queries, NodeView node, BitSet reachable) {
        SurfaceGrid grid = queries.surfaces();
        // Generated tree trunks start one block above the height field. Surface floors are map-local sixteenths.
        int baseY = map.heightField().groundTop(node.topX(), node.topZ()) + 1;
        for (int cell : queries.nodeSlotCells(node.id())) {
            int x = cell >>> 16;
            int z = cell & 0xffff;
            for (int layer = 0; layer < grid.count(x, z); layer++) {
                int surface = grid.surface(x, z, layer);
                if (Surface.passable(surface)
                        && Math.abs(Surface.floor(surface) / 16.0 - baseY) <= GatherSlots.RISE
                        && reachable.get(grid.component(grid.node(x, z, layer)))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static long openingWood(TemplateSet templates, StrategyScript opening) {
        CivRoles roles = requireNonNull(templates.civ(CivId.DEFAULT)).roles();
        TemplateId centre = requireNonNull(roles.get(CivRoles.CENTRE));
        TemplateId house = requireNonNull(roles.get(CivRoles.HOUSE));
        TemplateId worker = opening.worker().isEmpty()
                ? requireNonNull(roles.get(CivRoles.WORKER))
                : new TemplateId(opening.worker());
        TemplateId soldier = opening.soldier().isEmpty()
                ? requireNonNull(roles.get(CivRoles.INFANTRY))
                : new TemplateId(opening.soldier());
        int soldiers = opening.attack().min();
        double occupied = opening.maxWorkers() * value(templates, worker, Population.COST)
                + soldiers * value(templates, soldier, Population.COST)
                + opening.housingMargin();
        double planHousing = value(templates, centre, Population.HOUSING);
        long cost = soldiers * Amount.of(value(templates, soldier, WOOD_COST));
        // Budget the complete scripted build (including phases), a first minimum wave and its housing.
        // The starting civic centre is free. Field reseeds, extra dropsites and replacement troops are additional.
        for (StrategyScript.Step step : opening.build()) {
            if (step.researches()) {
                cost += Amount.of(requireNonNull(templates.tech(new TechId(step.research())))
                        .cost()
                        .getOrDefault("wood", 0.0));
            } else {
                cost += Amount.of(value(templates, step.building(), WOOD_COST));
                planHousing += value(templates, step.building(), Population.HOUSING);
            }
        }
        long extraHouses =
                (long) Math.ceil(Math.max(0, occupied - planHousing) / value(templates, house, Population.HOUSING));
        return cost + extraHouses * Amount.of(value(templates, house, WOOD_COST));
    }

    private static double value(TemplateSet templates, TemplateId template, String path) {
        int index = requireNonNull(templates.byId(template)).netIndex();
        return templates.value(
                index, requireNonNull(templates.valuePaths().byPath(path)).id());
    }
}
