package dev.strategos.core.sim;

import static dev.strategos.core.sim.PageResidency.indices;

import dev.strategos.core.content.PlacementRules;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.build.Placing;
import dev.strategos.core.sim.nav.FootprintOverlay;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.NavOverlay;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.PageSummary;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.nav.SurfacePage;
import dev.strategos.core.sim.nav.TerrainEdits;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.core.sim.nav.WaterCells;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/** Navigation, voxel reconciliation, and the terrain baseline used for fogged placement. */
final class MatchTerrain {
    private final MatchState state;
    private final LargeNavigation large;
    private final LargeNavigation.Inputs navInputs;
    private @Nullable WaterNavigation water; // PATH-14: built when a naval unit first asks for it
    private SurfaceGrid surfaces;
    private final long[] pageSlices;
    private final BitSet published;
    /** Pages whose slice is known: published, or named by a restored snapshot whose slice was missing. */
    private final BitSet known;

    private final byte[][] sliceBytes; // each published page's last captured slice, for the core's own rebuilds
    private final TerrainEdits terrainEdits;
    private final FootprintOverlay footprints;
    private final BitSet rebuild;
    private final TerrainMaterials materials;
    private final PageBuilder rebuilder = new PageBuilder(MobilityClass.INFANTRY);
    private final @Nullable PageResidency residency;
    private final NavigableMap<Integer, MatchSnapshot.BaselinePage> baselinePages = new TreeMap<>();
    private final NavigableMap<Integer, MatchSnapshot.BaselinePage> evictedFloors = new TreeMap<>();
    private int waterBaselinePage = -1;
    private @Nullable VoxelSlice waterBaselineSlice;
    private @Nullable SurfacePage landBaselinePage;
    private long baselineHash;
    private boolean baselineHashDirty;
    private long evictedFloorsHash;
    private boolean evictedFloorsHashDirty;
    private final BitSet wantedPages = new BitSet();
    private final BitSet followPages = new BitSet();
    private final byte @Nullable [] summaryFootprintDirs;
    private boolean restoringResidency;

    private record PendingEdit(int x, int y, int z, short cls, long tick) {}

    private final @Nullable List<PendingEdit> @Nullable [] pendingEdits;
    private int[] changed = new int[4];
    private int changedCount;
    private long publications;
    private int busyStreak;
    private long publicationsChanged;

    /**
     * How an open-world match's navigation graphs catch up with its pages: per tick, 8 pages' abstract nodes and 1
     * cluster (the chunk loads' re-captures reach the core at most 4 pages a tick); the claim's prewarm and a restore,
     * more than 64 pages at once, are built at once (M13 T16b).
     */
    static final SurfaceGrid.Pacing NAVIGATION_PACING = new SurfaceGrid.Pacing(8, 1, 64);

    /** How many ticks running that publish pages may put the clusters' rebuilding off. */
    private static final int STREAK = 3;

    @SuppressWarnings("unchecked")
    MatchTerrain(MatchState state) {
        this.state = state;
        boolean clustered = state.config().bounds().mask() != null;
        this.surfaces = SurfaceGrid.empty(
                state.config().bounds().sizeX(),
                state.config().bounds().sizeZ(),
                MobilityClass.INFANTRY,
                clustered,
                clustered ? NAVIGATION_PACING : null);
        this.residency = clustered ? new PageResidency(state.config().bounds()) : null;
        this.pageSlices = new long[surfaces.pagesX() * surfaces.pagesZ()];
        this.published = new BitSet(pageSlices.length);
        this.known = new BitSet(pageSlices.length);
        this.sliceBytes = new byte[pageSlices.length][];
        this.pendingEdits = clustered ? (List<PendingEdit>[]) new List<?>[pageSlices.length] : null;
        this.terrainEdits = new TerrainEdits(pageSlices.length);
        this.footprints = new FootprintOverlay(surfaces.pagesX(), surfaces.pagesZ());
        this.rebuild = new BitSet(pageSlices.length);
        this.summaryFootprintDirs = clustered ? new byte[pageSlices.length] : null;
        this.materials = new TerrainMaterials(
                state.config().bounds(), surfaces.pagesX(), surfaces.pagesZ(), sliceBytes, terrainEdits);
        this.navInputs = new NavInputs(() -> surfaces, sliceBytes, terrainEdits, footprints);
        this.large = new LargeNavigation(state.config().bounds(), navInputs, clustered ? NAVIGATION_PACING : null);
    }

    void beginTick() {
        changedCount = 0;
        wantedPages.clear();
        restoringResidency = false;
        large.beginTick();
        if (water != null) water.beginTick();
    }

    FootprintOverlay footprints() {
        return footprints;
    }

    /** Makes a terrain edit a snapshot held back again, as the live match made it: its page waits for a rebuild. */
    void restoreEdit(int page, int voxel, short cls, long tick) {
        large.beforeChange();
        terrainEdits.add(page, voxel, cls, tick);
        rebuild.set(page);
    }

    /** Marks {@code pages} as waiting for their rebuild, once the restored pages are published. */
    void restorePendingRebuild(List<Integer> pages) {
        pages.stream().filter(p -> p >= 0 && p < pageSlices.length).forEach(rebuild::set);
    }

