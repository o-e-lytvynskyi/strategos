package dev.strategos.core.sim;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.sim.replicate.BuildingMemories;
import dev.strategos.core.sim.replicate.BuildingMemory;
import dev.strategos.core.sim.vision.VisionGrid;
import java.util.List;

/** Saved fog knowledge beyond the legacy solo vision state. */
@CoreApi
public record FogSnapshot(List<Long> received, List<BuildingMemory> memories) {
    public static final int MAX_RECEIVED_WORDS =
            (FactionSlot.MAX + 1) * ((cells(MatchBounds.MAX_SIZE) * cells(MatchBounds.MAX_SIZE) + 63) / 64);
    public static final FogSnapshot EMPTY = new FogSnapshot(List.of());

    public FogSnapshot(List<Long> received) {
        this(received, List.of());
    }

    public FogSnapshot {
        if (received.size() > MAX_RECEIVED_WORDS) {
            throw new IllegalArgumentException("too many received exploration words");
        }
        if (memories.size() > MatchConfig.MAX_FACTIONS) {
            throw new IllegalArgumentException("too many faction building memories");
        }
        received = List.copyOf(received);
        memories = List.copyOf(memories);
    }

    void validate(MatchConfig config, long tick) {
        if (!memories.isEmpty()) new BuildingMemories(config).restore(memories, tick);
        if (received.isEmpty()) return;
        int cells = cells(config.bounds().sizeX()) * cells(config.bounds().sizeZ());
        int words = (cells + 63) / 64;
        if (received.size() != config.factions() * words) {
            throw new IllegalArgumentException("invalid received exploration length");
        }
        int tail = cells & 63;
        if (tail == 0) return;
        for (int f = 1; f <= config.factions(); f++) {
            if ((received.get(f * words - 1) >>> tail) != 0) {
                throw new IllegalArgumentException("received exploration outside the map");
            }
        }
    }

    private static int cells(int blocks) {
        return VisionGrid.cellOf(blocks - 1) + 1;
    }
}
