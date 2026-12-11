package dev.strategos.core.sim;

import dev.strategos.core.diag.SystemTimes;
import dev.strategos.core.sim.nav.FootprintOverlay;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.PageSummary;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.nav.SurfacePage;
import dev.strategos.core.sim.nav.TerrainEdits;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.core.sim.nav.WaterCells;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * PATH-14's third derived grid, the one ships sail on (ADR-0035): its own surfaces, portals, clusters and components,
 * built from the slices, the core's edits and the footprints by {@link PageBuilder}'s water mode. It is a function of
 * the pages that have a slice, nothing more: a page without one is not in the grid and reads as no land from its
 * neighbours, so a restored match, whose grid is built from its resident pages at first use, holds what a live one
 * does after any eviction.
 *
 * <p>It is created the first time a naval unit asks for it (or a match with naval content evicts a page), so a match
 * without naval content allocates nothing and hashes and saves as before. A page's shore depends on its neighbours'
 * border columns, so a published page rebuilds its eight neighbours too, and a page whose result did not change is not republished: a land edit far from the water changes
 * nothing here. While no naval unit lives publications are only remembered ({@link #publish}), as {@link
 * LargeNavigation} does, and the next read rebuilds those pages from the slices as they then stand. Eviction turns the
 * victims' pages into {@link PageSummary} entries, as {@link LargeNavigation}'s do, so a coarse search still crosses
 * them, and rebuilds their neighbours. A match with naval content (see {@link MatchState#hasNavalContent}) builds
 * the grid at its first eviction, ship or no ship. Unpaced; an area's summaries are the area store's format 3.
 */
final class WaterNavigation {
    private SurfaceGrid grid;
    private final PageBuilder builder = new PageBuilder(MobilityClass.NAVAL);
    private final LargeNavigation.Inputs inputs;
    private final MatchBounds bounds;
    private final BitSet changed = new BitSet();
    private final IntArrayList changedPages = new IntArrayList();
    /** The pages of the publications skipped while no naval unit lived. */
    private final BitSet skipped = new BitSet();

    private final SystemTimes times;
    private boolean stale;

    /** Builds the grid from every page that has a slice now, and from {@code summaries} of the evicted ones. */
    WaterNavigation(MatchBounds bounds, LargeNavigation.Inputs inputs, List<PageSummary> summaries, SystemTimes times) {
        this.times = times;
        this.inputs = inputs;
        this.bounds = bounds;
        this.grid = empty();
        byte[][] slices = inputs.slices();
        BitSet all = new BitSet(slices.length);
        for (int i = 0; i < slices.length; i++) {
            if (slices[i] != null) {
                all.set(i);
            }
        }
        rebuild(all, new VoxelSlice[slices.length]);
        if (!summaries.isEmpty()) {
            grid = grid.install(summaries);
        }
        beginTick(); // what the first build made is no change for any route
    }

    private SurfaceGrid empty() {
        return SurfaceGrid.empty(bounds.sizeX(), bounds.sizeZ(), MobilityClass.NAVAL, bounds.mask() != null, null);
    }

    /** The grid, brought up to date first if publications were skipped. */
    SurfaceGrid grid() {
        refresh();
        return grid;
    }

    /** The grid as it stands, in bytes: a query for a size must not trigger a rebuild. */
    long bytes() {
        return grid.bytes();
    }

    void beginTick() {
        changed.clear();
        changedPages.clear();
    }

    int changedCount() {
        refresh();
        return changedPages.size();
    }

    int changedPage(int k) {
        return changedPages.getInt(k);
    }

    /**
     * Lays published or rebuilt pages over the grid: they and their neighbours are built again. With {@code live} false
     * (no naval unit lives) they are only remembered.
     */
    void publish(List<SurfacePage> pages, @Nullable VoxelSlice[] decoded, boolean live) {
        BitSet dirty = live ? new BitSet(inputs.slices().length) : skipped;
        for (SurfacePage page : pages) {
            dirty.set(page.coord().z() * grid.pagesX() + page.coord().x());
        }
        if (!live) {
            stale = true;
            return;
        }
        refresh();
        rebuild(withNeighbours(dirty), decoded);
    }

    /** The pages in {@code index} and every page next to one of them. */
    private BitSet withNeighbours(BitSet index) {
        BitSet out = new BitSet(index.length());
        for (int i = index.nextSetBit(0); i >= 0; i = index.nextSetBit(i + 1)) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    int x = i % grid.pagesX() + dx;
                    int z = i / grid.pagesX() + dz;
                    if (x >= 0 && z >= 0 && x < grid.pagesX() && z < grid.pagesZ()) {
                        out.set(z * grid.pagesX() + x);
                    }
                }
            }
        }
        return out;
    }

    /**
     * The match is about to evict {@code victims} (their slices are still there): the grid is brought up to date, each
     * victim in it becomes a summary and the summaries are returned (null for a victim the grid has no page of).
     */
    @Nullable PageSummary[] evict(int[] victims) {
        refresh(); // even with no ship alive: a ship that comes later paths over these pages
        long start = times.start();
        BitSet gone = new BitSet(inputs.slices().length);
        IntArrayList resident = new IntArrayList(victims.length);
        @Nullable PageSummary[] out = new PageSummary[victims.length];
        SurfaceGrid settled = grid.settledFor(victims);
        for (int k = 0; k < victims.length; k++) {
            gone.set(victims[k]);
            if (grid.resident(victims[k] % grid.pagesX(), victims[k] / grid.pagesX())) {
                resident.add(victims[k]);
                out[k] = PageSummary.of(settled, victims[k]);
            }
        }
        skipped.andNot(gone);
        if (!resident.isEmpty()) {
            grid = grid.evict(resident.toIntArray());
        }
        times.naval(start); // PERF-18
        return out;
    }

    /**
     * After {@code victims} lost their slices: their neighbours are built again reading no land there, as a restored
     * match, whose evicted pages have none, builds them.
     */
    void rebuildAround(int[] victims) {
        BitSet gone = new BitSet(inputs.slices().length);
        for (int victim : victims) {
            gone.set(victim);
        }
        BitSet around = withNeighbours(gone);
        around.andNot(gone);
        rebuild(around, new VoxelSlice[inputs.slices().length]);
    }

    private void refresh() {
        if (!stale) {
            return;
        }
        stale = false;
        BitSet pages = withNeighbours(skipped);
        skipped.clear();
        rebuild(pages, new VoxelSlice[inputs.slices().length]);
        beginTick(); // no route on this grid lived while publications were skipped
    }

    private void rebuild(BitSet indices, @Nullable VoxelSlice[] decoded) {
        long start = times.start();
        build(indices, decoded);
        times.naval(start); // PERF-18: the first build and every update
    }

    private void build(BitSet indices, @Nullable VoxelSlice[] decoded) {
        byte[][] slices = inputs.slices();
        TerrainEdits edits = inputs.edits();
        FootprintOverlay footprints = inputs.footprints();
        List<SurfacePage> built = new ArrayList<>();
        for (int index = indices.nextSetBit(0); index >= 0; index = indices.nextSetBit(index + 1)) {
            VoxelSlice slice = LargeNavigation.slice(index, slices, edits, decoded);
            if (slice == null) {
                continue;
            }
            PageCoord coord = new PageCoord(index % grid.pagesX(), index / grid.pagesX());
            SurfacePage page =
                    builder.buildWater(slice, footprints.of(coord), coord, shoreProbe(slice.base(), decoded));
            if (!grid.resident(coord.x(), coord.z())
                    || page.hash() != grid.page(coord.x(), coord.z()).hash()) {
                built.add(page);
                changed.set(index);
            }
        }
        if (built.isEmpty()) {
            return;
        }
        grid = grid.publishAll(built, true);
        changedPages.clear();
        for (int page = changed.nextSetBit(0); page >= 0; page = changed.nextSetBit(page + 1)) {
            changedPages.add(page);
        }
    }

    /**
     * The neighbour columns of a page whose band starts at {@code base}, as the water mode asks for them: whether land
     * within a rise of 1 of the given floor stands there (a column outside the match, under a footprint or on a page
     * without a slice has none). The neighbour's slice may start elsewhere (PATH-13).
     */
    private PageBuilder.Shore shoreProbe(int base, @Nullable VoxelSlice[] decoded) {
        return (x, z, floor) -> {
            if (!grid.inside(x, z) || inputs.footprints().blocked(x, z)) {
                return false;
            }
            VoxelSlice slice = LargeNavigation.slice(
                    (z >> 4) * grid.pagesX() + (x >> 4), inputs.slices(), inputs.edits(), decoded);
            if (slice == null) {
                return false;
            }
            int shift = (base - slice.base()) * 16; // this page's sixteenths to the neighbour's
            return WaterCells.landFloor(slice, x & 15, z & 15, floor + shift) >= 0;
        };
    }
}
