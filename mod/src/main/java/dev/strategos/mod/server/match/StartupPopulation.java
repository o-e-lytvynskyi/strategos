package dev.strategos.mod.server.match;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.MapObject;
import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.MapWaypoint;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SpawnDeposit;
import dev.strategos.core.protocol.SpawnRelics;
import dev.strategos.core.protocol.SpawnShoals;
import dev.strategos.core.protocol.SpawnSites;
import dev.strategos.core.protocol.SpawnTreasure;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.econ.Shoals;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.VoxelSlice;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntSupplier;
import org.jspecify.annotations.Nullable;

/**
 * What a match's start builds from its map and rules, as the admin commands queued before the setup's own: the map's
 * deposits and treasures, its sacred sites (MATCH-15) and its relics (MATCH-10). Split from {@link MatchRuntime}, which
 * only sequences them; the order here (deposits, treasures, sites, relics) is the order of their sequence numbers.
 */
final class StartupPopulation {
    private StartupPopulation() {}

    /** Whether the start has anything to build: a map's object, or a victory that wants sites or relics. */
    static boolean any(@Nullable MatchCore core, List<CommandEnvelope> inbox, MapPopulation population) {
        return !population.nodes().isEmpty()
                || !population.treasures().isEmpty()
                || !population.relics().isEmpty()
                || !population.shoals().isEmpty()
                || relicsWanted(core, inbox)
                || sitesWanted(core, inbox, population);
    }

    /** The admin commands the map and rules ask for, in sequence order: deposits, treasures, sites, relics. */
    static List<CommandEnvelope> commands(
            MatchCore c,
            List<TerrainPage> terrain,
            MapPopulation population,
            List<CommandEnvelope> inbox,
            IntSupplier seq) {
        var bounds = c.queries().config().bounds();
        TemplateSet templates = c.queries().templates();
        Map<PageCoord, TerrainPage> captured = new HashMap<>();
        Map<PageCoord, VoxelSlice> slices = new HashMap<>();
        if (!population.nodes().isEmpty()) {
            for (TerrainPage page : terrain) {
                captured.put(page.coord(), page);
            }
        }
        List<CommandEnvelope> populationCommands = new ArrayList<>(
                population.nodes().size() + population.treasures().size());
        for (MapObject node : population.nodes()) {
            UnitTemplate template = Objects.requireNonNull(templates.byId(node.template()));
            Blueprint blueprint = Objects.requireNonNull(templates.blueprint(template.netIndex()));
            Footprint probe = Footprint.of(blueprint, 0, 0, 0);
            int x = node.x() - probe.spanX() / 2;
            int z = node.z() - probe.spanZ() / 2;
            Footprint at = Footprint.of(blueprint, x, z, 0);
            if (x < 0 || z < 0 || x + at.spanX() > bounds.sizeX() || z + at.spanZ() > bounds.sizeZ()) {
                throw new IllegalStateException("map deposit footprint is outside the match: " + node);
            }
            for (int cell : at.columns(blueprint)) {
                int xx = cell >>> 16;
                int zz = cell & 0xFFFF;
                PageCoord page = PageCoord.of(xx, zz);
                VoxelSlice slice = slices.computeIfAbsent(
                        page,
                        key -> VoxelSlice.decode(
                                Objects.requireNonNull(captured.get(key)).slice()));
                if (!supportsDeposit(slice, xx & 15, node.y(), zz & 15, blueprint.sizeY())) {
                    throw new IllegalStateException("map deposit has no exact support at declared height: " + node);
                }
            }
            populationCommands.add(
                    new CommandEnvelope(PlayerSlot.ADMIN, seq.getAsInt(), 0, new SpawnDeposit(node.template(), x, z)));
        }
        for (MapObject treasure : population.treasures()) {
            populationCommands.add(new CommandEnvelope(
                    PlayerSlot.ADMIN,
                    seq.getAsInt(),
                    0,
                    new SpawnTreasure(treasure.template(), treasure.x(), bounds.minY() + treasure.y(), treasure.z())));
        }
        if (sitesWanted(
                c, inbox, population)) { // the map's own sites, else as many as the rules say, where the seed puts them
            List<SpawnSites.Cell> cells = new ArrayList<>();
            for (MapObject site : population.sites()) {
                cells.add(new SpawnSites.Cell(site.x(), site.z()));
            }
            int seeded = cells.isEmpty()
                    ? c.queries().config().rules().play().victoryRules().siteCount()
                    : 0;
            populationCommands.add(
                    new CommandEnvelope(PlayerSlot.ADMIN, seq.getAsInt(), 0, new SpawnSites(cells, seeded)));
        }
        if (relicsWanted(c, inbox)) { // the map's own relics, else as many as the rules say, where the seed puts them
            List<SpawnRelics.Cell> cells = new ArrayList<>();
            for (MapObject relic : population.relics()) {
                cells.add(new SpawnRelics.Cell(relic.x(), relic.z()));
            }
            int seeded = cells.isEmpty()
                    ? c.queries().config().rules().play().victoryRules().relicCount()
                    : 0;
            populationCommands.add(
                    new CommandEnvelope(PlayerSlot.ADMIN, seq.getAsInt(), 0, new SpawnRelics(cells, seeded)));
        }
        if (!population.shoals().isEmpty()) { // UNIT-08: the map's own shoal_<n> sites, after the others' numbers
            List<SpawnShoals.Cell> cells = new ArrayList<>();
            for (MapWaypoint shoal : population.shoals()) {
                cells.add(new SpawnShoals.Cell(shoal.x(), shoal.y(), shoal.z()));
            }
            populationCommands.add(new CommandEnvelope(
                    PlayerSlot.ADMIN, seq.getAsInt(), 0, new SpawnShoals(cells, Shoals.DEFAULT_AMOUNT)));
        }
        return populationCommands;
    }