    /** The residency as saved, with the paced rebuilding's backlog while there is one (M13 T16b). */
    PageResidency.@Nullable Saved saveResidency() {
        if (residency == null) {
            return null;
        }
        PageResidency.Saved saved = residency.save(state.hasNavalContent());
        SurfaceGrid.PaceState pace = surfaces.pace();
        SurfaceGrid.PaceState largePace = large.pace();
        if (pace == null && largePace == null && busyStreak == 0) {
            return saved;
        }
        return saved.with(new PageResidency.Nav(
                pace == null ? List.of() : indices(pace.pending()),
                pace == null ? List.of() : indices(pace.fresh()),
                pace == null ? List.of() : indices(pace.dirty()),
                largePace == null ? List.of() : indices(largePace.pending()),
                largePace == null ? List.of() : indices(largePace.fresh()),
                largePace == null ? List.of() : indices(largePace.dirty()),
                busyStreak));
    }

    private static IntList queue(List<Integer> indices) {
        IntArrayList out = new IntArrayList(indices.size());
        for (int i : indices) {
            out.add(i);
        }
        return out;
    }

    private static BitSet bits(List<Integer> indices) {
        BitSet out = new BitSet();
        for (int i : indices) {
            out.set(i);
        }
        return out;
    }

    /** Leaves the grid's backlog as it was saved: built from the pages, waiting in the saved order. */
    void restorePace(PageResidency.@Nullable Nav nav) {
        if (nav == null) {
            busyStreak = 0; // the restoring publication counted as a busy tick
            return;
        }
        surfaces = surfaces.withPace(
                new SurfaceGrid.PaceState(queue(nav.pending()), bits(nav.fresh()), queue(nav.dirty())));
        if (!nav.largePending().isEmpty() || !nav.largeDirty().isEmpty()) {
            large.restorePace(new SurfaceGrid.PaceState(
                    queue(nav.largePending()), bits(nav.largeFresh()), queue(nav.largeDirty())));
        }
        busyStreak = nav.busy();
    }

    /**
     * A quiet tick's share of the rebuilding: one stage of one grid, so that the tick is as light as that stage. The
     * stage alternates by the tick, portals on even ones and clusters on odd ones, and so does the grid within a stage
     * (infantry first on ticks 0 and 1 of four, large first on 2 and 3); a stage nothing waits for gives its turn to
     * the other grid, then to the other stage (M13 T16c). Both queues are served every other tick at least.
     */
    private void settleOne() {
        long tick = state.tick();
        boolean clusters = (tick & 1) == 1;
        boolean largeFirst = (tick & 2) != 0;
        for (int round = 0; round < 2; round++, clusters = !clusters) {
            boolean infantryHas = waits(surfaces, clusters);
            boolean largeHas = waits(large.current(), clusters);
            if (!infantryHas && !largeHas) {
                continue;
            }
            if ((infantryHas && largeHas) ? largeFirst : largeHas) {
                large.settleStage(clusters);
            } else {
                surfaces = surfaces.settleStage(clusters);
            }
            return;
        }
    }

    private static boolean waits(SurfaceGrid grid, boolean clusters) {
        return clusters ? grid.rebuildableClusters() > 0 : grid.pendingPages() > 0;
    }

    /** Mixes the backlog into {@code h}: nothing while none waits, so such matches hash as before. */
    long mixPace(long h) {
        SurfaceGrid.PaceState pace = surfaces.pace();
        SurfaceGrid.PaceState largePace = large.pace();
        if (pace == null && largePace == null && busyStreak == 0) {
            return h;
        }
        h = Hasher.mix(h, 0x50414345424B4C47L);
        h = Hasher.mix(h, busyStreak);
        if (pace != null) {
            h = mixQueues(h, pace);
        }
        if (largePace != null) {
            h = Hasher.mix(h, -3);
            h = mixQueues(h, largePace);
        }
        return h;
    }

    private static long mixQueues(long h, SurfaceGrid.PaceState pace) {
        for (int k = 0; k < pace.pending().size(); k++) {
            h = Hasher.mix(h, pace.pending().getInt(k));
        }
        h = Hasher.mix(h, -1);
        for (int p = pace.fresh().nextSetBit(0); p >= 0; p = pace.fresh().nextSetBit(p + 1)) {
            h = Hasher.mix(h, p);
        }
        h = Hasher.mix(h, -2);
        for (int k = 0; k < pace.dirty().size(); k++) {
            h = Hasher.mix(h, pace.dirty().getInt(k));
        }
        return h;
    }

    @Nullable PageResidency residency() {
        return residency;
    }

    boolean hasFootprintOnPage(int page) {
        return footprints.any(page);
    }

    void markPendingRebuilds(BitSet out) {
        out.or(rebuild);
    }

    boolean hasPendingRebuilds() {
        return !rebuild.isEmpty();
    }

    void wantPage(int pageIndex) {
        if (residency != null && pageIndex >= 0 && pageIndex < pageSlices.length && residency.isSummary(pageIndex)) {
            wantedPages.set(pageIndex);
        }
    }

    /** Marks a non-resident page as followed this tick: a group's next page, ranked (CORE-09). */
    void followPage(int pageIndex) {
        if (residency != null && pageIndex >= 0 && pageIndex < pageSlices.length && residency.isSummary(pageIndex)) {
            followPages.set(pageIndex);
        }
    }

    void drainFollowPages(BitSet out) {
        out.or(followPages);
        followPages.clear();
    }

    void drainWantedPages(BitSet out) {
        large.drainWanted(wantedPages);
        if (!wantedPages.isEmpty()) {
            out.or(wantedPages);
            wantedPages.clear();
        }
    }

