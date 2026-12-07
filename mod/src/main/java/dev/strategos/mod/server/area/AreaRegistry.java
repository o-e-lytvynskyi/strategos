package dev.strategos.mod.server.area;

import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.mod.server.match.MatchRefusedException;
import dev.strategos.mod.server.match.MatchRegionIndex;
import dev.strategos.mod.server.persist.AreaTerrainStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.IntConsumer;
import net.minecraft.Util;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-owned registry of open-world areas (MAP-06, M13 §2.7). Backed by {@link AreaData} in the overworld's saved
 * data, indexing every live area by its {@link dev.strategos.core.sim.space.ChunkMask} in {@link MatchRegionIndex}, and
 * writing pregenerated {@link TerrainPage} slices to {@link AreaTerrainStore} keyed by area id. Server thread only.
 */
public final class AreaRegistry {
    private static final Logger LOG = LoggerFactory.getLogger(AreaRegistry.class);

    /** Where an area's {@link AreaTerrainStore} is opened and deleted. */
    public interface StoreAccess {
        AreaTerrainStore open(AreaRecord record);

        void delete(int areaId) throws IOException;

        static StoreAccess forServer(MinecraftServer server) {
            return new StoreAccess() {
                @Override
                public AreaTerrainStore open(AreaRecord record) {
                    return AreaTerrainStore.open(server, record.id(), storeBounds(record.shape()));
                }

                @Override
                public void delete(int areaId) throws IOException {
                    AreaTerrainStore.deleteDirectory(AreaTerrainStore.directory(server, areaId));
                }
            };
        }

        static StoreAccess inDirectory(Path root) {
            return new StoreAccess() {
                @Override
                public AreaTerrainStore open(AreaRecord record) {
                    AreaTerrainStore store = AreaTerrainStore.create(
                            root.resolve(String.valueOf(record.id())),
                            storeBounds(record.shape()),
                            task -> CompletableFuture.runAsync(task, Util.ioPool()),
                            msg -> LOG.warn("[area #{}] {}", record.id(), msg));
                    store.load();
                    return store;
                }

                @Override
                public void delete(int areaId) throws IOException {
                    AreaTerrainStore.deleteDirectory(root.resolve(String.valueOf(areaId)));
                }
            };
        }

        private static MatchBounds storeBounds(AreaShape shape) {
            return new MatchBounds(shape.sizeX(), shape.sizeZ(), 0, 128, 0, shape.mask());
        }
    }

    private final Function<ResourceKey<Level>, MatchRegionIndex> regions;
    private final @Nullable StoreAccess storeAccess;
    private final Map<Integer, AreaTerrainStore> activeStores = new HashMap<>();
    /** Loaded read-only stores of READY and IN_MATCH areas, opened once per area for slice and count queries. */
    private final Map<Integer, AreaTerrainStore> readStores = new HashMap<>();

    private IntConsumer matchDisposer = areaId -> {};
    private @Nullable AreaData persisted;

    public AreaRegistry(Function<ResourceKey<Level>, MatchRegionIndex> regions) {
        this(regions, null);
    }

    public AreaRegistry(Function<ResourceKey<Level>, MatchRegionIndex> regions, @Nullable StoreAccess storeAccess) {
        this.regions = regions;
        this.storeAccess = storeAccess;
    }

    /** Server-backed registry storing pregenerated pages under {@code <world>/data/strategos/areas/<areaId>/}. */
    public static AreaRegistry forServer(
            MinecraftServer server, Function<ResourceKey<Level>, MatchRegionIndex> regions) {
        return new AreaRegistry(regions, StoreAccess.forServer(server));
    }

    /** An in-memory registry backed by a fresh {@link AreaData}, for L2 unit tests without a server. */
    public static AreaRegistry inMemory(Function<ResourceKey<Level>, MatchRegionIndex> regions) {
        return fromData(new AreaData(), regions);
    }

    /** Wraps an already-loaded {@link AreaData} and indexes all of its live areas, for restart tests. */
    public static AreaRegistry fromData(AreaData data, Function<ResourceKey<Level>, MatchRegionIndex> regions) {
        return fromData(data, regions, null);
    }

