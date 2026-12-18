package dev.strategos.core.protocol;

import dev.strategos.core.shared.CoreApi;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** A local replay's simulation-facing operations and omniscient client projection. */
@CoreApi
public interface ReplaySource {
    long startTick();

    long endTick();

    long tick();

    int segmentCount();

    int segmentIndex();

    long segmentStart(int index);

    int sizeX();

    int sizeZ();

    FactionPresentation presentation();

    void seekToTick(long tick);

    void step();

    Frame frame(int matchId, boolean reset);

    @CoreApi
    record Frame(
            MatchStateMsg clock,
            UnitSummary units,
            BuildingState buildings,
            DepositState deposits,
            List<FactionState> factions,
            @Nullable VisionDelta vision,
            List<TerritoryUpdate> territory) {}
}