    void evict(int[] victims) {
        if (victims.length == 0 || residency == null) {
            return;
        }
        // A summary freezes what a page's nodes settle to, not the stale ones that still wait.
        surfaces = surfaces.settledFor(victims);
        large.settledFor(victims);
        large.drainWanted(wantedPages);
        PageSummary[] inf = new PageSummary[victims.length];
        for (int k = 0; k < victims.length; k++) {
            int v = victims[k];
            inf[k] = PageSummary.of(surfaces, v);
            if (tracksEvictedFloors(v) && needsEvictedFloors(v) && !evictedFloors.containsKey(v)) {
                VoxelSlice slice = baselineSlice(v);
                if (slice != null) {
                    SurfacePage land = hasTerrainOverlay(v)
                            ? originalLand(v, slice)
                            : surfaces.page(v % surfaces.pagesX(), v / surfaces.pagesX());
                    putEvictedFloors(v, placementFloors(v, land, slice));
                }
            }
        }
        surfaces = surfaces.evict(victims);
        PageSummary[] lrg = large.evict(victims);
        @Nullable PageSummary[] wtr = water == null && !state.hasNavalContent()
                ? new PageSummary[victims.length]
                : water().evict(victims); // slices still tell the shores
        residency.markEvicted(victims, inf, lrg, wtr);
        large.rebuildHalos(victims); // while the evicted pages' slices still tell what their neighbours read
        for (int v : victims) {
            published.clear(v);
            clearSlice(v);
            rebuild.clear(v);
            state.pendingFootprints().dropPage(v);
        }
        if (water != null) water.rebuildAround(victims);
    }

    private boolean tracksBaseline(int index) {
        return !state.legacyReplay() && !state.config().rules().play().revealMap() && !baselinePages.containsKey(index);
    }

    private boolean tracksEvictedFloors(int index) {
        return !state.legacyReplay() && !baselinePages.containsKey(index);
    }

    private boolean needsEvictedFloors(int index) {
        return footprints.any(index)
                || terrainEdits.count(index) > 0
                || (pendingEdits != null && pendingEdits[index] != null);
    }

    private void putEvictedFloors(int index, MatchSnapshot.BaselinePage page) {
        evictedFloors.put(index, page);
        evictedFloorsHashDirty = true;
    }

    private void removeEvictedFloors(int index) {
        if (evictedFloors.remove(index) != null) evictedFloorsHashDirty = true;
    }

    private @Nullable VoxelSlice baselineSlice(int index) {
        if (waterBaselinePage != index) {
            waterBaselineSlice = decodeSlice(sliceBytes[index]);
            waterBaselinePage = index;
            landBaselinePage = null;
        }
        return waterBaselineSlice;
    }

    private static @Nullable VoxelSlice decodeSlice(byte @Nullable [] raw) {
        return raw == null ? null : VoxelSlice.decode(raw);
    }

    private static int waterHeight(@Nullable VoxelSlice slice, int x, int z) {
        if (slice == null) return MatchSnapshot.BaselinePage.NO_LAND;
        int top = WaterCells.navalTop(slice, x, z);
        return top < 0 ? MatchSnapshot.BaselinePage.NO_LAND : (slice.base() + top + 1) * 16;
    }

    private boolean hasTerrainOverlay(int index) {
        return footprints.any(index) || terrainEdits.count(index) > 0 || rebuild.get(index);
    }

    private SurfacePage originalLand(int index, VoxelSlice slice) {
        if (landBaselinePage == null) {
            landBaselinePage = terrainSurface(index, slice);
        }
        return landBaselinePage;
    }

    private SurfacePage terrainSurface(int index, VoxelSlice slice) {
        var coord = new PageCoord(index % surfaces.pagesX(), index / surfaces.pagesX());
        return rebuilder.build(slice, NavOverlay.EMPTY, coord);
    }

    private static int landHeight(SurfacePage page, int column) {
        if (page.count(column) == 0) return MatchSnapshot.BaselinePage.NO_LAND;
        // Layers are stored from highest to lowest, so deep water below a terrace is not its land floor.
        int kind = Surface.kind(page.surface(column, 0));
        return kind == Surface.SHALLOW_WATER || kind == Surface.DEEP_WATER
                ? MatchSnapshot.BaselinePage.NO_LAND
                : page.absFloor(column, 0);
    }

    private static MatchSnapshot.BaselinePage placementFloors(int index, SurfacePage page, VoxelSlice slice) {
        IntList land = new IntArrayList(SurfacePage.COLUMNS);
        IntList water = new IntArrayList(SurfacePage.COLUMNS);
        for (int col = 0; col < SurfacePage.COLUMNS; col++) {
            land.add(landHeight(page, col));
            water.add(waterHeight(slice, col >> 4, col & 15));
        }
        return new MatchSnapshot.BaselinePage(index, land, water);
    }

    private void preserveFootprintFloors(int index) {
        if (!tracksEvictedFloors(index) || evictedFloors.containsKey(index)) return;
        VoxelSlice slice = baselineSlice(index);
        if (slice == null) return;
        SurfacePage land = hasTerrainOverlay(index)
                ? originalLand(index, slice)
                : surfaces.page(index % surfaces.pagesX(), index / surfaces.pagesX());
        putEvictedFloors(index, placementFloors(index, land, slice));
    }

