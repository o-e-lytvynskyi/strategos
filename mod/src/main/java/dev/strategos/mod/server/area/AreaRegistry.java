package dev.strategos.mod.server.area;

import dev.strategos.core.sim.TerrainPage;
import dev.strategos.mod.server.match.MatchRefusedException;
import dev.strategos.mod.server.match.MatchRegionIndex;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-owned registry of open-world areas (MAP-06, M13 §2.7). Backed by {@link AreaData} in the overworld's saved
 * data, indexing every live area by its {@link dev.strategos.core.sim.space.ChunkMask} in {@link MatchRegionIndex}, and
 * holding pregenerated {@link TerrainPage}s in memory for slice b's match creation. Server thread only.
 */
public final class AreaRegistry {
    private static final Logger LOG = LoggerFactory.getLogger(AreaRegistry.class);

    private final Function<ResourceKey<Level>, MatchRegionIndex> regions;
    private final Map<Integer, Map<Integer, TerrainPage>> capturedPages = new HashMap<>();
    private @Nullable AreaData persisted;

    public AreaRegistry(Function<ResourceKey<Level>, MatchRegionIndex> regions) {
        this.regions = regions;
    }

    /** An in-memory registry backed by a fresh {@link AreaData}, for L2 unit tests without a server. */
    public static AreaRegistry inMemory(Function<ResourceKey<Level>, MatchRegionIndex> regions) {
        return fromData(new AreaData(), regions);
    }

    /** Wraps an already-loaded {@link AreaData} and indexes all of its live areas, for restart tests. */
    public static AreaRegistry fromData(AreaData data, Function<ResourceKey<Level>, MatchRegionIndex> regions) {
        AreaRegistry registry = new AreaRegistry(regions);
        registry.persisted = data;
        if (data.quarantineReason() == null) {
            for (AreaRecord record : data.records()) {
                if (record.isLive()) {
                    regions.apply(record.level()).addArea(record.id(), record.shape());
                }
            }
        }
        return registry;
    }

    /** Loads persisted areas on server start and indexes every live (non-{@link AreaState#RELEASED}) area. */
    public void loadPersisted(MinecraftServer server) {
        AreaData data = AreaData.loadFromStorage(server.overworld(), System.currentTimeMillis());
        persisted = data;
        if (data.quarantineReason() != null) {
            LOG.error("The area registry is quarantined, so no saved area loads: {}", data.quarantineReason());
            return;
        }
        for (AreaRecord record : data.records()) {
            if (record.isLive()) {
                regions.apply(record.level()).addArea(record.id(), record.shape());
            }
        }
    }

    /** Returns the persisted {@link AreaData}, quarantined or not; null before server start. */
    public @Nullable AreaData persisted() {
        return persisted;
    }

    /**
     * Claims a new open-world area on {@code level} under {@code name}, validating name uniqueness, 2-chunk mask
     * spacing against live areas on {@code level}, and non-overlap with matches/arena slots.
     */
    public AreaRecord claim(ResourceKey<Level> level, String name, AreaShape shape) {
        AreaShapes.validateName(name);
        AreaData data = usableData();
        if (byName(name) != null) {
            throw new AreaShapes.Refusal(
                    "area '" + name + "' already exists", "strategos.area.error.duplicate_name", name);
        }
        AreaShapes.checkPlacement(shape, regions.apply(level));
        int id = data.allocateId();
        AreaRecord record = new AreaRecord(id, name, level, shape, AreaState.CLAIMING, 0);
        data.put(record);
        regions.apply(level).addArea(id, shape);
        return record;
    }

    /**
     * Releases a {@link AreaState#READY} area: marks it {@link AreaState#RELEASED} (keeping the record for history while
     * freeing its name), drops it from {@link MatchRegionIndex}, and discards its pregenerated page cache.
     */
    public AreaRecord release(String name) {
        AreaData data = usableData();
        AreaRecord record = byName(name);
        if (record == null) {
            throw new AreaShapes.Refusal("no live area named '" + name + "'", "strategos.area.error.not_found", name);
        }
        // HOOK (M13 T9 slice b): if state == IN_MATCH, end & dispose the area's match, remove level-alive and follow
        // tickets, and delete the area's AreaTerrainStore before marking RELEASED.
        if (record.state() != AreaState.READY) {
            throw new AreaShapes.Refusal(
                    "area '" + name + "' is " + record.state() + " and cannot be released",
                    "strategos.area.error.not_ready",
                    name,
                    record.state().name());
        }
        AreaRecord released = record.withState(AreaState.RELEASED);
        data.put(released);
        regions.apply(record.level()).removeArea(record.id());
        capturedPages.remove(record.id());
        return released;
    }

