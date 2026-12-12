package dev.strategos.mod.server.persist;

import dev.strategos.core.diag.MatchLog;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.SliceSource;
import dev.strategos.core.sim.SummarySource;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageSummary;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import net.minecraft.Util;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Per-area disk store of open-world terrain slices and evicted {@link PageSummary} entries (M13 §2.3, §1.6 row 11 c,
 * MAP-06 T9). Region files ({@code r.<rx>.<rz>.bin}, 32 × 32 pages each) live under {@code
 * <world>/data/strategos/areas/<areaId>/}. Claim pregeneration writes captured slices here, and matches on the area
 * read and autosave them from here. Dirty detection and immutable gathering run on the server thread; canonical region
 * encoding and atomic writes run on {@link Util#ioPool()}.
 */
public final class AreaTerrainStore {
    private static final Logger LOG = LoggerFactory.getLogger(AreaTerrainStore.class);

    private static final byte STATE_ABSENT = 0;
    private static final byte STATE_RESIDENT = 1;
    private static final byte STATE_SUMMARY = 2;

    private final Path directory;
    private final int pagesX;
    private final int pagesZ;
    private final int regionsX;
    private final int regionsZ;
    private final Function<Runnable, CompletableFuture<Void>> ioRunner;
    private final Consumer<String> warnLog;

    private final byte[] lastState;
    private final long[] lastSliceHash;
    private final long[] lastInfHash;
    private final long[] lastLrgHash;
    private final long[] lastWtrHash; // 0: no water summary (PATH-14, format 3)
    private final byte[] durableState;
    private final long[] durableSliceHash;
    private final @Nullable CompletableFuture<Void>[] pendingWrites;
    private final @Nullable List<RegionFile.Entry>[] pendingRegionEntries;

    private final Map<Long, byte[]> slicesByHash = new HashMap<>();
    private final long[] stagedSliceHash;
    private final byte[] @Nullable [] stagedSlices;
    private final @Nullable PageSummary[] infantrySummaries;
    private final @Nullable PageSummary[] largeSummaries;
    private final @Nullable PageSummary[] waterSummaries;
    private final AtomicLong lastBatchEncodeNanos = new AtomicLong();
    /** Regions whose last write failed (set on the IO thread): rewritten at the next save even if unchanged. */
    private final AtomicIntegerArray failedWrites;

    private AreaTerrainStore(
            Path directory,
            MatchBounds bounds,
            Function<Runnable, CompletableFuture<Void>> ioRunner,
            Consumer<String> warnLog) {
        if (bounds.mask() == null) {
            throw new IllegalArgumentException("AreaTerrainStore requires a masked space");
        }
        this.directory = directory;
        this.pagesX = bounds.sizeX() >> 4;
        this.pagesZ = bounds.sizeZ() >> 4;
        int totalPages = pagesX * pagesZ;
        this.regionsX = (pagesX + RegionFile.REGION_SIDE - 1) >> RegionFile.REGION_SHIFT;
        this.regionsZ = (pagesZ + RegionFile.REGION_SIDE - 1) >> RegionFile.REGION_SHIFT;
        int totalRegions = regionsX * regionsZ;
        this.ioRunner = ioRunner;
        this.warnLog = warnLog;
        this.lastState = new byte[totalPages];
        this.lastSliceHash = new long[totalPages];
        this.lastInfHash = new long[totalPages];
        this.lastLrgHash = new long[totalPages];
        this.lastWtrHash = new long[totalPages];
        this.durableState = new byte[totalPages];
        this.durableSliceHash = new long[totalPages];
        @SuppressWarnings("unchecked")
        @Nullable CompletableFuture<Void>[] writes = new CompletableFuture[totalRegions];
        this.pendingWrites = writes;
        @SuppressWarnings("unchecked")
        @Nullable List<RegionFile.Entry>[] regionEntries = new List[totalRegions];
        this.pendingRegionEntries = regionEntries;
        this.failedWrites = new AtomicIntegerArray(totalRegions);
        this.stagedSliceHash = new long[totalPages];
        this.stagedSlices = new byte[totalPages][];
        this.infantrySummaries = new PageSummary[totalPages];
        this.largeSummaries = new PageSummary[totalPages];
        this.waterSummaries = new PageSummary[totalPages];
    }

    /** Store directory for area {@code areaId} inside {@code server}'s world folder. */
    public static Path directory(MinecraftServer server, int areaId) {
        return server.getWorldPath(LevelResource.ROOT)
                .resolve("data")
                .resolve("strategos")
                .resolve("areas")
                .resolve(String.valueOf(areaId));
    }

    /** Deletes {@code directory} and all files inside it if present. */
    public static void deleteDirectory(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(directory)) {
            List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
            for (Path p : paths) {
                Files.deleteIfExists(p);
            }
        }
    }

    /** Creates an empty store for area {@code areaId} (no directory created until first dirty write). */
    public static AreaTerrainStore create(MinecraftServer server, int areaId, MatchBounds bounds) {
        return create(
                directory(server, areaId),
                bounds,
                task -> CompletableFuture.runAsync(task, Util.ioPool()),
                msg -> LOG.warn("[area #{}] {}", areaId, msg));
    }

    /** Opens and loads an existing area's store. */
    public static AreaTerrainStore open(MinecraftServer server, int areaId, MatchBounds bounds) {
        AreaTerrainStore store = create(server, areaId, bounds);
        store.load();
        return store;
    }

    /** Opens and loads an existing area's store for match restore or match start. */
    public static AreaTerrainStore open(MinecraftServer server, int areaId, MatchBounds bounds, MatchLog log) {
        AreaTerrainStore store = create(
                directory(server, areaId),
                bounds,
                task -> CompletableFuture.runAsync(task, Util.ioPool()),
                msg -> log.warn(-1, "{}", msg));
        store.load();
        return store;
    }

    /** Testable factory without a Minecraft server. */
    public static AreaTerrainStore create(
            Path directory,
            MatchBounds bounds,
            Function<Runnable, CompletableFuture<Void>> ioRunner,
            Consumer<String> warnLog) {
        return new AreaTerrainStore(directory, bounds, ioRunner, warnLog);
    }

    public Path directory() {
        return directory;
    }

    /**
     * Reads every present region file in {@link #directory}. Any region whose CRC or format is invalid logs one warning
     * and leaves all of its pages missing without throwing.
     */
    public void load() {
        slicesByHash.clear();
        Arrays.fill(infantrySummaries, null);
        Arrays.fill(largeSummaries, null);
        Arrays.fill(waterSummaries, null);
        Arrays.fill(lastState, STATE_ABSENT);
        Arrays.fill(lastSliceHash, 0L);
        Arrays.fill(lastInfHash, 0L);
        Arrays.fill(lastLrgHash, 0L);
        Arrays.fill(lastWtrHash, 0L);
        Arrays.fill(durableState, STATE_ABSENT);
        Arrays.fill(durableSliceHash, 0L);

        if (!Files.isDirectory(directory)) {
            return;
        }
        for (int rz = 0; rz < regionsZ; rz++) {
            for (int rx = 0; rx < regionsX; rx++) {
                Path file = directory.resolve(RegionFile.fileName(rx, rz));
                if (!Files.isRegularFile(file)) {
                    continue;
                }
                List<RegionFile.Entry> entries;
                try {
                    byte[] raw = Files.readAllBytes(file);
                    entries = RegionFile.decode(raw, rx, rz, pagesX, pagesZ);
                } catch (IOException | RegionFile.DecodeException e) {
                    warnLog.accept("unreadable terrain region " + file.getFileName() + ": " + e.getMessage());
                    continue;
                }
                for (RegionFile.Entry e : entries) {
                    int p = e.pageIndex();
                    if (e.isResident()) {
                        byte[] slice = e.sliceBytes();
                        if (slice != null) {
                            slicesByHash.put(e.sliceHash(), slice);
                            lastState[p] = STATE_RESIDENT;
                            lastSliceHash[p] = e.sliceHash();
                            durableState[p] = STATE_RESIDENT;
                            durableSliceHash[p] = e.sliceHash();
                        }
                    } else if (e.isSummary()) {
                        PageSummary inf = e.infantry();
                        PageSummary lrg = e.large();
                        if (inf != null && lrg != null) {
                            infantrySummaries[p] = inf;
                            largeSummaries[p] = lrg;
                            PageSummary wtr = e.water();
                            waterSummaries[p] = wtr;
                            lastState[p] = STATE_SUMMARY;
                            lastInfHash[p] = inf.hash();
                            lastLrgHash[p] = lrg.hash();
                            lastWtrHash[p] = hashOf(wtr);
                            durableState[p] = STATE_SUMMARY;
                            durableSliceHash[p] = 0L;
                        }
                    }
                }
            }
        }
    }

    /** {@link SliceSource} backed by the resident slices loaded in {@link #load()}. */
    public SliceSource sliceSource() {
        return hash -> {
            byte[] bytes = slicesByHash.get(hash);
            return bytes == null ? null : bytes.clone();
        };
    }

    /** {@link SummarySource} backed by the summaries loaded in {@link #load()}. */
    public SummarySource summarySource() {
        return (page, mobility) -> {
            if (page < 0 || page >= infantrySummaries.length) {
                return null;
            }
            return switch (mobility) {
                case INFANTRY -> infantrySummaries[page];
                case LARGE -> largeSummaries[page];
                case NAVAL -> waterSummaries[page];
            };
        };
    }

    /** Releases decoded restore slices and summaries once core restore has installed them. */
    public void releaseRestoreCache() {
        slicesByHash.clear();
        Arrays.fill(stagedSlices, null);
        Arrays.fill(stagedSliceHash, 0L);
        Arrays.fill(infantrySummaries, null);
        Arrays.fill(largeSummaries, null);
        Arrays.fill(waterSummaries, null);
    }

    /** Stages a pregenerated resident page slice for persistence before a match begins. */
    public void putCapturedPage(int pageIndex, long sliceHash, byte[] sliceBytes) {
        if (pageIndex < 0 || pageIndex >= stagedSlices.length) {
            throw new IllegalArgumentException("page index " + pageIndex + " outside 0.." + stagedSlices.length);
        }
        if (sliceBytes.length == 0) {
            throw new IllegalArgumentException("captured slice bytes must be non-empty");
        }
        byte[] copy = sliceBytes.clone();
        stagedSliceHash[pageIndex] = sliceHash;
        stagedSlices[pageIndex] = copy;
        slicesByHash.put(sliceHash, copy);
    }

    /** Returns the captured/loaded slice bytes for {@code pageIndex}, or null if not yet captured or evicted. */
    public byte @Nullable [] capturedSlice(int pageIndex) {
        if (pageIndex < 0 || pageIndex >= stagedSlices.length) {
            return null;
        }
        byte[] staged = stagedSlices[pageIndex];
        if (staged != null) {
            return staged.clone();
        }
        if (lastState[pageIndex] == STATE_RESIDENT) {
            byte[] loaded = slicesByHash.get(lastSliceHash[pageIndex]);
            return loaded == null ? null : loaded.clone();
        }
        return null;
    }

    /** Total pages currently held as resident (either staged during pregeneration or loaded from disk). */
    public int capturedPageCount() {
        int count = 0;
        for (int p = 0; p < stagedSlices.length; p++) {
            if (stagedSlices[p] != null
                    || (lastState[p] == STATE_RESIDENT && slicesByHash.containsKey(lastSliceHash[p]))) {
                count++;
            }
        }
        return count;
    }

    /** Flushes any dirty staged pregeneration regions to disk, waiting on any busy region write. */
    public int saveStaged() {
        return saveStaged(true);
    }

    /** Flushes dirty staged pregeneration regions whose region writer is currently idle (non-blocking on tick). */
    public int saveStagedIfIdle() {
        return saveStaged(false);
    }

    private int saveStaged(boolean blockIfBusy) {
        pollCompletedWrites();
        lastBatchEncodeNanos.set(0L);
        int dirtyRegions = 0;
        for (int rz = 0; rz < regionsZ; rz++) {
            int zStart = rz << RegionFile.REGION_SHIFT;
            int zEnd = Math.min(pagesZ, zStart + RegionFile.REGION_SIDE);
            for (int rx = 0; rx < regionsX; rx++) {
                int xStart = rx << RegionFile.REGION_SHIFT;
                int xEnd = Math.min(pagesX, xStart + RegionFile.REGION_SIDE);
                int regionIndex = rz * regionsX + rx;
                if (failedWrites.get(regionIndex) == 0 && !isStagedRegionDirty(xStart, xEnd, zStart, zEnd)) {
                    continue;
                }
                CompletableFuture<Void> prev = pendingWrites[regionIndex];
                if (prev != null && !prev.isDone()) {
                    if (!blockIfBusy) {
                        continue;
                    }
                    prev.join();
                    pollCompletedWrites();
                }
                List<RegionFile.Entry> entries = gatherStagedRegion(xStart, xEnd, zStart, zEnd);
                failedWrites.set(regionIndex, 0);
                pendingRegionEntries[regionIndex] = entries;
                final int finalRx = rx;
                final int finalRz = rz;
                pendingWrites[regionIndex] = ioRunner.apply(() -> writeRegion(finalRx, finalRz, entries));
                dirtyRegions++;
            }
        }
        return dirtyRegions;
    }

    /** Whether {@code pageIndex}'s latest staged slice (or loaded state) has completed writing without failure. */
    public boolean isPageDurable(int pageIndex) {
        pollCompletedWrites();
        if (pageIndex < 0 || pageIndex >= stagedSlices.length) {
            return false;
        }
        if (stagedSlices[pageIndex] != null) {
            return durableState[pageIndex] == STATE_RESIDENT
                    && durableSliceHash[pageIndex] == stagedSliceHash[pageIndex];
        }
        return durableState[pageIndex] != STATE_ABSENT;
    }

    /** Whether any region write is currently in flight on the IO executor. */
    public boolean hasPendingWrites() {
        pollCompletedWrites();
        for (CompletableFuture<Void> f : pendingWrites) {
            if (f != null) {
                return true;
            }
        }
        return false;
    }

    /** Whether any region's most recent write failed and awaits retry. */
    public boolean hasFailedWrites() {
        pollCompletedWrites();
        for (int r = 0; r < failedWrites.length(); r++) {
            if (failedWrites.get(r) != 0) {
                return true;
            }
        }
        return false;
    }

    private void pollCompletedWrites() {
        for (int r = 0; r < pendingWrites.length; r++) {
            CompletableFuture<Void> f = pendingWrites[r];
            if (f == null || !f.isDone()) {
                continue;
            }
            List<RegionFile.Entry> written = pendingRegionEntries[r];
            pendingWrites[r] = null;
            pendingRegionEntries[r] = null;
            if (f.isCompletedExceptionally()) {
                failedWrites.set(r, 1);
            } else if (failedWrites.get(r) == 0 && written != null) {
                for (RegionFile.Entry e : written) {
                    int p = e.pageIndex();
                    if (e.isResident()) {
                        durableState[p] = STATE_RESIDENT;
                        durableSliceHash[p] = e.sliceHash();
                    } else if (e.isSummary()) {
                        durableState[p] = STATE_SUMMARY;
                        durableSliceHash[p] = 0L;
                    }
                }
            }
        }
    }

    private boolean isStagedRegionDirty(int xStart, int xEnd, int zStart, int zEnd) {
        for (int pz = zStart; pz < zEnd; pz++) {
            int row = pz * pagesX;
            for (int px = xStart; px < xEnd; px++) {
                int p = row + px;
                if (stagedSlices[p] != null
                        && (lastState[p] != STATE_RESIDENT || lastSliceHash[p] != stagedSliceHash[p])) {
                    return true;
                }
            }
        }
        return false;
    }

    private List<RegionFile.Entry> gatherStagedRegion(int xStart, int xEnd, int zStart, int zEnd) {
        List<RegionFile.Entry> entries = new ArrayList<>();
        for (int pz = zStart; pz < zEnd; pz++) {
            int row = pz * pagesX;
            for (int px = xStart; px < xEnd; px++) {
                int p = row + px;
                byte[] staged = stagedSlices[p];
                if (staged != null) {
                    long hash = stagedSliceHash[p];
                    entries.add(RegionFile.Entry.resident(p, hash, staged));
                    lastState[p] = STATE_RESIDENT;
                    lastSliceHash[p] = hash;
                    lastInfHash[p] = 0L;
                    lastLrgHash[p] = 0L;
                    lastWtrHash[p] = 0L;
                } else if (lastState[p] == STATE_RESIDENT) {
                    byte[] loaded = slicesByHash.get(lastSliceHash[p]);
                    if (loaded != null) {
                        entries.add(RegionFile.Entry.resident(p, lastSliceHash[p], loaded));
                    } else {
                        clearPage(p);
                    }
                } else if (lastState[p] == STATE_SUMMARY) {
                    PageSummary inf = infantrySummaries[p];
                    PageSummary lrg = largeSummaries[p];
                    if (inf != null && lrg != null) {
                        entries.add(RegionFile.Entry.summary(p, inf, lrg, waterSummaries[p]));
                    } else {
                        clearPage(p);
                    }
                }
            }
        }
        return entries;
    }

    private static long hashOf(@Nullable PageSummary summary) {
        return summary == null ? 0L : summary.hash();
    }

    /**
     * Server-thread autosave pass: compares each page's residency state and hashes against the last written values,
     * gathers immutable bytes/summaries for every dirty region, awaits any in-flight write for that region, and queues
     * encoding + atomic write on {@link #ioRunner}. Returns the number of dirty regions queued.
     */
    public int saveDirty(MatchQueries queries) {
        pollCompletedWrites();
        lastBatchEncodeNanos.set(0L);
        int dirtyRegions = 0;
        for (int rz = 0; rz < regionsZ; rz++) {
            int zStart = rz << RegionFile.REGION_SHIFT;
            int zEnd = Math.min(pagesZ, zStart + RegionFile.REGION_SIDE);
            for (int rx = 0; rx < regionsX; rx++) {
                int xStart = rx << RegionFile.REGION_SHIFT;
                int xEnd = Math.min(pagesX, xStart + RegionFile.REGION_SIDE);
                int regionIndex = rz * regionsX + rx;
                if (holdsUnpublishedStoredPage(queries, xStart, xEnd, zStart, zEnd)) {
                    continue; // its stored terrain is not in the match yet: writing now would erase it
                }
                if (failedWrites.get(regionIndex) == 0 && !isRegionDirty(queries, xStart, xEnd, zStart, zEnd)) {
                    continue;
                }
                List<RegionFile.Entry> entries = gatherRegion(queries, xStart, xEnd, zStart, zEnd);
                CompletableFuture<Void> prev = pendingWrites[regionIndex];
                if (prev != null && !prev.isDone()) {
                    prev.join();
                    pollCompletedWrites();
                }
                failedWrites.set(regionIndex, 0);
                pendingRegionEntries[regionIndex] = entries;
                final int finalRx = rx;
                final int finalRz = rz;
                pendingWrites[regionIndex] = ioRunner.apply(() -> writeRegion(finalRx, finalRz, entries));
                dirtyRegions++;
            }
        }
        return dirtyRegions;
    }

    /** Awaits all pending region writes; called on server stop, match unload, or disposal. */
    public void awaitPendingWrites() {
        for (CompletableFuture<Void> f : pendingWrites) {
            if (f != null && !f.isDone()) {
                try {
                    f.join();
                } catch (RuntimeException ignored) {
                    // pollCompletedWrites records exceptional completion via failedWrites.
                }
            }
        }
        pollCompletedWrites();
    }

    /** Total CPU nanoseconds spent in {@link RegionFile#encode} across the last {@link #saveDirty} batch. */
    long lastBatchEncodeNanos() {
        return lastBatchEncodeNanos.get();
    }

    /**
     * Whether the region has a page the match has not published yet but the store holds. A match made on a
     * pregenerated area saves while its first pages are still being built from the store; writing the region then
     * would find those pages absent and delete the area's terrain.
     */
    private boolean holdsUnpublishedStoredPage(MatchQueries queries, int xStart, int xEnd, int zStart, int zEnd) {
        for (int pz = zStart; pz < zEnd; pz++) {
            int row = pz * pagesX;
            for (int px = xStart; px < xEnd; px++) {
                int p = row + px;
                if (queries.pageState(p) == MatchQueries.PageState.UNPUBLISHED && lastState[p] != STATE_ABSENT) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isRegionDirty(MatchQueries queries, int xStart, int xEnd, int zStart, int zEnd) {
        for (int pz = zStart; pz < zEnd; pz++) {
            int row = pz * pagesX;
            for (int px = xStart; px < xEnd; px++) {
                int p = row + px;
                MatchQueries.PageState st = queries.pageState(p);
                switch (st) {
                    case RESIDENT -> {
                        if (lastState[p] != STATE_RESIDENT || lastSliceHash[p] != queries.pageSliceHash(p)) {
                            return true;
                        }
                    }
                    case SUMMARY -> {
                        PageSummary inf = queries.pageSummary(p, MobilityClass.INFANTRY);
                        PageSummary lrg = queries.pageSummary(p, MobilityClass.LARGE);
                        if (inf == null || lrg == null) {
                            if (lastState[p] != STATE_ABSENT) {
                                return true;
                            }
                        } else if (lastState[p] != STATE_SUMMARY
                                || lastInfHash[p] != inf.hash()
                                || lastLrgHash[p] != lrg.hash()
                                || lastWtrHash[p] != hashOf(queries.pageSummary(p, MobilityClass.NAVAL))) {
                            return true;
                        }
                    }
                    case OUTSIDE, UNPUBLISHED -> {
                        if (lastState[p] != STATE_ABSENT) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private List<RegionFile.Entry> gatherRegion(MatchQueries queries, int xStart, int xEnd, int zStart, int zEnd) {
        List<RegionFile.Entry> entries = new ArrayList<>();
        for (int pz = zStart; pz < zEnd; pz++) {
            int row = pz * pagesX;
            for (int px = xStart; px < xEnd; px++) {
                int p = row + px;
                MatchQueries.PageState st = queries.pageState(p);
                switch (st) {
                    case RESIDENT -> {
                        byte[] slice = queries.pageSlice(p);
                        long hash = queries.pageSliceHash(p);
                        if (slice != null) {
                            entries.add(RegionFile.Entry.resident(p, hash, slice));
                            lastState[p] = STATE_RESIDENT;
                            lastSliceHash[p] = hash;
                            lastInfHash[p] = 0L;
                            lastLrgHash[p] = 0L;
                            lastWtrHash[p] = 0L;
                        } else {
                            clearPage(p);
                        }
                    }
                    case SUMMARY -> {
                        PageSummary inf = queries.pageSummary(p, MobilityClass.INFANTRY);
                        PageSummary lrg = queries.pageSummary(p, MobilityClass.LARGE);
                        if (inf != null && lrg != null) {
                            PageSummary wtr = queries.pageSummary(p, MobilityClass.NAVAL);
                            entries.add(RegionFile.Entry.summary(p, inf, lrg, wtr));
                            lastState[p] = STATE_SUMMARY;
                            lastSliceHash[p] = 0L;
                            lastInfHash[p] = inf.hash();
                            lastLrgHash[p] = lrg.hash();
                            lastWtrHash[p] = hashOf(wtr);
                        } else {
                            clearPage(p);
                        }
                    }
                    case OUTSIDE, UNPUBLISHED -> clearPage(p);
                }
            }
        }
        return entries;
    }

    private void clearPage(int p) {
        lastState[p] = STATE_ABSENT;
        lastSliceHash[p] = 0L;
        lastInfHash[p] = 0L;
        lastLrgHash[p] = 0L;
        lastWtrHash[p] = 0L;
    }

    private void writeRegion(int rx, int rz, List<RegionFile.Entry> entries) {
        Path file = directory.resolve(RegionFile.fileName(rx, rz));
        if (entries.isEmpty()) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                failedWrites.set(rz * regionsX + rx, 1);
                warnLog.accept("cannot delete empty terrain region " + file.getFileName() + ": " + e.getMessage());
            }
            return;
        }
        long encodeStart = System.nanoTime();
        byte[] encoded = RegionFile.encode(rx, rz, entries);
        lastBatchEncodeNanos.addAndGet(System.nanoTime() - encodeStart);

        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(Objects.requireNonNull(file.getParent()));
            Files.write(temp, encoded);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            failedWrites.set(rz * regionsX + rx, 1);
            warnLog.accept("cannot write terrain region " + file.getFileName() + ": " + e.getMessage());
        } finally {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {
                // Best-effort cleanup of temp file.
            }
        }
    }
}