    private boolean differsOutsideFootprints(
            int index, MatchSnapshot.BaselinePage original, MatchSnapshot.BaselinePage current) {
        if (original.equals(current)) return false;
        if (!footprints.any(index)) return true;
        int baseX = (index % surfaces.pagesX()) * VoxelSlice.SIDE;
        int baseZ = (index / surfaces.pagesX()) * VoxelSlice.SIDE;
        for (int col = 0; col < SurfacePage.COLUMNS; col++) {
            int wx = baseX + (col >> 4);
            int wz = baseZ + (col & 15);
            if (footprints.blocked(wx, wz)) continue;
            if (original.floors().getInt(col) != current.floors().getInt(col)
                    || original.waterFloor(col) != current.waterFloor(col)) {
                return true;
            }
        }
        return false;
    }

    private void captureBaseline(MatchSnapshot.BaselinePage original, MatchSnapshot.BaselinePage current) {
        if (!differsOutsideFootprints(original.index(), original, current)) return;
        baselinePages.put(original.index(), original);
        removeEvictedFloors(original.index());
        baselineHashDirty = true;
    }

    List<MatchSnapshot.BaselinePage> saveEvictedFloors() {
        return List.copyOf(evictedFloors.values());
    }

    void restoreEvictedFloors(List<MatchSnapshot.BaselinePage> saved) {
        for (var page : saved) {
            putEvictedFloors(page.index(), page);
        }
    }

    List<MatchSnapshot.BaselinePage> saveBaselinePages() {
        return List.copyOf(baselinePages.values());
    }

    void restoreBaselinePages(List<MatchSnapshot.BaselinePage> saved) {
        for (var page : saved) {
            baselinePages.put(page.index(), page);
        }
        baselineHashDirty = !baselinePages.isEmpty();
    }

    long mixBaseline(long h) {
        if (baselinePages.isEmpty()) {
            return h;
        }
        if (baselineHashDirty) {
            baselineHash = floorHash(0xBA5E, baselinePages);
            baselineHashDirty = false;
        }
        return Hasher.mix(h, baselineHash);
    }

    long mixEvictedFloors(long h) {
        if (evictedFloors.isEmpty() || state.legacyReplay()) return h;
        if (evictedFloorsHashDirty) {
            evictedFloorsHash = floorHash(0x45564943L, evictedFloors);
            evictedFloorsHashDirty = false;
        }
        return Hasher.mix(h, evictedFloorsHash);
    }

    private static long floorHash(long seed, NavigableMap<Integer, MatchSnapshot.BaselinePage> pages) {
        long hash = Hasher.start(seed);
        for (var page : pages.values()) {
            hash = Hasher.mix(hash, page.index());
            for (int col = 0; col < SurfacePage.COLUMNS; col++) {
                hash = Hasher.mix(hash, page.floors().getInt(col));
            }
            if (!page.waterFloors().isEmpty()) {
                hash = Hasher.mix(hash, 0x57415452);
                for (int col = 0; col < SurfacePage.COLUMNS; col++) {
                    hash = Hasher.mix(hash, page.waterFloors().getInt(col));
                }
            }
        }
        return Hasher.finish(hash);
    }

    double baselineFloor(int x, int z) {
        MatchBounds bounds = state.config().bounds();
        if (!surfaces.inside(x, z)) {
            return PlacementRules.NO_LAND;
        }
        int index = (z >> 4) * surfaces.pagesX() + (x >> 4);
        int column = SurfacePage.column(x & 15, z & 15);
        var base = baselinePages.get(index);
        if (base != null) {
            return worldFloor(base.floors().getInt(column));
        }
        var evicted = evictedFloors.get(index);
        if (evicted != null) return worldFloor(evicted.floors().getInt(column));
        if (residency != null && residency.isSummary(index)) return PlacementRules.NO_LAND;
        VoxelSlice slice = baselineSlice(index);
        if (slice == null) return Placing.floor(surfaces, bounds, x, z);
        if (hasTerrainOverlay(index)) {
            return worldFloor(landHeight(originalLand(index, slice), column));
        }
        return worldFloor(landHeight(surfaces.page(x >> 4, z >> 4), column));
    }

    double baselineWaterFloor(int x, int z) {
        if (!surfaces.inside(x, z)) return PlacementRules.NO_LAND;
        int index = (z >> 4) * surfaces.pagesX() + (x >> 4);
        int column = SurfacePage.column(x & 15, z & 15);
        var base = baselinePages.get(index);
        if (base != null) return worldFloor(base.waterFloor(column));
        var evicted = evictedFloors.get(index);
        return worldFloor(
                evicted == null ? waterHeight(baselineSlice(index), x & 15, z & 15) : evicted.waterFloor(column));
    }

    private double worldFloor(int height) {
        return height < 0 ? PlacementRules.NO_LAND : state.config().bounds().minY() + height / 16.0;
    }

    @SuppressWarnings("NullAway") // sliceBytes holds null for unpublished or evicted pages
    private void clearSlice(int page) {
        if (waterBaselinePage == page) {
            waterBaselinePage = -1;
            waterBaselineSlice = null;
            landBaselinePage = null;
        }
        sliceBytes[page] = null;
    }

