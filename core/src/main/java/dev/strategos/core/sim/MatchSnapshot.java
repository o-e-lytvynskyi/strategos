package dev.strategos.core.sim;

import dev.strategos.core.protocol.FactionPresentation;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.econ.CarryStore;
import dev.strategos.core.sim.econ.NodeStore;
import dev.strategos.core.sim.nav.PathStore;
import dev.strategos.core.sim.nav.SurfacePage;
import it.unimi.dsi.fastutil.ints.IntImmutableList;
import it.unimi.dsi.fastutil.ints.IntList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A match at a completed tick: everything a restore needs, its terrain pages as references to the slices they were
 * built from, path requests in flight with their results computed, stable template bindings (schema 3),
 * and immutable diplomacy authority (schema 4).
 * The schema version is not a field: the snapshot codec writes and migrates {@code "v"} (M0 spec 5.8).
 */
@CoreApi
public record MatchSnapshot(
        MatchConfig config,
        long tick,
        long templateSetHash,
        EntitySlots slots,
        List<UnitRecord> units,
        List<CommandEnvelope> pendingCommands,
        List<PageRef> pages,
        PathStore.Queue paths,
        int nextGroup,
        List<Long> treasury,
        List<Long> terrainEdits,
        List<NodeStore.Saved> nodes,
        List<BuildingStore.Saved> buildings,
        List<Long> ledger,
        List<CarryStore.Saved> carried,
        PlaySnapshot play,
        List<TemplateBinding> templateBindings,
        PageResidency.@Nullable Saved residency,
        List<BaselinePage> baselinePages,
        List<BaselinePage> evictedFloors,
        List<Integer> pendingRebuild,
        List<Integer> pendingFootprints,
        List<Integer> pendingEdits) {
    /** Original land and navigable water heights in column order, in sixteenths above the match bottom. */
    public record BaselinePage(int index, IntList floors, IntList waterFloors) {
        static final int NO_LAND = -1;
        private static final int MAX_FLOOR = MatchBounds.MAX_HEIGHT * 16 + 8;

        public BaselinePage {
            if (index < 0
                    || floors.size() != SurfacePage.COLUMNS
                    || (!waterFloors.isEmpty() && waterFloors.size() != SurfacePage.COLUMNS)) {
                throw new IllegalArgumentException("invalid baseline page");
            }
            floors = copyFloors(floors);
            waterFloors = waterFloors.isEmpty() ? IntList.of() : copyFloors(waterFloors);
            if (!waterFloors.isEmpty() && waterFloors.intStream().allMatch(floor -> floor == NO_LAND)) {
                waterFloors = IntList.of();
            }
        }

        private static IntList copyFloors(IntList floors) {
            var copy = new IntImmutableList(floors.toIntArray());
            for (int col = 0; col < copy.size(); col++) {
                int floor = copy.getInt(col);
                if (floor < NO_LAND || floor > MAX_FLOOR) {
                    throw new IllegalArgumentException("invalid baseline floor");
                }
            }
            return copy;
        }

        int waterFloor(int column) {
            return waterFloors.isEmpty() ? NO_LAND : waterFloors.getInt(column);
        }
    }

    /** Saved session indices, resolved by stable id on restore; absent in legacy snapshots. */
    @CoreApi
    public record TemplateBinding(int index, TemplateId id) {}

    /** Authority is non-null on every enclosing snapshot, including compatibility constructors. */
    public DiplomacyState diplomacy() {
        return java.util.Objects.requireNonNull(play.diplomacy());
    }

    public FactionPresentation presentation() {
        return java.util.Objects.requireNonNull(play.presentation());
    }

    public MatchSnapshot {
        var savedDiplomacy = play.diplomacy();
        if (savedDiplomacy == null) {
            savedDiplomacy = DiplomacyState.identity(config.factions());
            play = play.withDiplomacy(savedDiplomacy);
        }
        if (savedDiplomacy.factions() != config.factions()) {
            throw new IllegalArgumentException("saved diplomacy faction count differs from match config");
        }
        var savedPresentation = play.presentation();
        if (savedPresentation == null) {
            savedPresentation = FactionPresentation.legacy(config.factions());
            play = play.withPresentation(savedPresentation);
        }
        if (savedPresentation.styles().size() != config.factions()) {
            throw new IllegalArgumentException("saved presentation faction count differs from match config");
        }
        play.fog().validate(config, tick);
        templateBindings = List.copyOf(templateBindings);
        buildings = List.copyOf(buildings);
        ledger = List.copyOf(ledger);
        carried = List.copyOf(carried);
        units = List.copyOf(units);
        treasury = List.copyOf(treasury);
        terrainEdits = List.copyOf(terrainEdits);
        nodes = List.copyOf(nodes);
        pendingCommands = List.copyOf(pendingCommands);
        pages = List.copyOf(pages);
        baselinePages = List.copyOf(baselinePages);
        evictedFloors = List.copyOf(evictedFloors);
        int pageCount =
                ((config.bounds().sizeX() + 15) / 16) * ((config.bounds().sizeZ() + 15) / 16);
        checkFloorPages(baselinePages, pageCount);
        checkFloorPages(evictedFloors, pageCount);
        pendingRebuild = List.copyOf(pendingRebuild);
        pendingFootprints = List.copyOf(pendingFootprints);
        pendingEdits = List.copyOf(pendingEdits);
        if (pendingEdits.size() % 2 != 0) {
            throw new IllegalArgumentException("pending terrain edits come in pairs");
        }
        if (pendingFootprints.size() % 4 != 0) {
            throw new IllegalArgumentException("pending footprint changes come in fours");
        }
    }

    private static void checkFloorPages(List<BaselinePage> pages, int pageCount) {
        int previous = -1;
        for (BaselinePage page : pages) {
            if (page.index() <= previous || page.index() >= pageCount) {
                throw new IllegalArgumentException("placement floor pages must be in bounds and in page order");
            }
            previous = page.index();
        }
    }

    /**
     * Snapshot without the pages whose rebuild still waited for the paced tick: the restored match calls no page
     * change for them (a save from before this section, or one taken with nothing waiting).
     */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury,
            List<Long> terrainEdits,
            List<NodeStore.Saved> nodes,
            List<BuildingStore.Saved> buildings,
            List<Long> ledger,
            List<CarryStore.Saved> carried,
            PlaySnapshot play,
            List<TemplateBinding> templateBindings,
            PageResidency.@Nullable Saved residency) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                terrainEdits,
                nodes,
                buildings,
                ledger,
                carried,
                play,
                templateBindings,
                residency,
                List.of());
    }

    /** Snapshot from without saved placement baselines. */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury,
            List<Long> terrainEdits,
            List<NodeStore.Saved> nodes,
            List<BuildingStore.Saved> buildings,
            List<Long> ledger,
            List<CarryStore.Saved> carried,
            PlaySnapshot play,
            List<TemplateBinding> templateBindings,
            PageResidency.@Nullable Saved residency,
            List<Integer> pendingRebuild,
            List<Integer> pendingFootprints,
            List<Integer> pendingEdits) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                terrainEdits,
                nodes,
                buildings,
                ledger,
                carried,
                play,
                templateBindings,
                residency,
                List.of(),
                List.of(),
                pendingRebuild,
                pendingFootprints,
                pendingEdits);
    }

    /** Snapshot from before the terrain edits still waiting for their page's rebuild were kept. */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury,
            List<Long> terrainEdits,
            List<NodeStore.Saved> nodes,
            List<BuildingStore.Saved> buildings,
            List<Long> ledger,
            List<CarryStore.Saved> carried,
            PlaySnapshot play,
            List<TemplateBinding> templateBindings,
            PageResidency.@Nullable Saved residency,
            List<Integer> pendingRebuild,
            List<Integer> pendingFootprints) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                terrainEdits,
                nodes,
                buildings,
                ledger,
                carried,
                play,
                templateBindings,
                residency,
                pendingRebuild,
                pendingFootprints,
                List.of());
    }

    /** Snapshot from before the footprint changes still waiting for their page's rebuild were kept. */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury,
            List<Long> terrainEdits,
            List<NodeStore.Saved> nodes,
            List<BuildingStore.Saved> buildings,
            List<Long> ledger,
            List<CarryStore.Saved> carried,
            PlaySnapshot play,
            List<TemplateBinding> templateBindings,
            PageResidency.@Nullable Saved residency,
            List<Integer> pendingRebuild) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                terrainEdits,
                nodes,
                buildings,
                ledger,
                carried,
                play,
                templateBindings,
                residency,
                pendingRebuild,
                List.of());
    }

    /** Snapshot from before open-world page residency (M13 §2.3): no residency section. */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury,
            List<Long> terrainEdits,
            List<NodeStore.Saved> nodes,
            List<BuildingStore.Saved> buildings,
            List<Long> ledger,
            List<CarryStore.Saved> carried,
            PlaySnapshot play,
            List<TemplateBinding> templateBindings) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                terrainEdits,
                nodes,
                buildings,
                ledger,
                carried,
                play,
                templateBindings,
                null);
    }

    /** Snapshot without a persisted session table; live building references require bindings before restore. */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury,
            List<Long> terrainEdits,
            List<NodeStore.Saved> nodes,
            List<BuildingStore.Saved> buildings,
            List<Long> ledger,
            List<CarryStore.Saved> carried,
            PlaySnapshot play) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                terrainEdits,
                nodes,
                buildings,
                ledger,
                carried,
                play,
                List.of());
    }

    /** A snapshot from before victory and computer players (MATCH-01, AI-01). */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury,
            List<Long> terrainEdits,
            List<NodeStore.Saved> nodes,
            List<BuildingStore.Saved> buildings,
            List<Long> ledger,
            List<CarryStore.Saved> carried) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                terrainEdits,
                nodes,
                buildings,
                ledger,
                carried,
                PlaySnapshot.EMPTY);
    }

    /** A snapshot from before gathering (ECO-05): no ledger, no loads. */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury,
            List<Long> terrainEdits,
            List<NodeStore.Saved> nodes,
            List<BuildingStore.Saved> buildings) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                terrainEdits,
                nodes,
                buildings,
                List.of(),
                List.of());
    }

    /** A snapshot from before buildings (BLD-01). */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury,
            List<Long> terrainEdits,
            List<NodeStore.Saved> nodes) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                terrainEdits,
                nodes,
                List.of());
    }

    /** A snapshot from before resource nodes (ECO-02). */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury,
            List<Long> terrainEdits) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                terrainEdits,
                List.of());
    }

    /** A snapshot from before the core edited terrain (M3 T5). */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                List.of());
    }

    /** A snapshot from before the economy (ECO-01): no treasury. */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup) {
        this(config, tick, templateSetHash, slots, units, pendingCommands, pages, paths, nextGroup, List.of());
    }

    /** A snapshot from before group orders (ORD-02): the next group id is the first. */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths) {
        this(config, tick, templateSetHash, slots, units, pendingCommands, pages, paths, MatchState.FIRST_GROUP);
    }

    /** A snapshot with no path request in flight. */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages) {
        this(config, tick, templateSetHash, slots, units, pendingCommands, pages, PathStore.Queue.EMPTY);
    }

    /** A snapshot without terrain pages. */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands) {
        this(config, tick, templateSetHash, slots, units, pendingCommands, List.of());
    }
}
