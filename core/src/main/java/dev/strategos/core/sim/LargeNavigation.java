package dev.strategos.core.sim;

import dev.strategos.core.sim.nav.FootprintOverlay;
import dev.strategos.core.sim.nav.HaloStrip;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.PageSummary;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.nav.SurfacePage;
import dev.strategos.core.sim.nav.TerrainEdits;
import dev.strategos.core.sim.nav.VoxelSlice;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * PATH-11's second derived grid; a changed border also rebuilds its neighbouring page's footprint clearance. Only a
 * match with a live large unit reads it, so while none lives (and the core has no change waiting for its rebuild) a
 * publication is skipped: its pages are remembered and the grid is marked stale. The next read, or the next kept
 * publication, rebuilds those pages from the slices, edits and footprints, which is what the skipped publications would
 * have added up to.
 */
final class LargeNavigation {
    /** The infantry-side state the large grid derives from; read when it is rebuilt. */
    interface Inputs {
        SurfaceGrid infantry();

        byte[][] slices();

        TerrainEdits edits();

        FootprintOverlay footprints();
    }

    private SurfaceGrid grid;
    private final PageBuilder builder = new PageBuilder(MobilityClass.LARGE);
    private final BitSet changed = new BitSet();
    private final BitSet known = new BitSet();
    private final BitSet wanted = new BitSet();
    private final IntArrayList changedPages = new IntArrayList();
    private final long[] borderSignatures;
    private final BitSet signatureKnown;
    /**
     * Per page, the directions (as {@link #direction}) in which its neighbour was no page of the infantry grid with a
     * slice when the page was last built: the page's halo there reads walls. Such a neighbour's return rebuilds the
     * page; one that was there all along changes it only if its border did.
     */
    private final byte[] haloWalls;

    private final @Nullable HaloStrip[] halos;
    private final int[] haloBases;
    private final BitSet installedHalos;

    private final Inputs inputs;
    /** Pages whose columns every build reads as walls, while a publication builds neighbours of evicted pages. */
    private @Nullable BitSet hidden;

    private boolean stale;
    /** The pages of the skipped publications, to build when the grid is next needed. */
    private final BitSet skipped = new BitSet();
    /** Whether the core has changed a footprint or an edit since the last skipped publication. */
    private boolean changesSince;
    /** What those looked like before the first such change; null for none held at all. */
    private @Nullable FootprintOverlay syncedFootprints;

    private @Nullable TerrainEdits syncedEdits;

    LargeNavigation(MatchBounds bounds, Inputs inputs, SurfaceGrid.@Nullable Pacing pacing) {
        this.inputs = inputs;
        grid = SurfaceGrid.empty(bounds.sizeX(), bounds.sizeZ(), MobilityClass.LARGE, bounds.mask() != null, pacing);
        int pages = grid.pagesX() * grid.pagesZ();
        borderSignatures = new long[pages * 8];
        haloWalls = new byte[pages];
        halos = new HaloStrip[pages];
        haloBases = new int[pages];
        installedHalos = new BitSet(pages);
        signatureKnown = new BitSet(pages);
    }

    /** The grid as the large units need it: brought up to date first if publications were skipped. */
    SurfaceGrid grid() {
        refresh();
        return grid;
    }

    /**
     * One stage of a tick's share of the grid's paced rebuilding (see {@link SurfaceGrid#settleStage}); a stale grid
     * settles too, the backlog being part of its state.
     */
    void settleStage(boolean clusters) {
        grid = grid.settleStage(clusters);
    }

    /**
     * Whether the grid still has something to rebuild. While it has, publications are kept even if no large unit
     * lives: a stale grid never holds a backlog, so a restored match (which rebuilds a stale grid at once) and a live
     * one drain the same way.
     */
    boolean waits() {
        return grid.backlog() > 0;
    }

    /** The grid as it stands, for its backlog: stale or not, nothing is rebuilt. */
    SurfaceGrid current() {
        return grid;
    }

    /** What the grid still has to rebuild, null when nothing. */
    SurfaceGrid.@Nullable PaceState pace() {
        return grid.pace();
    }

    /** Leaves the grid's backlog as it was saved, on a grid built from the pages first. */
    void restorePace(SurfaceGrid.PaceState state) {
        refresh();
        grid = grid.withPace(state);
    }