    /** Only footprints guarantee that older snapshots had a floor to recover. Edits can arrive after eviction. */
    void restoreEvictedFloors(PageRef ref, SliceSource slices) {
        int index = ref.z() * surfaces.pagesX() + ref.x();
        if (residency == null
                || !residency.isSummary(index)
                || !tracksEvictedFloors(index)
                || !footprints.any(index)
                || evictedFloors.containsKey(index)) return;
        byte[] raw = slices.slice(ref.slice());
        if (raw == null) return;
        TerrainPage page = TerrainPage.rebuild(new PageCoord(ref.x(), ref.z()), raw);
        if (page.sliceHash() == ref.slice()) {
            putEvictedFloors(index, placementFloors(index, page.page(), VoxelSlice.decode(raw)));
        }
    }

    int restoreResidency(PageResidency.Saved saved, SummarySource summaries) {
        if (residency == null) {
            return 0;
        }
        int missing = residency.restore(saved, summaries, state.hasNavalContent());
        List<PageSummary> inf = new ArrayList<>();
        List<PageSummary> lrg = new ArrayList<>();
        for (int p = 0; p < residency.totalPages(); p++) {
            if (residency.isSummary(p)) {
                inf.add(Objects.requireNonNull(residency.infantrySummary(p)));
                lrg.add(Objects.requireNonNull(residency.largeSummary(p)));
            }
        }
        if (!inf.isEmpty()) {
            surfaces = surfaces.install(inf);
        }
        if (!lrg.isEmpty()) {
            large.install(lrg);
        }
        restoringResidency = true;
        return missing;
    }

    MatchQueries.PageState pageState(int page) {
        if (page < 0 || page >= pageSlices.length) {
            return MatchQueries.PageState.OUTSIDE;
        }
        if (residency != null) {
            return residency.queryState(page);
        }
        return published.get(page) ? MatchQueries.PageState.RESIDENT : MatchQueries.PageState.UNPUBLISHED;
    }

    long pageSliceHash(int page) {
        if (page < 0 || page >= pageSlices.length) {
            return 0L;
        }
        boolean isResident = residency != null ? residency.isResident(page) : published.get(page);
        return isResident ? pageSlices[page] : 0L;
    }

    byte @Nullable [] pageSlice(int page) {
        if (page < 0 || page >= pageSlices.length) {
            return null;
        }
        boolean isResident = residency != null ? residency.isResident(page) : published.get(page);
        if (!isResident) {
            return null;
        }
        byte[] bytes = sliceBytes[page];
        return bytes == null ? null : bytes.clone();
    }

    @Nullable PageSummary pageSummary(int page, MobilityClass mobility) {
        if (residency == null || page < 0 || page >= pageSlices.length || !residency.isSummary(page)) {
            return null;
        }
        return switch (mobility) {
            case INFANTRY -> residency.infantrySummary(page);
            case LARGE -> residency.largeSummary(page);
            case NAVAL -> residency.waterSummary(page);
        };
    }

    TerrainMaterials materials() {
        return materials;
    }

    SurfaceGrid surfaces(MobilityClass mobility) {
        return switch (mobility) {
            case INFANTRY -> surfaces;
            case LARGE -> large.grid();
            case NAVAL -> water().grid();
        };
    }

    private WaterNavigation water() {
        WaterNavigation w = water;
        if (w == null) {
            w = new WaterNavigation(
                    state.config().bounds(),
                    navInputs,
                    residency == null ? List.of() : residency.waterSummaries(),
                    state.scratch().systemTimes());
            water = w;
        }
        return w;
    }

    long navigationBytes() {
        return surfaces.bytes() + large.bytes() + (water == null ? 0 : water.bytes());
    }

    boolean hasFootprints() {
        return footprints.any();
    }

    int changedPageCount(MobilityClass mobility) {
        return switch (mobility) {
            case INFANTRY -> changedCount;
            case LARGE -> large.changedCount();
            case NAVAL -> water == null ? 0 : water.changedCount();
        };
    }

    int changedPage(int k, MobilityClass mobility) {
        return switch (mobility) {
            case INFANTRY -> changedPage(k);
            case LARGE -> large.changedPage(k);
            case NAVAL -> water().changedPage(k);
        };
    }

    /** The published terrain: a copy-on-write grid, so a job keeps the one it captured. */
    public SurfaceGrid surfaces() {
        return surfaces;
    }

    /**
     * Publishes a rebuilt page; a page outside the match's grid is refused. A page whose slice differs from the one
     * last known there counts as changed this tick: routes across it are asked for again (PATH-15). The core's own
     * edits and footprints are laid over the slice (M3 spec §1.6 row 5): those up to the capture's sample tick are in
     * it already and are forgotten, the rest are applied by rebuilding the page here.
     */
    public void publish(TerrainPage page) {
        publishAll(List.of(page));
    }

    /** Publishes a tick's rebuilt pages at once, in their order, so the grid's components are joined once. */
    public void publishAll(List<TerrainPage> pages) {
        publishAll(pages, false);
    }

