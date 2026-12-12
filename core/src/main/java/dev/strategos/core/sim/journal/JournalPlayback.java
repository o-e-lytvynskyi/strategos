package dev.strategos.core.sim.journal;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.FactionPresentation;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.protocol.MatchStateMsg;
import dev.strategos.core.protocol.ReplaySource;
import dev.strategos.core.protocol.TerritoryUpdate;
import dev.strategos.core.protocol.VisionDelta;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.TerritoryGrid;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.TickInputs;
import dev.strategos.core.sim.civ.RuleCatalogue;
import dev.strategos.core.sim.replicate.ReplicationService;
import dev.strategos.core.sim.replicate.Visibility;
import dev.strategos.core.sim.territory.TerritoryUpdates;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;

/** Drives the same authoritative simulation that recorded the journal. */
@CoreApi
public final class JournalPlayback implements ReplaySource {
    private final Journal journal;
    private final TemplateSet templates;
    private final RuleCatalogue catalogue;
    private MatchCore core;
    private int segmentIndex;
    private int nextInput;
    private long[] checkpointTicks = new long[0];
    private long[] checkpointHashes = new long[0];
    private @Nullable TerritoryGrid projectedTerritory;
    private int territoryVersion;
    private long projectedTerritoryVersion;

    public JournalPlayback(Journal journal, TemplateSet templates, RuleCatalogue catalogue) {
        this.journal = journal;
        this.templates = templates;
        this.catalogue = catalogue;
        SeekResult result = restore(journal.startTick());
        core = result.core();
        positionAt(result.segmentIndex());
    }

    /** Select the recording's original content before restoring any simulation state. */
    public static JournalPlayback open(Journal journal, TemplateSet... available) throws TemplateMismatchException {
        var start = journal.start();
        for (TemplateSet templates : available) {
            if (ReplayDriver.matchesTemplates(start, templates)) {
                return new JournalPlayback(journal, templates, RuleCatalogue.DEFAULT);
            }
        }
        throw new TemplateMismatchException(start.templateSetHash());
    }

    @CoreApi
    public static final class TemplateMismatchException extends IOException {
        private TemplateMismatchException(long hash) {
            super("Replay requires template set " + Long.toUnsignedString(hash, 16));
        }
    }

    @Override
    public long startTick() {
        return journal.startTick();
    }

    @Override
    public long endTick() {
        return journal.lastTick();
    }

    @Override
    public long tick() {
        return core.queries().tick();
    }

    @Override
    public int segmentCount() {
        return journal.segments().size();
    }

    @Override
    public int segmentIndex() {
        return segmentIndex;
    }

    @Override
    public long segmentStart(int index) {
        return journal.segments().get(index).startTick();
    }

    @Override
    public int sizeX() {
        return core.queries().config().bounds().sizeX();
    }

    @Override
    public int sizeZ() {
        return core.queries().config().bounds().sizeZ();
    }

    @Override
    public FactionPresentation presentation() {
        return core.queries().presentation();
    }

    @Override
    public void seekToTick(long tick) {
        SeekResult result = restore(tick);
        core = result.core();
        positionAt(result.segmentIndex());
    }

    private SeekResult restore(long tick) {
        SeekResult result = ReplayDriver.seekToTick(journal, tick, templates, catalogue);
        if (!result.checkpointsMatched()) {
            throw new IllegalStateException("Replay diverged at tick " + result.firstDivergentCheckpoint());
        }
        return result;
    }

    private void positionAt(int index) {
        segmentIndex = index;
        Journal.Segment segment = journal.segments().get(index);
        checkpointTicks = segment.checkpointTicks();
        checkpointHashes = segment.checkpointHashes();
        List<TickInputs> ticks = segment.nonEmptyTicks();
        nextInput = 0;
        while (nextInput < ticks.size() && ticks.get(nextInput).tick() <= tick()) nextInput++;
    }

    @Override
    public void step() {
        if (tick() == endTick()) return;
        long nextTick = tick() + 1;
        List<TickInputs> recorded = journal.segments().get(segmentIndex).nonEmptyTicks();
        core.step(
                nextInput < recorded.size() && recorded.get(nextInput).tick() == nextTick
                        ? recorded.get(nextInput++)
                        : TickInputs.empty(nextTick));
        int checkpoint = Arrays.binarySearch(checkpointTicks, nextTick);
        if (checkpoint >= 0 && core.stateHash() != checkpointHashes[checkpoint]) {
            throw new IllegalStateException("Replay diverged at tick " + nextTick);
        }
        if (segmentIndex + 1 < segmentCount() && nextTick == segmentStart(segmentIndex + 1)) {
            positionAt(journal.segmentIndexForTick(nextTick));
        }
    }

    @Override
    public Frame frame(int matchId, boolean reset) {
        MatchQueries q = core.queries();
        List<FactionState> factions = new ArrayList<>();
        for (int i = 0; i < q.config().factions(); i++) {
            factions.add(ReplicationService.factionState(q, matchId, new FactionSlot(i)));
        }
        var results = q.matchResults();
        var clock = new MatchStateMsg(
                matchId,
                results == null ? MatchStateMsg.Lifecycle.RUNNING : MatchStateMsg.Lifecycle.ENDED,
                tick(),
                results,
                q.factionLooks());
        VisionDelta vision = null;
        var system = core.vision();
        if (reset && system != null) {
            var grid = system.grid(0);
            int[] cells = IntStream.range(0, grid.cellsX() * grid.cellsZ()).toArray();
            vision = new VisionDelta(matchId, tick(), grid.cellsX(), grid.cellsZ(), true, cells, cells);
        }
        if (reset) {
            projectedTerritory = null;
            territoryVersion = 0;
            projectedTerritoryVersion = 0;
        }
        List<TerritoryUpdate> territory = List.of();
        TerritoryGrid grid = core.territory();
        long version = core.territoryVersion();
        if (grid != null && version != projectedTerritoryVersion) {
            territory = TerritoryUpdates.encode(matchId, tick(), ++territoryVersion, projectedTerritory, grid);
            TerritoryGrid previous = projectedTerritory;
            if (previous == null) previous = new TerritoryGrid(grid.tilesX(), grid.tilesZ());
            previous.copyFrom(grid);
            projectedTerritory = previous;
            projectedTerritoryVersion = version;
        }
        return new Frame(
                clock,
                ReplicationService.summary(q, matchId, null, Visibility.ALL),
                ReplicationService.buildingState(q, matchId, null),
                ReplicationService.depositState(q, matchId),
                List.copyOf(factions),
                vision,
                territory);
    }
}