    /**
     * Whether the start builds sacred sites (MATCH-15): the map names some (they stand and pay whatever the victory),
     * or the match's victory rules, or the startup victory change a scenario queued, include them, and the seed
     * places the rules' count.
     */
    private static boolean sitesWanted(@Nullable MatchCore c, List<CommandEnvelope> inbox, MapPopulation population) {
        if (c == null) {
            return false;
        }
        if (!population.sites().isEmpty()
                || c.queries().config().rules().play().victory().hasSites()) {
            return true;
        }
        for (CommandEnvelope e : inbox) {
            if (e.command() instanceof RuleChange change && change.key().equals("victory") && wantsSites(change)) {
                return true;
            }
        }
        return false;
    }

    private static boolean wantsSites(RuleChange change) {
        try {
            return Victory.of(change.value()).hasSites();
        } catch (IllegalArgumentException e) {
            return false; // refused by the rule itself
        }
    }

    /**
     * Whether the match's victory rules, or the startup victory change a scenario queued, include relics, which its
     * start places (MATCH-10).
     */
    private static boolean relicsWanted(@Nullable MatchCore c, List<CommandEnvelope> inbox) {
        if (c == null) {
            return false;
        }
        if (c.queries().config().rules().play().victory().hasRelics()) {
            return true;
        }
        for (CommandEnvelope e : inbox) {
            if (e.command() instanceof RuleChange change && change.key().equals("victory") && wantsRelics(change)) {
                return true;
            }
        }
        return false;
    }

    private static boolean wantsRelics(RuleChange change) {
        try {
            return Victory.of(change.value()).hasRelics();
        } catch (IllegalArgumentException e) {
            return false; // refused by the rule itself
        }
    }

    private static boolean supportsDeposit(VoxelSlice slice, int x, int y, int z, int height) {
        if (y <= 0 || y + height > slice.height()) {
            return false;
        }
        short floor = slice.get(x, y - 1, z);
        if (BlockClass.top(floor) != 16
                || !BlockClass.is(floor, BlockClass.STANDABLE)
                || BlockClass.is(floor, BlockClass.HAZARD | BlockClass.WATER | BlockClass.LAVA)) {
            return false;
        }
        for (int above = y; above < slice.height(); above++) {
            if (slice.get(x, above, z) != BlockClass.AIR) {
                return false;
            }
        }
        return true;
    }
}