    void publishAll(List<TerrainPage> pages, boolean restoringSnapshot) {
        boolean restoring = restoringResidency;
        restoringResidency = false;
        // A tick that publishes pages leaves the rebuilding to a quieter one, up to STREAK ticks
        // running.
        boolean quiet = pages.isEmpty() || busyStreak >= STREAK;
        busyStreak = pages.isEmpty() ? 0 : Math.min(busyStreak + 1, STREAK);
        if (quiet) {
            settleOne();
        }
        if (pages.isEmpty()) {
            return;
        }
        List<SurfacePage> built = new ArrayList<>(pages.size());
        @Nullable VoxelSlice[] decoded = new VoxelSlice[sliceBytes.length];
        for (TerrainPage page : pages) {
            int index = pageIndex(page.coord());
            boolean wasSummary = residency != null && residency.isSummary(index);
            var evicted = evictedFloors.get(index);
            byte[] previousSlice = sliceBytes[index];
            if (residency != null) {
                if (restoring) {
                    residency.restoreResident(index);
                } else {
                    residency.makeResident(index, state.tick());
                }
            }
            boolean wasPublished = published.get(index);
            boolean changes = !known.get(index) || pageSlices[index] != page.sliceHash();
            publications++;
            if (changes) publicationsChanged++;
            pageSlices[index] = page.sliceHash();
            published.set(index);
            known.set(index);
            if (changes) {
                if (changedCount == changed.length) {
                    changed = Arrays.copyOf(changed, changedCount * 2);
                }
                changed[changedCount++] = index;
                state.paths().pageChanged(state.tick());
            }
            clearSlice(index);
            sliceBytes[index] = page.slice();
            materials.published(index);
            decoded[index] = null; // A repeated capture in this publication replaces its effective slice too.
            if (pendingEdits != null && pendingEdits[index] != null) {
                List<PendingEdit> pending = pendingEdits[index];
                pendingEdits[index] = null;
                if (residency == null || !residency.isOutside(index)) {
                    int base = VoxelSlice.baseOf(page.slice());
                    int minY = state.config().bounds().minY();
                    large.beforeChange();
                    for (PendingEdit edit : pending) {
                        int band = edit.y() - minY - base;
                        if (band >= 0 && band < VoxelSlice.MAX_HEIGHT) {
                            terrainEdits.add(
                                    index,
                                    TerrainEdits.cell(edit.x() & 15, band, edit.z() & 15),
                                    edit.cls(),
                                    edit.tick());
                        }
                    }
                }
            }
            if (page.sampleTick() >= 0) {
                terrainEdits.dropUpTo(index, page.sampleTick());
                losses(index, page.coord());
            }
            SurfacePage next;
            if (terrainEdits.count(index) > 0 || footprints.any(index) || (wasSummary && rebuild.get(index))) {
                next = rebuilt(index, page.coord(), decoded);
                if (wasSummary) {
                    rebuild.clear(index);
                    if (summaryFootprintDirs != null) {
                        summaryFootprintDirs[index] = 0;
                    }
                }
            } else {
                next = page.page();
            }
            // A masked space's chunk loads capture pages again and again; one that stayed as it was
            // changes nothing
            // (M13 §1.6 row 3), so it is not rebuilt into the graphs. Arenas publish every page they are
            // given.
            if (!changes
                    && residency != null
                    && !wasSummary
                    && surfaces.resident(page.coord().x(), page.coord().z())
                    && surfaces.page(page.coord().x(), page.coord().z()).hash() == next.hash()) {
                continue;
            }
            if (!restoringSnapshot) {
                if ((tracksBaseline(index) || tracksEvictedFloors(index))
                        && (evicted != null
                                || (wasPublished && changes)
                                || terrainEdits.count(index) > 0
                                || footprints.any(index))) {
                    VoxelSlice original = decodeSlice(previousSlice);
                    VoxelSlice current = publishedWater(decoded, index);
                    if (current != null) {
                        var before = evicted;
                        if (before == null) {
                            before = original == null
                                    ? placementFloors(index, page.page(), VoxelSlice.decode(page.slice()))
                                    : placementFloors(index, terrainSurface(index, original), original);
                        }
                        if (tracksBaseline(index)
                                && (evicted != null || (wasPublished && changes) || terrainEdits.count(index) > 0)) {
                            var after = terrainEdits.count(index) == 0 ? page.page() : terrainSurface(index, current);
                            captureBaseline(before, placementFloors(index, after, current));
                        }
                        if (footprints.any(index) && tracksEvictedFloors(index)) {
                            putEvictedFloors(index, before);
                        } else {
                            removeEvictedFloors(index);
                        }
                    } else if (!footprints.any(index)) {
                        removeEvictedFloors(index);
                    }
                } else if (!footprints.any(index)) {
                    removeEvictedFloors(index);
                }
            }
            built.add(next);
        }
        if (!built.isEmpty()) {
            surfaces = surfaces.publishAll(built, restoring);
            for (int w : surfaces.wanted()) {
                wantedPages.set(w);
            }
            // Changes still waiting for their rebuild show on the large grid as they do on the others:
            // keep publishing.
            if (state.hasLiveLargeUnits() || !rebuild.isEmpty() || large.waits()) {
                large.publish(built, decoded, restoring);
                large.drainWanted(wantedPages);
            } else {
                large.skip(built);
            }
            if (water != null) water.publish(built, decoded, state.hasLiveNavalUnits());
        }
        if (!state.nodes().discovered() && allExpectedPagesKnown()) {
            MatchStateIo.discoverNodes(state, sliceBytes);
        }
    }

    private boolean allExpectedPagesKnown() {
        if (residency == null) {
            return published.cardinality() == pageSlices.length;
        }
        for (int p = 0; p < residency.totalPages(); p++) {
            if (!residency.isOutside(p) && !residency.isResident(p) && !residency.isSummary(p)) {
                return false;
            }
        }
        return true;
    }

    /** Reconcile resource blocks changed outside the core. */
    private void losses(int page, PageCoord coord) {
        MatchResourceDiscovery.losses(state, sliceBytes, terrainEdits, page, coord);
    }