    /** The grid as it stands, stale or not: a query for a size must not trigger a rebuild. */
    long bytes() {
        long haloBytes = 0;
        for (int p = 0; p < halos.length; p++) {
            HaloStrip halo = halos[p];
            if (halo != null && !installedHalos.get(p)) {
                haloBytes += halo.bytes();
            }
        }
        return grid.bytes()
                + haloBytes
                + Long.BYTES * (long) borderSignatures.length
                + Integer.BYTES * (long) haloBases.length
                + (signatureKnown.size() + installedHalos.size()) / Byte.SIZE;
    }

    void beginTick() {
        changed.clear();
        changedPages.clear();
        wanted.clear();
    }

    void drainWanted(BitSet dest) {
        if (!wanted.isEmpty()) {
            dest.or(wanted);
            wanted.clear();
        }
    }

    /** The grid with the nodes of {@code pages} settled, for their summaries. */
    SurfaceGrid settledFor(int[] pages) {
        refresh();
        grid = grid.settledFor(pages);
        return grid;
    }

    PageSummary[] evict(int[] victims) {
        if (victims.length == 0) {
            return new PageSummary[0];
        }
        refresh();
        byte[][] slices = inputs.slices();
        TerrainEdits edits = inputs.edits();
        @Nullable VoxelSlice[] decoded = new VoxelSlice[slices.length];
        PageSummary[] summaries = new PageSummary[victims.length];
        for (int k = 0; k < victims.length; k++) {
            int v = victims[k];
            VoxelSlice slice = slice(v, slices, edits, decoded);
            HaloStrip halo = slice != null ? HaloStrip.of(slice) : null;
            summaries[k] = PageSummary.of(grid, v, halo);
            halos[v] = halo;
            haloBases[v] = summaries[k].base();
            installedHalos.clear(v);
        }
        grid = grid.evict(victims);
        return summaries;
    }