    /** Wraps {@code data} with a {@link StoreAccess} so pregenerated pages persist across restarts. */
    public static AreaRegistry fromData(
            AreaData data, Function<ResourceKey<Level>, MatchRegionIndex> regions, @Nullable StoreAccess storeAccess) {
        AreaRegistry registry = new AreaRegistry(regions, storeAccess);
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

    /** Wires disposal of a running match when an {@link AreaState#IN_MATCH} area is released. */
    public void onReleaseMatch(IntConsumer matchDisposer) {
        this.matchDisposer = matchDisposer;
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
     * Releases a {@link AreaState#READY} or {@link AreaState#IN_MATCH} area: ends and disposes any active match, removes
     * its level-alive and follow tickets, protection, and region index entries, deletes its {@link AreaTerrainStore},
     * and marks the record {@link AreaState#RELEASED} (freeing its name while keeping history).
     */
    public AreaRecord release(String name) {
        AreaData data = usableData();
        AreaRecord record = byName(name);
        if (record == null) {
            throw new AreaShapes.Refusal("no live area named '" + name + "'", "strategos.area.error.not_found", name);
        }
        if (record.state() == AreaState.CLAIMING) {
            throw new AreaShapes.Refusal(
                    "area '" + name + "' is " + record.state() + " and cannot be released",
                    "strategos.area.error.not_ready",
                    name,
                    record.state().name());
        }
        if (record.state() == AreaState.IN_MATCH) {
            matchDisposer.accept(record.id());
            AreaRecord after = data.record(record.id());
            if (after != null) {
                record = after;
            }
        }
        AreaTerrainStore active = activeStores.remove(record.id());
        if (active != null) {
            active.awaitPendingWrites();
            active.releaseRestoreCache();
        }
        dropReadStore(record.id());
        if (storeAccess != null) {
            try {
                storeAccess.delete(record.id());
            } catch (IOException e) {
                LOG.warn("Failed to delete terrain store for released area #{}", record.id(), e);
            }
        }
        AreaRecord released = record.withState(AreaState.RELEASED);
        data.put(released);
        regions.apply(record.level()).removeArea(record.id());
        return released;
    }

    /** Transitions a {@link AreaState#READY} area to {@link AreaState#IN_MATCH}. */
    public AreaRecord markInMatch(int areaId) {
        AreaData data = usableData();
        AreaRecord record = data.record(areaId);
        if (record == null || record.state() != AreaState.READY) {
            throw new MatchRefusedException(
                    "area #" + areaId + " is " + (record == null ? "missing" : record.state()) + ", not READY");
        }
        AreaRecord updated = record.withState(AreaState.IN_MATCH);
        data.put(updated);
        return updated;
    }

    /** Returns an {@link AreaState#IN_MATCH} area to {@link AreaState#READY} when its match is disposed without release. */
    public void markReadyAfterMatch(int areaId) {
        AreaData data = persisted;
        if (data == null || data.quarantineReason() != null) {
            return;
        }
        AreaRecord record = data.record(areaId);
        if (record != null && record.state() == AreaState.IN_MATCH) {
            data.put(record.withState(AreaState.READY));
        }
    }

    /**
     * Returns every {@link AreaState#IN_MATCH} area whose id is not in {@code withMatch} to {@link AreaState#READY}: a
     * match that does not survive a server stop (one that is not saved) leaves its area free, and a crash that lost
     * the match record does too.
     */
    public void readyUnmatched(Set<Integer> withMatch) {
        AreaData data = persisted;
        if (data == null || data.quarantineReason() != null) {
            return;
        }
        for (AreaRecord record : List.copyOf(data.records())) {
            if (record.state() == AreaState.IN_MATCH && !withMatch.contains(record.id())) {
                data.put(record.withState(AreaState.READY));
            }
        }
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

    /**
     * Transitions a {@link AreaState#CLAIMING} area to {@link AreaState#READY} after flushing its staged store to disk.
     * Returns {@code false}, leaving the area CLAIMING with its store kept, when a region write failed (the next call
     * retries); {@code true} once the area is READY or was not CLAIMING.
     */
    public boolean markReady(int areaId) {
        AreaData data = usableData();
        AreaRecord record = data.record(areaId);
        if (record == null || record.state() != AreaState.CLAIMING) {
            return true;
        }
        AreaTerrainStore store = activeStores.get(areaId);
        if (store != null) {
            store.saveStaged();
            store.awaitPendingWrites();
            if (store.hasFailedWrites()) {
                return false;
            }
            activeStores.remove(areaId);
            store.releaseRestoreCache();
        }
        dropReadStore(areaId);
        data.put(record.withStateAndCursor(AreaState.READY, record.shape().chunkCount()));
        return true;
    }

    /** Whether {@code pageIndex} of {@code areaId} has completed its region write (true when nothing is staged). */
    public boolean isPageDurable(int areaId, int pageIndex) {
        AreaTerrainStore store = activeStores.get(areaId);
        return store == null || store.isPageDurable(pageIndex);
    }

    public void putCapturedPage(int areaId, int pageIndex, TerrainPage page) {
        AreaRecord record = byId(areaId);
        if (record == null || storeAccess == null) {
            return;
        }
        AreaTerrainStore store = activeStores.computeIfAbsent(areaId, id -> storeAccess.open(record));
        store.putCapturedPage(pageIndex, page.sliceHash(), page.slice());
    }

    /** Non-blocking flush of dirty pregeneration regions whose IO writer is idle. */
    public void flushCapturedIfIdle(int areaId) {
        AreaTerrainStore store = activeStores.get(areaId);
        if (store != null) {
            store.saveStagedIfIdle();
        }
    }

    /** Blocking flush of all staged pages for {@code areaId} (used before save/restart). */
    public void flushStore(int areaId) {
        AreaTerrainStore store = activeStores.get(areaId);
        if (store != null) {
            store.saveStaged();
            store.awaitPendingWrites();
        }
    }

    /** Flushes any in-progress claiming stores before server stop. */
    public void prepareSave() {
        for (AreaTerrainStore store : activeStores.values()) {
            store.saveStaged();
            store.awaitPendingWrites();
        }
    }

    public byte @Nullable [] capturedSlice(int areaId, int pageIndex) {
        AreaTerrainStore store = queryStore(areaId);
        return store == null ? null : store.capturedSlice(pageIndex);
    }

    public @Nullable TerrainPage capturedPage(int areaId, int pageIndex) {
        AreaRecord record = byId(areaId);
        byte[] slice = capturedSlice(areaId, pageIndex);
        if (record == null || slice == null) {
            return null;
        }
        int chunksX = record.shape().chunksX();
        return TerrainPage.rebuild(new PageCoord(pageIndex % chunksX, pageIndex / chunksX), slice);
    }

    public int capturedPageCount(int areaId) {
        AreaTerrainStore store = queryStore(areaId);
        return store == null ? 0 : store.capturedPageCount();
    }

    /** The in-progress store of a claiming area, else the area's cached loaded store (opened once). */
    private @Nullable AreaTerrainStore queryStore(int areaId) {
        AreaTerrainStore active = activeStores.get(areaId);
        if (active != null) {
            return active;
        }
        AreaTerrainStore cached = readStores.get(areaId);
        if (cached != null) {
            return cached;
        }
        AreaRecord record = byId(areaId);
        if (record == null || storeAccess == null) {
            return null;
        }
        AreaTerrainStore loaded = storeAccess.open(record);
        readStores.put(areaId, loaded);
        return loaded;
    }

    private void dropReadStore(int areaId) {
        AreaTerrainStore cached = readStores.remove(areaId);
        if (cached != null) {
            cached.releaseRestoreCache();
        }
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

    /** Test-only cleanup: removes a live or claiming area completely from index, store and saved data. */
    public void removeForTest(int areaId) {
        removeForTest(areaId, true);
    }

    /** Test-only cleanup that optionally preserves the on-disk {@link AreaTerrainStore} for restart simulation. */
    public void removeForTest(int areaId, boolean deleteStore) {
        AreaTerrainStore active = activeStores.remove(areaId);
        if (active != null) {
            active.awaitPendingWrites();
            active.releaseRestoreCache();
        }
        dropReadStore(areaId);
        if (deleteStore && storeAccess != null) {
            try {
                storeAccess.delete(areaId);
            } catch (IOException ignored) {
                // Best-effort cleanup of test store.
            }
        }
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
    }

    public void shutdown() {
        for (AreaTerrainStore store : activeStores.values()) {
            store.awaitPendingWrites();
            store.releaseRestoreCache();
        }
        activeStores.clear();
        for (AreaTerrainStore store : readStores.values()) {
            store.releaseRestoreCache();
        }
        readStores.clear();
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