    private @Nullable VoxelSlice publishedWater(@Nullable VoxelSlice[] decoded, int index) {
        VoxelSlice effective = decoded[index];
        return effective == null ? baselineSlice(index) : effective;
    }

    private SurfacePage rebuilt(int index, PageCoord coord, @Nullable VoxelSlice[] decoded) {
        VoxelSlice slice = Objects.requireNonNull(LargeNavigation.slice(index, sliceBytes, terrainEdits, decoded));
        state.pendingFootprints().dropPage(index); // what it is built from is published now
        terrainEdits.markApplied(index);
        return rebuilder.build(slice, footprints.of(coord), coord);
    }

    /**
     * The core sets a voxel itself, at match-local column (x, z) and absolute height y: a log it removed, a footprint
     * it cleared. Its page is rebuilt in this tick's WORLD phase; the writer makes the block follow.
     */
    public void editVoxel(int x, int y, int z, short cls) {
        MatchBounds b = state.config().bounds();
        if (x < 0 || z < 0 || x >= b.sizeX() || z >= b.sizeZ()) {
            throw new IllegalArgumentException("voxel (" + x + ", " + y + ", " + z + ") outside the match space");
        }
        int index = pageIndex(PageCoord.of(x, z));
        byte[] captured = sliceBytes[index];
        if (residency != null && captured == null && !residency.isSummary(index)) {
            if (y < b.minY() || y > b.maxY()) {
                throw new IllegalArgumentException("voxel (" + x + ", " + y + ", " + z + ") outside the match space");
            }
            if (pendingEdits != null && !residency.isOutside(index)) {
                List<PendingEdit> list = pendingEdits[index];
                if (list == null) {
                    list = new ArrayList<>(4);
                    pendingEdits[index] = list;
                }
                list.add(new PendingEdit(x, y, z, cls, state.tick()));
            }
            return;
        }
        int base = captured != null
                ? VoxelSlice.baseOf(captured)
                : (residency != null && residency.isSummary(index)
                        ? Objects.requireNonNull(residency.infantrySummary(index))
                                .base()
                        : 0);
        int band = y - b.minY() - base; // the page's own band
        if (band < 0 || band >= VoxelSlice.MAX_HEIGHT) {
            throw new IllegalArgumentException("voxel (" + x + ", " + y + ", " + z + ") outside the match space");
        }
        large.beforeChange();
        terrainEdits.add(index, TerrainEdits.cell(x & 15, band, z & 15), cls, state.tick());
        rebuild.set(index);
    }

    /** Whether a building's footprint blocks match-local column (x, z). */
    public boolean footprintAt(int x, int z) {
        return footprints.blocked(x, z);
    }

    /** Blocks a footprint column (BLD-01); its page is rebuilt in this tick's WORLD phase. */
    public void blockColumn(int x, int z) {
        large.beforeChange();
        int page = footprints.pageOf(x, z);
        preserveFootprintFloors(page);
        boolean wasBlocked = footprints.blocked(x, z);
        footprints.block(x, z);
        rebuild.set(page);
        if (wasBlocked != footprints.blocked(x, z)) {
            markSummaryFootprintEdge(page, x & 15, z & 15);
        }
    }

    /** Blocks a restored footprint's column, before the pages are published: no rebuild follows. */
    public void restoreColumn(int x, int z) {
        footprints.block(x, z);
    }

    /** Releases a footprint column; its page is rebuilt in this tick's WORLD phase. */
    public void releaseColumn(int x, int z) {
        large.beforeChange();
        boolean wasBlocked = footprints.blocked(x, z);
        footprints.release(x, z);
        int page = footprints.pageOf(x, z);
        rebuild.set(page);
        if (wasBlocked != footprints.blocked(x, z)) {
            markSummaryFootprintEdge(page, x & 15, z & 15);
        }
    }

    /** Lays a walkable top at match-local height {@code y} over footprint column (x, z) (BLD-14); restored: no rebuild. */
    public void raiseTop(int x, int z, int y, boolean restored) {
        int page = footprints.pageOf(x, z);
        if (!restored) preserveFootprintFloors(page);
        footprints.raiseTop(x, z, y);
        if (!restored) rebuild.set(page);
    }

    /** Takes that top away; its page is rebuilt in this tick's WORLD phase. */
    public void lowerTop(int x, int z, int y) {
        if (footprints.lowerTop(x, z, y)) rebuild.set(footprints.pageOf(x, z));
    }

    /** Whether footprint column (x, z) has a walkable top at floor {@code floor}, in 1/16 block above the match's floor. */
    public boolean topAt(int x, int z, int floor) {
        return footprints.topAt(x, z, floor);
    }

    private void markSummaryFootprintEdge(int page, int lx, int lz) {
        if (summaryFootprintDirs == null || residency == null || !residency.isSummary(page)) {
            return;
        }
        if (lx != 0 && lx != VoxelSlice.SIDE - 1 && lz != 0 && lz != VoxelSlice.SIDE - 1) {
            return;
        }
        int mask = summaryFootprintDirs[page] & 0xFF;
        for (int dx = -1; dx <= 1; dx++) {
            if ((dx < 0 && lx != 0) || (dx > 0 && lx != VoxelSlice.SIDE - 1)) {
                continue;
            }
            for (int dz = -1; dz <= 1; dz++) {
                if ((dx == 0 && dz == 0) || (dz < 0 && lz != 0) || (dz > 0 && lz != VoxelSlice.SIDE - 1)) {
                    continue;
                }
                mask |= 1 << LargeNavigation.direction(dx, dz);
            }
        }
        summaryFootprintDirs[page] = (byte) mask;
    }

