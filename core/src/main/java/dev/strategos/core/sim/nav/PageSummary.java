package dev.strategos.core.sim.nav;

import dev.strategos.core.protocol.WireException;
import dev.strategos.core.protocol.WireReader;
import dev.strategos.core.protocol.WireWriter;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.sim.MatchBounds;
import java.util.Arrays;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * What an evicted page keeps (M13 §2.3, §1.6 row 10): the 60 edge columns (count, packed surfaces, in-page link
 * layers, local components), band base, page hash, frozen {@link Portals} basis (nodes and intra-page costs), and
 * frozen {@link Components.Local}. Enough for resident neighbours to update their shared borders identically as if the
 * page were still resident, and to restore the page without running Dijkstra.
 */
@CoreApi
public final class PageSummary {
    static final int EDGE_COLUMNS = 60;
    private static final int SLOTS = SurfacePage.COLUMNS * SurfacePage.MAX_LAYERS;
    private static final int MAX_PAGES = 2_048;

    static int edgeOrdinal(int column) {
        int x = column >> 4;
        int z = column & 15;
        if (x == 0) {
            return z;
        }
        if (x == VoxelSlice.SIDE - 1) {
            return 44 + z;
        }
        if (z == 0) {
            return 16 + ((x - 1) << 1);
        }
        if (z == VoxelSlice.SIDE - 1) {
            return 16 + ((x - 1) << 1) + 1;
        }
        return -1;
    }

    static int edgeColumn(int ord) {
        if (ord < 16) {
            return ord;
        }
        if (ord >= 44) {
            return (VoxelSlice.SIDE - 1) * VoxelSlice.SIDE + (ord - 44);
        }
        int k = ord - 16;
        int x = 1 + (k >> 1);
        int z = (k & 1) == 0 ? 0 : VoxelSlice.SIDE - 1;
        return SurfacePage.column(x, z);
    }

    private final PageCoord coord;
    private final int base;
    private final long hash;
    private final byte[] edgeStart;
    private final int[] edgeSurfaces;
    private final short[] edgeLayers;
    private final short[] edgeComponent;
    private final int[] portalNodes;
    private final double[] portalCost;
    private final Components.Local local;
    private final @Nullable HaloStrip halo;
    private final short @Nullable [] placementFloors;

    private PageSummary(
            PageCoord coord,
            int base,
            long hash,
            byte[] edgeStart,
            int[] edgeSurfaces,
            short[] edgeLayers,
            short[] edgeComponent,
            int[] portalNodes,
            double[] portalCost,
            Components.Local local,
            @Nullable HaloStrip halo,
            short @Nullable [] placementFloors) {
        this.coord = coord;
        this.base = base;
        this.hash = hash;
        this.edgeStart = edgeStart;
        this.edgeSurfaces = edgeSurfaces;
        this.edgeLayers = edgeLayers;
        this.edgeComponent = edgeComponent;
        this.portalNodes = portalNodes;
        this.portalCost = portalCost;
        this.local = local;
        this.halo = halo;
        this.placementFloors = placementFloors;
    }

    /** Captures a summary from a resident page as {@code grid} holds it. */
    public static PageSummary of(SurfaceGrid grid, int pageIndex) {
        return of(grid, pageIndex, null);
    }

    /** Captures a summary from a resident page, carrying {@code halo} for evicted large-grid neighbours. */
    public static PageSummary of(SurfaceGrid grid, int pageIndex, @Nullable HaloStrip halo) {
        int pages = grid.pagesX() * grid.pagesZ();
        if (pageIndex < 0 || pageIndex >= pages) {
            throw new IllegalArgumentException("page " + pageIndex + " outside 0.." + pages);
        }
        int px = pageIndex % grid.pagesX();
        int pz = pageIndex / grid.pagesX();
        SurfacePage page = grid.page(px, pz);

        byte[] edgeStart = new byte[EDGE_COLUMNS + 1];
        int total = 0;
        for (int ord = 0; ord < EDGE_COLUMNS; ord++) {
            edgeStart[ord] = (byte) total;
            total += page.count(edgeColumn(ord));
        }
        edgeStart[EDGE_COLUMNS] = (byte) total;

        int[] edgeSurfaces = new int[total];
        short[] edgeLayers = new short[total];
        short[] edgeComponent = new short[total];
        int at = 0;
        for (int ord = 0; ord < EDGE_COLUMNS; ord++) {
            int col = edgeColumn(ord);
            int count = page.count(col);
            for (int layer = 0; layer < count; layer++) {
                edgeSurfaces[at] = page.surface(col, layer);
                edgeLayers[at] = page.layers(col, layer);
                edgeComponent[at] = (short) page.component(col, layer);
                at++;
            }
        }

        Portals.Node node = grid.portals().page(pageIndex);
        Components.Local local = grid.components().local(pageIndex);
        return new PageSummary(
                page.coord(),
                page.base(),
                page.hash(),
                edgeStart,
                edgeSurfaces,
                edgeLayers,
                edgeComponent,
                node.nodes,
                node.cost,
                local,
                halo,
                null);
    }

