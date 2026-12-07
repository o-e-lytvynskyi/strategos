package dev.strategos.core.sim;

import dev.strategos.core.sim.nav.FootprintOverlay;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.PageSummary;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.nav.SurfacePage;
import dev.strategos.core.sim.nav.TerrainEdits;
import dev.strategos.core.sim.nav.VoxelSlice;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Derived navigation and voxel reconciliation, owned by the match, never saved as authoritative state. */
final class MatchTerrain {
    private final MatchState state;
    private final LargeNavigation large;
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
    private final BitSet wantedPages = new BitSet();
    private final BitSet followPages = new BitSet();
    private boolean restoringResidency;

    private record PendingEdit(int x, int y, int z, short cls, long tick) {}

    private final @Nullable List<PendingEdit> @Nullable [] pendingEdits;
    private int[] changed = new int[4];
    private int changedCount;

    @SuppressWarnings("unchecked")
    MatchTerrain(MatchState state) {
        this.state = state;
        boolean clustered = state.config().bounds().mask() != null;
        this.surfaces = SurfaceGrid.empty(
                state.config().bounds().sizeX(), state.config().bounds().sizeZ(), MobilityClass.INFANTRY, clustered);
        this.residency = clustered ? new PageResidency(state.config().bounds()) : null;
        this.pageSlices = new long[surfaces.pagesX() * surfaces.pagesZ()];
        this.published = new BitSet(pageSlices.length);
        this.known = new BitSet(pageSlices.length);
        this.sliceBytes = new byte[pageSlices.length][];
        this.pendingEdits = clustered ? (List<PendingEdit>[]) new List<?>[pageSlices.length] : null;
        this.terrainEdits = new TerrainEdits(pageSlices.length);
        this.footprints = new FootprintOverlay(surfaces.pagesX(), surfaces.pagesZ());
        this.rebuild = new BitSet(pageSlices.length);
        this.materials = new TerrainMaterials(
                state.config().bounds(), surfaces.pagesX(), surfaces.pagesZ(), sliceBytes, terrainEdits);
        this.large = new LargeNavigation(state.config().bounds(), new LargeNavigation.Inputs() {
            @Override
            public SurfaceGrid infantry() {
                return surfaces;
            }

            @Override
            public byte[][] slices() {
                return sliceBytes;
            }

            @Override
            public TerrainEdits edits() {
                return terrainEdits;
            }

            @Override
            public FootprintOverlay footprints() {
                return footprints;
            }
        });
    }

    void beginTick() {
        changedCount = 0;
        wantedPages.clear();
        restoringResidency = false;
        large.beginTick();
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
        SurfaceGrid largeGrid = large.grid();
        large.drainWanted(wantedPages);
        PageSummary[] inf = new PageSummary[victims.length];
        PageSummary[] lrg = new PageSummary[victims.length];
        for (int k = 0; k < victims.length; k++) {
            int v = victims[k];
            inf[k] = PageSummary.of(surfaces, v);
            lrg[k] = PageSummary.of(largeGrid, v);
        }
        surfaces = surfaces.evict(victims);
        large.evict(victims);
        residency.markEvicted(victims, inf, lrg);
        for (int v : victims) {
            published.clear(v);
            clearSlice(v);
            rebuild.clear(v);
        }
    }

    @SuppressWarnings("NullAway") // sliceBytes holds null for unpublished or evicted pages
    private void clearSlice(int page) {
        sliceBytes[page] = null;
    }

    int restoreResidency(PageResidency.Saved saved, SummarySource summaries) {
        if (residency == null) {
            return 0;
        }
        int missing = residency.restore(saved, summaries);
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
        return mobility == MobilityClass.INFANTRY ? residency.infantrySummary(page) : residency.largeSummary(page);
    }

    TerrainMaterials materials() {
        return materials;
    }

    SurfaceGrid surfaces(MobilityClass mobility) {
        return mobility == MobilityClass.INFANTRY ? surfaces : large.grid();
    }

    long navigationBytes() {
        return surfaces.bytes() + large.bytes();
    }

    boolean hasFootprints() {
        return footprints.any();
    }

    int changedPageCount(MobilityClass mobility) {
        return mobility == MobilityClass.INFANTRY ? changedCount : large.changedCount();
    }

    int changedPage(int k, MobilityClass mobility) {
        return mobility == MobilityClass.INFANTRY ? changedPage(k) : large.changedPage(k);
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
        boolean restoring = restoringResidency;
        restoringResidency = false;
        if (pages.isEmpty()) {
            return;
        }
        List<SurfacePage> built = new ArrayList<>(pages.size());
        @Nullable VoxelSlice[] decoded = new VoxelSlice[sliceBytes.length];
        for (TerrainPage page : pages) {
            int index = pageIndex(page.coord());
            boolean wasSummary = residency != null && residency.isSummary(index);
            if (residency != null) {
                if (restoring) {
                    residency.restoreResident(index);
                } else {
                    residency.makeResident(index, state.tick());
                }
            }
            boolean changes = !known.get(index) || pageSlices[index] != page.sliceHash();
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
            sliceBytes[index] = page.slice();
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
            if (terrainEdits.count(index) > 0 || footprints.any(index) || (wasSummary && rebuild.get(index))) {
                built.add(rebuilt(index, page.coord(), decoded));
                if (wasSummary) {
                    rebuild.clear(index);
                }
            } else {
                built.add(page.page());
            }
        }
        surfaces = surfaces.publishAll(built);
        for (int w : surfaces.wanted()) {
            wantedPages.set(w);
        }
        // Changes still waiting for their rebuild show on the large grid as they do on the others: keep publishing.
        if (state.hasLiveLargeUnits() || !rebuild.isEmpty()) {
            large.publish(built, decoded);
            large.drainWanted(wantedPages);
        } else {
            large.skip(built);
        }
        if (!state.nodes().discovered() && allExpectedPagesKnown()) {
            state.discoverNodes(sliceBytes);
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

    private SurfacePage rebuilt(int index, PageCoord coord, @Nullable VoxelSlice[] decoded) {
        VoxelSlice slice = Objects.requireNonNull(LargeNavigation.slice(index, sliceBytes, terrainEdits, decoded));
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
        footprints.block(x, z);
        rebuild.set(footprints.pageOf(x, z));
    }

    /** Blocks a restored footprint's column, before the pages are published: no rebuild follows. */
    public void restoreColumn(int x, int z) {
        footprints.block(x, z);
    }

    /** Releases a footprint column; its page is rebuilt in this tick's WORLD phase. */
    public void releaseColumn(int x, int z) {
        large.beforeChange();
        footprints.release(x, z);
        rebuild.set(footprints.pageOf(x, z));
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
        @Nullable VoxelSlice[] decoded = new VoxelSlice[sliceBytes.length];
        for (int i = rebuild.nextSetBit(0); i >= 0; i = rebuild.nextSetBit(i + 1)) {
            if (sliceBytes[i] == null || (residency != null && residency.isSummary(i))) {
                continue;
            }
            built.add(rebuilt(i, new PageCoord(i % surfaces.pagesX(), i / surfaces.pagesX()), decoded));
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
            if (state.hasLiveLargeUnits()) {
                large.publish(built, decoded);
                large.drainWanted(wantedPages);
            } else {
                large.skip(built);
            }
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