    /**
     * WORLD: rebuilds every page the core edited this tick, from its last slice, and publishes them as changed. A page
     * not captured yet gets its edits when it is first published.
     */
    public void rebuildEdited() {
        if (rebuild.isEmpty()) {
            return;
        }
        List<SurfacePage> built = new ArrayList<>();
        @Nullable BitSet summaryNeighbours = null;
        @Nullable BitSet summaryPages = null;
        @Nullable VoxelSlice[] decoded = new VoxelSlice[sliceBytes.length];
        for (int i = rebuild.nextSetBit(0); i >= 0; i = rebuild.nextSetBit(i + 1)) {
            if (sliceBytes[i] == null || (residency != null && residency.isSummary(i))) {
                if (residency != null
                        && residency.isSummary(i)
                        && summaryFootprintDirs != null
                        && summaryFootprintDirs[i] != 0) {
                    if (summaryNeighbours == null || summaryPages == null) {
                        summaryNeighbours = new BitSet(sliceBytes.length);
                        summaryPages = new BitSet(sliceBytes.length);
                    }
                    SummaryNeighbours.collect(
                            i, summaryFootprintDirs[i], surfaces.pagesX(), surfaces.pagesZ(), summaryNeighbours);
                    summaryPages.set(i);
                    summaryFootprintDirs[i] = 0;
                }
                continue;
            }
            PageCoord coord = new PageCoord(i % surfaces.pagesX(), i / surfaces.pagesX());
            SurfacePage next = rebuilt(i, coord, decoded);
            if ((tracksBaseline(i) && terrainEdits.count(i) > 0)
                    || (tracksEvictedFloors(i) && footprints.any(i) && !evictedFloors.containsKey(i))) {
                VoxelSlice original = baselineSlice(i);
                VoxelSlice current = decoded[i];
                if (original != null && current != null) {
                    var before = evictedFloors.get(i);
                    if (before == null) {
                        before = placementFloors(i, originalLand(i, original), original);
                    }
                    if (tracksBaseline(i) && terrainEdits.count(i) > 0) {
                        captureBaseline(before, placementFloors(i, terrainSurface(i, current), current));
                    }
                    if (footprints.any(i) && tracksEvictedFloors(i)) {
                        putEvictedFloors(i, before);
                    }
                }
            }
            if (!footprints.any(i)) {
                removeEvictedFloors(i);
            }
            built.add(next);
            if (changedCount == changed.length) {
                changed = Arrays.copyOf(changed, changedCount * 2);
            }
            changed[changedCount++] = i;
            state.paths().pageChanged(state.tick());
        }
        if (residency == null) {
            rebuild.clear();
        } else {
            for (int i = rebuild.nextSetBit(0); i >= 0; i = rebuild.nextSetBit(i + 1)) {
                if (!residency.isSummary(i)) {
                    rebuild.clear(i);
                }
            }
        }
        if (!built.isEmpty()) {
            surfaces = surfaces.publishAll(built);
            for (int w : surfaces.wanted()) {
                wantedPages.set(w);
            }
        }
        if (!built.isEmpty() || summaryNeighbours != null) {
            if (state.hasLiveLargeUnits() || large.waits()) {
                large.publish(built, summaryNeighbours, summaryPages, decoded, false);
                large.drainWanted(wantedPages);
            } else {
                large.skip(built, summaryNeighbours, summaryPages);
            }
            if (water != null) water.publish(built, decoded, state.hasLiveNavalUnits());
        }
    }

    /** The core's own terrain edits (M3 spec §1.6 row 5). */
    public TerrainEdits terrainEdits() {
        return terrainEdits;
    }

    /**
     * A restored page whose slice is missing: it stays unpublished, but its slice hash is known, so the same slice
     * published again (a restart's prewarm) does not count as a change.
     */
    void expect(PageRef ref) {
        int index = pageIndex(new PageCoord(ref.x(), ref.z()));
        pageSlices[index] = ref.slice();
        known.set(index);
    }

    private int pageIndex(PageCoord c) {
        if (c.x() >= surfaces.pagesX() || c.z() >= surfaces.pagesZ()) {
            throw new IllegalArgumentException(
                    "page " + c + " outside the match's " + surfaces.pagesX() + " x " + surfaces.pagesZ() + " pages");
        }
        return c.z() * surfaces.pagesX() + c.x();
    }

    /** Pages published since the match began, and those among them whose slice differed from the one known (PERF-13). */
    public long publications() {
        return publications;
    }

    public long publicationsChanged() {
        return publicationsChanged;
    }

    /** How many pages changed this tick. */
    public int changedPageCount() {
        return changedCount;
    }

    public int changedPage(int k) {
        if (k >= changedCount) {
            throw new IndexOutOfBoundsException("changed page " + k + " of " + changedCount);
        }
        return changed[k];
    }

    /** Known slice baselines, including unpublished restored pages, in canonical page order. */
    public List<PageRef> pageRefs() {
        List<PageRef> refs = new ArrayList<>(known.cardinality());
        for (int i = known.nextSetBit(0); i >= 0; i = known.nextSetBit(i + 1)) {
            refs.add(new PageRef(i % surfaces.pagesX(), i / surfaces.pagesX(), pageSlices[i], !published.get(i)));
        }
        return refs;
    }
}