    /** Attaches the original placement heights to a clean infantry page before eviction. */
    public PageSummary withPlacementFloors(short[] floors) {
        if (floors.length != SurfacePage.COLUMNS) {
            throw new IllegalArgumentException("invalid placement column count");
        }
        return new PageSummary(
                coord,
                base,
                hash,
                edgeStart,
                edgeSurfaces,
                edgeLayers,
                edgeComponent,
                portalNodes,
                portalCost,
                local,
                halo,
                floors.clone());
    }

    public boolean hasPlacementFloors() {
        return placementFloors != null;
    }

    public int placementFloor(int column) {
        return Objects.requireNonNull(placementFloors)[column];
    }

    public PageCoord coord() {
        return coord;
    }

    public int base() {
        return base;
    }

    public long hash() {
        return hash;
    }

    int count(int column) {
        int ord = edgeOrdinal(column);
        if (ord < 0) {
            return 0;
        }
        return (edgeStart[ord + 1] & 0xFF) - (edgeStart[ord] & 0xFF);
    }

    int surface(int column, int layer) {
        return edgeSurfaces[edgeIndex(column, layer)];
    }

    int target(int column, int layer, int dir) {
        int i = edgeIndex(column, layer);
        if (!Surface.linked(edgeSurfaces[i], dir)) {
            return -1;
        }
        return (edgeLayers[i] >>> (2 * dir)) & 3;
    }

    int component(int column, int layer) {
        return edgeComponent[edgeIndex(column, layer)];
    }

    int[] portalNodes() {
        return portalNodes;
    }

    double[] portalCost() {
        return portalCost;
    }

    Components.Local local() {
        return local;
    }

    public @Nullable HaloStrip halo() {
        return halo;
    }

    private int edgeIndex(int column, int layer) {
        int ord = edgeOrdinal(column);
        if (ord < 0) {
            throw new IndexOutOfBoundsException("column " + column + " is not an edge column");
        }
        int start = edgeStart[ord] & 0xFF;
        int count = (edgeStart[ord + 1] & 0xFF) - start;
        if (layer < 0 || layer >= count) {
            throw new IndexOutOfBoundsException("layer " + layer + " of column " + column + " with " + count);
        }
        return start + layer;
    }

    /** Memory of the summary's own edge data and optional halo strip, in bytes, counted as {@link SurfacePage#bytes()}. */
    public int bytes() {
        return 16
                + edgeStart.length
                + 4 * edgeSurfaces.length
                + 2 * edgeLayers.length
                + 2 * edgeComponent.length
                + (halo == null ? 0 : halo.bytes())
                + (placementFloors == null ? 0 : Short.BYTES * placementFloors.length);
    }

    /** Encodes this summary into its canonical byte form. */
    public byte[] encode() {
        WireWriter out = new WireWriter(512);
        write(out);
        return out.toByteArray();
    }

    /** Decodes {@link #encode()}'s canonical byte form; anything malformed or non-canonical throws {@link WireException}. */
    public static PageSummary decode(byte[] bytes) {
        WireReader in = new WireReader(bytes);
        PageSummary summary = read(in);
        in.expectEnd();
        return summary;
    }