    /** Updates and marks dirty the pregeneration cursor of a {@link AreaState#CLAIMING} area. */
    public void updateCursor(int areaId, int cursor) {
        AreaData data = usableData();
        AreaRecord record = data.record(areaId);
        if (record == null || record.state() != AreaState.CLAIMING) {
            return;
        }
        if (record.pregenCursor() != cursor) {
            data.put(record.withPregenCursor(cursor));
        }
    }

    /** Transitions a {@link AreaState#CLAIMING} area to {@link AreaState#READY} with its cursor at the end. */
    public void markReady(int areaId) {
        AreaData data = usableData();
        AreaRecord record = data.record(areaId);
        if (record == null || record.state() != AreaState.CLAIMING) {
            return;
        }
        data.put(record.withStateAndCursor(AreaState.READY, record.shape().chunkCount()));
    }

    public void putCapturedPage(int areaId, int pageIndex, TerrainPage page) {
        capturedPages.computeIfAbsent(areaId, k -> new HashMap<>()).put(pageIndex, page);
    }

    public @Nullable TerrainPage capturedPage(int areaId, int pageIndex) {
        Map<Integer, TerrainPage> pages = capturedPages.get(areaId);
        return pages == null ? null : pages.get(pageIndex);
    }

    public Map<Integer, TerrainPage> capturedPages(int areaId) {
        Map<Integer, TerrainPage> pages = capturedPages.get(areaId);
        return pages == null ? Map.of() : Map.copyOf(pages);
    }

    public int capturedPageCount(int areaId) {
        Map<Integer, TerrainPage> pages = capturedPages.get(areaId);
        return pages == null ? 0 : pages.size();
    }

    /** All records in id order, including {@link AreaState#RELEASED} history. */
    public List<AreaRecord> all() {
        AreaData data = persisted;
        return data == null ? List.of() : List.copyOf(data.records());
    }

    /** All live (non-{@link AreaState#RELEASED}) records in id order. */
    public List<AreaRecord> live() {
        List<AreaRecord> result = new ArrayList<>();
        for (AreaRecord r : all()) {
            if (r.isLive()) {
                result.add(r);
            }
        }
        return result;
    }

    /** All {@link AreaState#CLAIMING} records in id order. */
    public List<AreaRecord> claiming() {
        List<AreaRecord> result = new ArrayList<>();
        for (AreaRecord r : all()) {
            if (r.state() == AreaState.CLAIMING) {
                result.add(r);
            }
        }
        return result;
    }

    public @Nullable AreaRecord byId(int id) {
        AreaData data = persisted;
        return data == null ? null : data.record(id);
    }

    /** Live area by name (released records free their name and are not returned here). */
    public @Nullable AreaRecord byName(String name) {
        for (AreaRecord r : all()) {
            if (r.isLive() && r.name().equals(name)) {
                return r;
            }
        }
        return null;
    }

    /** Test-only cleanup: removes a live or claiming area completely from index, cache and saved data. */
    public void removeForTest(int areaId) {
        AreaData data = persisted;
        if (data == null || data.quarantineReason() != null) {
            return;
        }
        AreaRecord record = data.record(areaId);
        if (record != null) {
            if (record.isLive()) {
                regions.apply(record.level()).removeArea(areaId);
            }
            data.removeForTest(areaId);
        }
        capturedPages.remove(areaId);
    }

    public void shutdown() {
        capturedPages.clear();
        persisted = null;
    }

    private AreaData usableData() {
        AreaData data = persisted;
        if (data == null) {
            throw new MatchRefusedException("areas are not loaded yet");
        }
        if (data.quarantineReason() != null) {
            throw new MatchRefusedException("areas are off: " + data.quarantineReason());
        }
        return data;
    }
}