    /**
     * After {@code victims} left the infantry grid: any resident neighbour of a victim without a captured halo strip
     * is built again reading walls there, as a restored match without a strip would build it. Victims with a
     * {@link HaloStrip} keep their edge in their summary, so no neighbour is rebuilt.
     */
    void rebuildHalos(int[] victims) {
        SurfaceGrid infantry = inputs.infantry();
        byte[][] slices = inputs.slices();
        BitSet gone = new BitSet(slices.length);
        for (int victim : victims) {
            if (halos[victim] == null) {
                gone.set(victim);
            }
        }
        if (gone.isEmpty()) {
            return;
        }
        VoxelSlice[] decoded = new VoxelSlice[slices.length];
        BitSet affected = new BitSet(slices.length);
        for (int victim : victims) {
            if (!gone.get(victim)) {
                continue;
            }
            int x = victim % grid.pagesX();
            int z = victim / grid.pagesX();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    int nx = x + dx;
                    int nz = z + dz;
                    if ((dx == 0 && dz == 0) || nx < 0 || nz < 0 || nx >= grid.pagesX() || nz >= grid.pagesZ()) {
                        continue;
                    }
                    int at = nz * grid.pagesX() + nx;
                    if (infantry.resident(nx, nz)
                            && slices[at] != null
                            && !affected.get(at)
                            && !sawWalls(nx, nz, -dx, -dz)
                            && edgeChanges(at, -dx, -dz, null, gone, inputs.footprints(), inputs.edits(), decoded)) {
                        affected.set(at);
                    }
                }
            }
        }
        if (!affected.isEmpty()) {
            hidden = gone;
            try {
                publish(affected, null, decoded, inputs.footprints(), inputs.edits(), false, false);
            } finally {
                hidden = null;
            }
        }
    }

    /**
     * Whether page {@code index}, built with its neighbour {@code (dx, dz)} away reading as walls, would differ from
     * one built with its real columns; without a difference the page's wall bit there is cleared: its content is what
     * a full build gives either way.
     */
    private boolean haloDiffers(
            int x,
            int z,
            int dx,
            int dz,
            int neighbour,
            FootprintOverlay footprints,
            TerrainEdits edits,
            @Nullable VoxelSlice[] decoded) {
        if (x < 0 || z < 0 || x >= grid.pagesX() || z >= grid.pagesZ()) {
            return false;
        }
        int at = z * grid.pagesX() + x;
        BitSet walls = new BitSet(at + 1);
        walls.set(neighbour);
        if (!inputs.infantry().resident(x, z) || edgeChanges(at, dx, dz, walls, null, footprints, edits, decoded)) {
            return true;
        }
        haloWalls[at] &= (byte) ~(1 << direction(dx, dz));
        return false;
    }

    /** Whether page {@code index}'s edge towards {@code (dx, dz)} differs between two readings of its neighbours. */
    private boolean edgeChanges(
            int index,
            int dx,
            int dz,
            @Nullable BitSet hideBefore,
            @Nullable BitSet hideAfter,
            FootprintOverlay footprints,
            TerrainEdits edits,
            @Nullable VoxelSlice[] decoded) {
        VoxelSlice slice = slice(index, inputs.slices(), edits, decoded);
        if (slice == null) {
            return true;
        }
        PageCoord coord = new PageCoord(index % grid.pagesX(), index / grid.pagesX());
        SurfaceGrid infantry = inputs.infantry();
        byte[][] slices = inputs.slices();
        return builder.haloChanges(
                slice,
                footprints.of(coord),
                coord,
                columns(infantry, slices, edits, decoded, footprints, slice.base(), hideBefore),
                columns(infantry, slices, edits, decoded, footprints, slice.base(), hideAfter),
                dx,
                dz);
    }

    void install(List<PageSummary> summaries) {
        if (summaries.isEmpty()) {
            return;
        }
        grid = grid.install(summaries);
        for (PageSummary summary : summaries) {
            int idx = summary.coord().z() * grid.pagesX() + summary.coord().x();
            known.set(idx);
            HaloStrip halo = summary.halo();
            halos[idx] = halo;
            haloBases[idx] = summary.base();
            installedHalos.set(idx, halo != null);
        }
    }

    int changedCount() {
        refresh();
        return changedPages.size();
    }

    int changedPage(int k) {
        return changedPages.getInt(k);
    }

    /**
     * Skips a publication while no large unit lives; the grid is rebuilt when one needs it. What the rebuild sees is
     * the state this publication left: edits the core makes after it are laid over the grid by the WORLD phase's own
     * publication, as they would have been had every publication been kept. The caller keeps publications while such
     * a change is still waiting for its rebuild.
     */
    void skip(List<SurfacePage> pages) {
        skip(pages, null, null);
    }

    void skip(List<SurfacePage> pages, @Nullable BitSet extraSkipped, @Nullable BitSet invalidatedSignatures) {
        stale = true;
        for (SurfacePage page : pages) {
            skipped.set(page.coord().z() * grid.pagesX() + page.coord().x());
        }
        if (extraSkipped != null) {
            skipped.or(extraSkipped);
        }
        if (invalidatedSignatures != null) {
            signatureKnown.andNot(invalidatedSignatures);
        }
        changesSince = false;
        syncedFootprints = null;
        syncedEdits = null;
    }

    /** Called before the core changes a footprint or an edit: keeps the state a pending rebuild must still see. */
    void beforeChange() {
        if (stale && !changesSince) {
            changesSince = true;
            syncedFootprints = inputs.footprints().any() ? inputs.footprints().copy() : null;
            syncedEdits = inputs.edits().empty() ? null : inputs.edits().copy();
        }
    }

    private void refresh() {
        if (!stale) {
            return;
        }
        stale = false;
        FootprintOverlay footprints = inputs.footprints();
        TerrainEdits edits = inputs.edits();
        if (changesSince) {
            footprints =
                    syncedFootprints != null ? syncedFootprints : new FootprintOverlay(grid.pagesX(), grid.pagesZ());
            edits = syncedEdits != null ? syncedEdits : new TerrainEdits(inputs.slices().length);
        }
        changesSince = false;
        syncedFootprints = null;
        syncedEdits = null;
        BitSet pages = (BitSet) skipped.clone();
        skipped.clear();
        publish(pages, null, new VoxelSlice[inputs.slices().length], footprints, edits, true, true);
        // No large unit lived while publications were skipped, so no route on this grid is there to be invalidated.
        changed.clear();
        changedPages.clear();
    }

    void publish(List<SurfacePage> pages, @Nullable VoxelSlice[] decoded, boolean immediate) {
        publish(pages, null, null, decoded, immediate);
    }

    void publish(
            List<SurfacePage> pages,
            @Nullable BitSet extraDirty,
            @Nullable BitSet invalidatedSignatures,
            @Nullable VoxelSlice[] decoded,
            boolean immediate) {
        BitSet indices = new BitSet(inputs.slices().length);
        for (SurfacePage page : pages) {
            indices.set(page.coord().z() * grid.pagesX() + page.coord().x());
        }
        refresh();
        if (invalidatedSignatures != null) {
            signatureKnown.andNot(invalidatedSignatures);
        }
        publish(indices, extraDirty, decoded, inputs.footprints(), inputs.edits(), immediate, true);
    }

    private void publish(
            BitSet pageIndices,
            @Nullable BitSet extraDirty,
            @Nullable VoxelSlice[] decoded,
            FootprintOverlay footprints,
            TerrainEdits edits,
            boolean immediate,
            boolean askForHalo) {
        SurfaceGrid infantry = inputs.infantry();
        byte[][] slices = inputs.slices();
        BitSet dirty = new BitSet(slices.length);
        for (int index = pageIndices.nextSetBit(0); index >= 0; index = pageIndices.nextSetBit(index + 1)) {
            int x = index % grid.pagesX();
            int z = index / grid.pagesX();
            mark(dirty, x, z);
            if (!askForHalo) {
                continue; // only these pages are built again: their borders are as they were
            }
            boolean wasNonResident = !grid.resident(x, z);
            VoxelSlice slice = slice(index, slices, edits, decoded);
            HaloStrip oldHalo = halos[index];
            int oldBase = haloBases[index];
            boolean knownSig = signatureKnown.get(index);
            int slot = 0;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    long signature = slice == null ? 0 : borderSignature(slice, footprints, x, z, dx, dz);
                    int at = index * 8 + slot++;
                    boolean borderChanged;
                    if (knownSig) {
                        borderChanged = borderSignatures[at] != signature;
                    } else if (oldHalo != null && slice != null) {
                        borderChanged = oldBase != slice.base() || !oldHalo.matchesEdge(slice, dx, dz);
                    } else {
                        borderChanged = true;
                    }
                    if (borderChanged
                            || (wasNonResident
                                    && sawWalls(x + dx, z + dz, -dx, -dz)
                                    && haloDiffers(x + dx, z + dz, -dx, -dz, index, footprints, edits, decoded))) {
                        mark(dirty, x + dx, z + dz);
                    }
                    borderSignatures[at] = signature;
                }
            }
            if (slice != null) {
                halos[index] = null;
                haloBases[index] = 0;
                installedHalos.clear(index);
            }
            signatureKnown.set(index);
        }
        if (extraDirty != null) {
            dirty.or(extraDirty);
        }
        // Infantry rebuilding and the halo share effective slices for this publication only.
        List<SurfacePage> built = new ArrayList<>();
        for (int index = dirty.nextSetBit(0); index >= 0; index = dirty.nextSetBit(index + 1)) {
            PageCoord coord = new PageCoord(index % grid.pagesX(), index / grid.pagesX());
            if (!infantry.resident(coord.x(), coord.z())) continue;
            VoxelSlice slice = slice(index, slices, edits, decoded);
            if (slice == null) continue;
            PageBuilder.Columns columns = columns(infantry, slices, edits, decoded, footprints, slice.base(), hidden);
            SurfacePage page = builder.build(slice, footprints.of(coord), coord, columns);
            // A neighbour in SUMMARY state keeps its halo strip in halos[at]; only a neighbour with neither slice nor
            // halo strip reads as walls until it returns.
            int walls = 0;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    int nx = coord.x() + dx;
                    int nz = coord.z() + dz;
                    if (nx >= 0 && nz >= 0 && nx < grid.pagesX() && nz < grid.pagesZ()) {
                        int at = nz * grid.pagesX() + nx;
                        boolean hasHalo = slices[at] != null || halos[at] != null;
                        if (askForHalo && !infantry.resident(nx, nz) && !hasHalo) {
                            wanted.set(at);
                        }
                        if (!hasHalo || (hidden != null && hidden.get(at))) {
                            walls |= 1 << direction(dx, dz);
                        }
                    }
                }
            }
            haloWalls[index] = (byte) walls;
            if (!known.get(index)
                    || !grid.resident(coord.x(), coord.z())
                    || page.hash() != grid.page(coord.x(), coord.z()).hash()) {
                built.add(page);
                changed.set(index);
            }
            known.set(index);
        }
        if (!built.isEmpty()) {
            grid = grid.publishAll(built, immediate);
            for (int w : grid.wanted()) {
                wanted.set(w);
            }
            changedPages.clear();
            for (int page = changed.nextSetBit(0); page >= 0; page = changed.nextSetBit(page + 1)) {
                changedPages.add(page);
            }
        }
    }

    /**
     * The neighbouring columns of a page whose band starts at {@code base}: a neighbour's slice may start elsewhere
     * (PATH-13), so a floor is read in its band and the answer given back in the page's own.
     */
    private PageBuilder.Columns columns(
            SurfaceGrid infantry,
            byte[][] slices,
            TerrainEdits edits,
            @Nullable VoxelSlice[] decoded,
            FootprintOverlay footprints,
            int base,
            @Nullable BitSet hide) {
        return (x, z, floor, clearance) -> {
            if (!infantry.inside(x, z) || footprints.blocked(x, z)) return -1;
            int index = (z >> 4) * grid.pagesX() + (x >> 4);
            if (hide != null && hide.get(index)) return -1;
            VoxelSlice slice = slice(index, slices, edits, decoded);
            if (slice == null) {
                HaloStrip halo = halos[index];
                if (halo == null) return -1;
                int shift = (base - haloBases[index]) * 16; // this page's sixteenths to the neighbour's
                if (floor + shift < 0) return -1;
                int support = halo.supportingFloor(x & 15, z & 15, floor + shift, clearance);
                return support < 0 ? support : support - shift;
            }
            int shift = (base - slice.base()) * 16; // this page's sixteenths to the neighbour's
            if (floor + shift < 0) return -1;
            int support = PageBuilder.supportingFloor(slice, x & 15, z & 15, floor + shift, clearance);
            return support < 0 ? support : support - shift;
        };
    }

    /** Full-height effective border classes: headroom and footprint changes matter even without surface changes. */
    private static long borderSignature(
            VoxelSlice slice, FootprintOverlay footprints, int pageX, int pageZ, int dx, int dz) {
        long hash = (0xcbf29ce484222325L ^ slice.height()) * 0x100000001b3L;
        int minX = dx < 0 ? 0 : dx > 0 ? 15 : 0;
        int maxX = dx == 0 ? 15 : minX;
        int minZ = dz < 0 ? 0 : dz > 0 ? 15 : 0;
        int maxZ = dz == 0 ? 15 : minZ;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                hash = (hash ^ (footprints.blocked(pageX * 16 + x, pageZ * 16 + z) ? 1 : 0)) * 0x100000001b3L;
                for (int y = 0; y < slice.height(); y++) {
                    int cls = slice.get(x, y, z) & 0xFFFF;
                    hash = (hash ^ (cls & 0xFF)) * 0x100000001b3L;
                    hash = (hash ^ (cls >>> 8)) * 0x100000001b3L;
                }
            }
        }
        return hash;
    }

    /** The index of direction {@code (dx, dz)}, not (0, 0), among a page's eight, in the signatures' order. */
    static int direction(int dx, int dz) {
        int at = (dx + 1) * 3 + (dz + 1);
        return at > 4 ? at - 1 : at;
    }

    /** Whether the page at {@code (x, z)}, when in the grid, was last built reading walls in direction {@code (dx, dz)}. */
    private boolean sawWalls(int x, int z, int dx, int dz) {
        return x >= 0
                && z >= 0
                && x < grid.pagesX()
                && z < grid.pagesZ()
                && (haloWalls[z * grid.pagesX() + x] & (1 << direction(dx, dz))) != 0;
    }

    private void mark(BitSet dirty, int x, int z) {
        if (x >= 0 && z >= 0 && x < grid.pagesX() && z < grid.pagesZ()) dirty.set(z * grid.pagesX() + x);
    }

    static @Nullable VoxelSlice slice(int index, byte[][] slices, TerrainEdits edits, @Nullable VoxelSlice[] decoded) {
        if (slices[index] == null) return null;
        VoxelSlice cached = decoded[index];
        if (cached == null) {
            cached = edits.applyTo(index, VoxelSlice.decode(slices[index]));
            decoded[index] = cached;
        }
        return cached;
    }
}