    /** Writes this summary's canonical encoding into {@code out}. */
    public void write(WireWriter out) {
        out.writeVarInt(coord.x());
        out.writeVarInt(coord.z());
        out.writeVarInt(base);
        out.writeLong(hash);

        out.writeVarInt(local.count);
        out.writeBoolean(local.labels != null);
        if (local.labels != null) {
            for (int s = 0; s < SLOTS; s++) {
                out.writeVarInt(local.labels[s] + 1);
            }
        }
        for (long mask : local.masks) {
            out.writeLong(mask);
        }
        out.writeVarInt(local.drops.length);
        for (long drop : local.drops) {
            out.writeVarInt((int) (drop >>> 32));
            out.writeVarInt((int) drop);
        }

        for (int ord = 0; ord < EDGE_COLUMNS; ord += 3) {
            int c0 = (edgeStart[ord + 1] & 0xFF) - (edgeStart[ord] & 0xFF);
            int c1 = (edgeStart[ord + 2] & 0xFF) - (edgeStart[ord + 1] & 0xFF);
            int c2 = (edgeStart[ord + 3] & 0xFF) - (edgeStart[ord + 2] & 0xFF);
            out.writeByte(c0 + 5 * c1 + 25 * c2);
        }
        for (int i = 0; i < edgeSurfaces.length; i++) {
            out.writeInt(edgeSurfaces[i]);
            out.writeShort(edgeLayers[i] & 0xFFFF);
            out.writeVarInt(edgeComponent[i] & 0xFFFF);
        }

        int k = portalNodes.length;
        out.writeVarInt(k);
        if (k > 0) {
            out.writeVarInt(portalNodes[0]);
            for (int i = 1; i < k; i++) {
                out.writeVarInt(portalNodes[i] - portalNodes[i - 1] - 1);
            }
            for (int i = 0; i < k; i++) {
                for (int j = 0; j < k; j++) {
                    if (i != j) {
                        out.writeDouble(portalCost[i * k + j]);
                    }
                }
            }
        }
        // The low bit is the original halo flag. The high bit adds the placement heights.
        out.writeByte((halo == null ? 0 : 1) | (placementFloors == null ? 0 : 2));
        if (halo != null) {
            halo.write(out);
        }
        if (placementFloors != null) {
            for (short height : placementFloors) {
                out.writeShort(height + 1);
            }
        }
    }

    /** Reads one {@link PageSummary} written by {@link #write(WireWriter)}; rejects malformed or non-canonical bytes. */
    public static PageSummary read(WireReader in) {
        int px = in.readVarInt(MAX_PAGES);
        int pz = in.readVarInt(MAX_PAGES);
        PageCoord coord = new PageCoord(px, pz);
        int base = in.readVarInt(MatchBounds.MAX_HEIGHT);
        long hash = in.readLong();

        int localCount = in.readVarInt(SLOTS);
        boolean hasLabels = in.readBoolean();
        int[] labels = null;
        if (hasLabels) {
            labels = new int[SLOTS];
            for (int s = 0; s < SLOTS; s++) {
                labels[s] = in.readVarInt(localCount) - 1;
            }
        }
        long[] masks = new long[localCount * 4];
        for (int i = 0; i < masks.length; i++) {
            masks[i] = in.readLong();
        }
        int dropCount = in.readVarInt(localCount * localCount);
        long[] drops = new long[dropCount];
        for (int i = 0; i < dropCount; i++) {
            int from = in.readVarInt(localCount - 1);
            int to = in.readVarInt(localCount - 1);
            long drop = (long) from << 32 | to;
            if (i > 0 && drop <= drops[i - 1]) {
                throw new WireException("drops out of order or repeated");
            }
            drops[i] = drop;
        }
        Components.Local local = new Components.Local(labels, localCount, masks, drops);

        byte[] edgeStart = new byte[EDGE_COLUMNS + 1];
        int total = 0;
        for (int ord = 0; ord < EDGE_COLUMNS; ord += 3) {
            int packed = in.readUnsignedByte();
            if (packed >= 125) {
                throw new WireException("packed edge counts " + packed + " out of range");
            }
            int c0 = packed % 5;
            int c1 = (packed / 5) % 5;
            int c2 = packed / 25;
            edgeStart[ord] = (byte) total;
            total += c0;
            edgeStart[ord + 1] = (byte) total;
            total += c1;
            edgeStart[ord + 2] = (byte) total;
            total += c2;
        }
        edgeStart[EDGE_COLUMNS] = (byte) total;

        int[] edgeSurfaces = new int[total];
        short[] edgeLayers = new short[total];
        short[] edgeComponent = new short[total];
        if (total > 0 && localCount == 0) {
            throw new WireException("edge surfaces with zero local components");
        }
        for (int i = 0; i < total; i++) {
            int s = in.readInt();
            int layers = in.readUnsignedShort();
            for (int dir = 0; dir < Dir.COUNT; dir++) {
                if (!Surface.linked(s, dir) && ((layers >>> (2 * dir)) & 3) != 0) {
                    throw new WireException("target bits set for unlinked direction " + dir);
                }
            }
            int comp = in.readVarInt(localCount - 1);
            edgeSurfaces[i] = s;
            edgeLayers[i] = (short) layers;
            edgeComponent[i] = (short) comp;
        }

        int k = in.readVarInt(EDGE_COLUMNS * SurfacePage.MAX_LAYERS);
        int[] portalNodes = new int[k];
        double[] portalCost = new double[k * k];
        if (k > 0) {
            int prev = in.readVarInt();
            int expectedPage = prev / SLOTS;
            validatePortalNode(prev, expectedPage, edgeStart);
            portalNodes[0] = prev;
            for (int i = 1; i < k; i++) {
                long next = (long) prev + 1 + in.readVarInt();
                if (next > Integer.MAX_VALUE) {
                    throw new WireException("portal node beyond int range");
                }
                int node = (int) next;
                validatePortalNode(node, expectedPage, edgeStart);
                portalNodes[i] = node;
                prev = node;
            }
            for (int i = 0; i < k; i++) {
                for (int j = 0; j < k; j++) {
                    if (i == j) {
                        portalCost[i * k + j] = 0.0;
                    } else {
                        double c = in.readDouble();
                        if (Double.isNaN(c)
                                || c < 0.0
                                || Double.doubleToRawLongBits(c) != Double.doubleToLongBits(c)
                                || Double.doubleToRawLongBits(c) == Long.MIN_VALUE) {
                            throw new WireException("invalid portal cost " + c);
                        }
                        portalCost[i * k + j] = c;
                    }
                }
            }
        }
        int flags = in.readUnsignedByte();
        if (flags > 3) {
            throw new WireException("invalid page summary flags");
        }
        HaloStrip halo = (flags & 1) != 0 ? HaloStrip.read(in) : null;
        short[] floors = null;
        if ((flags & 2) != 0) {
            floors = new short[SurfacePage.COLUMNS];
            for (int col = 0; col < floors.length; col++) {
                int height = in.readUnsignedShort() - 1;
                if (height >= 2 * (MatchBounds.MAX_HEIGHT * 16 + 9)) {
                    throw new WireException("invalid placement height");
                }
                floors[col] = (short) height;
            }
        }
        return new PageSummary(
                coord,
                base,
                hash,
                edgeStart,
                edgeSurfaces,
                edgeLayers,
                edgeComponent,
                portalNodes,
                portalCost,
                local,
                halo,
                floors);
    }

    private static void validatePortalNode(int node, int expectedPage, byte[] edgeStart) {
        if (node / SLOTS != expectedPage) {
            throw new WireException("portal node " + node + " outside page " + expectedPage);
        }
        int col = (node / SurfacePage.MAX_LAYERS) % SurfacePage.COLUMNS;
        int ord = edgeOrdinal(col);
        if (ord < 0) {
            throw new WireException("portal node column " + col + " is not an edge column");
        }
        int count = (edgeStart[ord + 1] & 0xFF) - (edgeStart[ord] & 0xFF);
        int layer = node % SurfacePage.MAX_LAYERS;
        if (layer >= count) {
            throw new WireException("portal node layer " + layer + " >= count " + count);
        }
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof PageSummary other
                && coord.equals(other.coord)
                && base == other.base
                && hash == other.hash
                && Arrays.equals(edgeStart, other.edgeStart)
                && Arrays.equals(edgeSurfaces, other.edgeSurfaces)
                && Arrays.equals(edgeLayers, other.edgeLayers)
                && Arrays.equals(edgeComponent, other.edgeComponent)
                && Arrays.equals(portalNodes, other.portalNodes)
                && Arrays.equals(portalCost, other.portalCost)
                && local.count == other.local.count
                && Arrays.equals(local.labels, other.local.labels)
                && Arrays.equals(local.masks, other.local.masks)
                && Arrays.equals(local.drops, other.local.drops)
                && Objects.equals(halo, other.halo)
                && Arrays.equals(placementFloors, other.placementFloors);
    }

    @Override
    public int hashCode() {
        int h = coord.hashCode();
        h = 31 * h + base;
        h = 31 * h + Long.hashCode(hash);
        h = 31 * h + Arrays.hashCode(edgeSurfaces);
        h = 31 * h + Arrays.hashCode(portalNodes);
        h = 31 * h + Arrays.hashCode(portalCost);
        h = 31 * h + local.count;
        h = 31 * h + Objects.hashCode(halo);
        return h;
    }
}
