package dev.strategos.core.testkit;

import dev.strategos.core.content.StartSlot;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.SliceSource;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.NavOverlay;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.nav.SurfacePage;
import dev.strategos.core.sim.nav.VoxelSlice;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * A captured natural-terrain fixture for L1 tests and headless benchmarks (AI-16, M13 T8): {@code pagesX x pagesZ}
 * chunk-aligned pages, each holding a {@link VoxelSlice} captured with its per-page Y band ({@code base} above {@code
 * minY}, height {@code sliceHeight}) and materials.
 *
 * <p>Canonical binary format (gzip-compressed in {@code terrain/<biome>.bin.gz}):
 * <ol>
 *   <li>Magic {@code "STTF"} (4 ASCII bytes) and format version {@code 1} (big-endian int);
 *   <li>Grid dimensions {@code pagesX}, {@code pagesZ}, world bounds {@code minY}, {@code maxY}, and {@code
 *       sliceHeight} (big-endian ints);
 *   <li>For each page in row-major order ({@code pz * pagesX + px}): the page's {@code bandBase} (big-endian int), the
 *       encoded slice byte length (big-endian int), and the canonical {@link VoxelSlice#encode()} payload (which starts
 *       with the band base and per-column {@code (blockClass, length)} varint runs, followed by {@code SliceMaterials}
 *       when non-empty).
 * </ol>
 */
public final class TerrainFixture {
    /** The ten biomes captured from S8's seed and squares (M13 spec §1.6 row 8). */
    public static final List<String> BIOMES = List.of(
            "plains",
            "forest",
            "taiga",
            "desert",
            "savanna",
            "swamp",
            "jungle",
            "windswept_hills",
            "badlands",
            "river");

    /** Format version written by {@link #encode()} and accepted by {@link #decode(byte[])}. */
    public static final int FORMAT_VERSION = 1;

    private static final byte[] MAGIC = "STTF".getBytes(StandardCharsets.US_ASCII);
    private static final double DEFAULT_FLOOR_Y = 64.0;
    private static final int START_MARGIN = 32;

    /** Summary of surfaces built from a fixture's slices for pinning and regression checks. */
    public record Summary(int pages, long standableColumns, long totalSurfaces, double meanSurfacesPerColumn) {}

    private final int pagesX;
    private final int pagesZ;
    private final int minY;
    private final int maxY;
    private final int sliceHeight;
    private final int[] bases;
    private final byte[][] encodedSlices;

    private TerrainFixture(
            int pagesX, int pagesZ, int minY, int maxY, int sliceHeight, int[] bases, byte[][] encodedSlices) {
        this.pagesX = pagesX;
        this.pagesZ = pagesZ;
        this.minY = minY;
        this.maxY = maxY;
        this.sliceHeight = sliceHeight;
        this.bases = bases;
        this.encodedSlices = encodedSlices;
    }

    /** Loads a committed fixture by biome name (e.g. {@code "forest"}) from {@code /terrain/<name>.bin.gz}. */
    public static TerrainFixture load(String name) {
        String resource = "/terrain/" + name + ".bin.gz";
        try (InputStream in = TerrainFixture.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalArgumentException("no terrain fixture " + resource + " on classpath");
            }
            return decode(in.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException("failed to read terrain fixture " + resource, e);
        }
    }

    /** Builds a fixture from {@code pagesX * pagesZ} slices in row-major {@code (pz * pagesX + px)} order. */
    public static TerrainFixture of(
            int pagesX, int pagesZ, int minY, int maxY, int sliceHeight, List<VoxelSlice> slices) {
        if (pagesX < 1 || pagesZ < 1) {
            throw new IllegalArgumentException("grid " + pagesX + " x " + pagesZ + " must be positive");
        }
        if (maxY <= minY || maxY - minY > MatchBounds.MAX_HEIGHT) {
            throw new IllegalArgumentException("height range " + minY + ".." + maxY + " invalid");
        }
        if (sliceHeight < 1 || sliceHeight > VoxelSlice.MAX_HEIGHT) {
            throw new IllegalArgumentException("sliceHeight " + sliceHeight + " invalid");
        }
        int expected = pagesX * pagesZ;
        if (slices.size() != expected) {
            throw new IllegalArgumentException("expected " + expected + " slices, got " + slices.size());
        }
        int[] bases = new int[expected];
        byte[][] encoded = new byte[expected][];
        for (int i = 0; i < expected; i++) {
            VoxelSlice s = slices.get(i);
            if (s.height() != sliceHeight) {
                throw new IllegalArgumentException(
                        "slice " + i + " has height " + s.height() + ", expected " + sliceHeight);
            }
            bases[i] = s.base();
            encoded[i] = s.encode();
        }
        return new TerrainFixture(pagesX, pagesZ, minY, maxY, sliceHeight, bases, encoded);
    }

    /**
     * Tiles the named fixtures into a {@code pagesX x pagesZ} grid. Each tile has the dimensions of the loaded
     * fixtures and cycles through {@code names} in row-major tile order, sharing the underlying encoded slice arrays.
     */
    public static TerrainFixture mosaic(List<String> names, int pagesX, int pagesZ) {
        if (names.isEmpty()) {
            throw new IllegalArgumentException("mosaic requires at least one fixture name");
        }
        if (pagesX < 1 || pagesZ < 1) {
            throw new IllegalArgumentException("mosaic " + pagesX + " x " + pagesZ + " must be positive");
        }
        Map<String, TerrainFixture> cache = new HashMap<>();
        List<TerrainFixture> sources = new ArrayList<>(names.size());
        for (String name : names) {
            sources.add(cache.computeIfAbsent(name, TerrainFixture::load));
        }
        TerrainFixture first = sources.getFirst();
        int srcPagesX = first.pagesX();
        int srcPagesZ = first.pagesZ();
        int minY = first.minY();
        int maxY = first.maxY();
        int sliceHeight = first.sliceHeight();
        for (TerrainFixture src : sources) {
            if (src.pagesX() != srcPagesX
                    || src.pagesZ() != srcPagesZ
                    || src.minY() != minY
                    || src.maxY() != maxY
                    || src.sliceHeight() != sliceHeight) {
                throw new IllegalArgumentException("mosaic fixtures must share dimensions and Y bounds");
            }
        }
        int tilesX = (pagesX + srcPagesX - 1) / srcPagesX;
        int total = pagesX * pagesZ;
        int[] bases = new int[total];
        byte[][] encoded = new byte[total][];
        for (int pz = 0; pz < pagesZ; pz++) {
            int tz = pz / srcPagesZ;
            int lz = pz % srcPagesZ;
            for (int px = 0; px < pagesX; px++) {
                int tx = px / srcPagesX;
                int lx = px % srcPagesX;
                TerrainFixture src = sources.get((tz * tilesX + tx) % sources.size());
                int srcIdx = lz * srcPagesX + lx;
                int dstIdx = pz * pagesX + px;
                bases[dstIdx] = src.bases[srcIdx];
                encoded[dstIdx] = src.encodedSlices[srcIdx];
            }
        }
        return new TerrainFixture(pagesX, pagesZ, minY, maxY, sliceHeight, bases, encoded);
    }

    /** Decodes the gzip-compressed canonical format. */
    public static TerrainFixture decode(byte[] gzipped) {
        try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(gzipped))) {
            return decodeUncompressed(gz.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException("malformed gzip terrain fixture", e);
        }
    }

    /** Decodes the uncompressed canonical payload. */
    public static TerrainFixture decodeUncompressed(byte[] raw) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw))) {
            byte[] magic = in.readNBytes(MAGIC.length);
            if (!Arrays.equals(magic, MAGIC)) {
                throw new IllegalArgumentException("invalid terrain fixture magic");
            }
            int version = in.readInt();
            if (version != FORMAT_VERSION) {
                throw new IllegalArgumentException("unsupported terrain fixture version " + version);
            }
            int pagesX = in.readInt();
            int pagesZ = in.readInt();
            int minY = in.readInt();
            int maxY = in.readInt();
            int sliceHeight = in.readInt();
            if (pagesX < 1 || pagesZ < 1 || sliceHeight < 1 || sliceHeight > VoxelSlice.MAX_HEIGHT) {
                throw new IllegalArgumentException("invalid terrain fixture header");
            }
            int total = pagesX * pagesZ;
            int[] bases = new int[total];
            byte[][] encoded = new byte[total][];
            for (int i = 0; i < total; i++) {
                int bandBase = in.readInt();
                int len = in.readInt();
                if (len < 1) {
                    throw new IllegalArgumentException("invalid slice length " + len + " at page " + i);
                }
                byte[] sliceBytes = in.readNBytes(len);
                if (sliceBytes.length != len) {
                    throw new EOFException("truncated slice " + i);
                }
                if (VoxelSlice.baseOf(sliceBytes) != bandBase) {
                    throw new IllegalArgumentException("page " + i + " band base mismatch");
                }
                bases[i] = bandBase;
                encoded[i] = sliceBytes;
            }
            if (in.read() != -1) {
                throw new IllegalArgumentException("trailing bytes in terrain fixture");
            }
            return new TerrainFixture(pagesX, pagesZ, minY, maxY, sliceHeight, bases, encoded);
        } catch (IOException e) {
            throw new UncheckedIOException("malformed terrain fixture", e);
        }
    }

    /** Encodes this fixture in the gzip-compressed canonical format. */
    public byte[] encode() {
        byte[] raw = encodeUncompressed();
        ByteArrayOutputStream out = new ByteArrayOutputStream(raw.length / 4 + 64);
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(raw);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    /** Encodes this fixture in the deterministic uncompressed canonical format. */
    public byte[] encodeUncompressed() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(pagesX * pagesZ * 1024);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.write(MAGIC);
            out.writeInt(FORMAT_VERSION);
            out.writeInt(pagesX);
            out.writeInt(pagesZ);
            out.writeInt(minY);
            out.writeInt(maxY);
            out.writeInt(sliceHeight);
            for (int i = 0; i < encodedSlices.length; i++) {
                out.writeInt(bases[i]);
                out.writeInt(encodedSlices[i].length);
                out.write(encodedSlices[i]);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    public int pagesX() {
        return pagesX;
    }

    public int pagesZ() {
        return pagesZ;
    }

    public int sizeX() {
        return pagesX * VoxelSlice.SIDE;
    }

    public int sizeZ() {
        return pagesZ * VoxelSlice.SIDE;
    }

    public int minY() {
        return minY;
    }

    public int maxY() {
        return maxY;
    }

    public int sliceHeight() {
        return sliceHeight;
    }

    public int pageCount() {
        return pagesX * pagesZ;
    }

    public int base(PageCoord coord) {
        return bases[index(coord)];
    }

    /** Decodes and returns the {@link VoxelSlice} of page {@code coord}. */
    public VoxelSlice slice(PageCoord coord) {
        return VoxelSlice.decode(encodedSlices[index(coord)]);
    }

    /** Returns a copy of the encoded slice bytes of page {@code coord}. */
    public byte[] sliceBytes(PageCoord coord) {
        return encodedSlices[index(coord)].clone();
    }

    /** A {@link SliceSource} serving this fixture's pages by slice hash. */
    public SliceSource sliceSource() {
        Long2ObjectOpenHashMap<byte[]> byHash = new Long2ObjectOpenHashMap<>(encodedSlices.length);
        for (byte[] encoded : encodedSlices) {
            long hash = VoxelSlice.decode(encoded).hash();
            byHash.putIfAbsent(hash, encoded);
        }
        return hash -> {
            byte[] found = byHash.get(hash);
            return found == null ? null : found.clone();
        };
    }

    /** Match bounds sized to this fixture's dimensions and world Y range. */
    public MatchBounds bounds() {
        double floor = Math.max(minY, Math.min(maxY, DEFAULT_FLOOR_Y));
        return new MatchBounds(sizeX(), sizeZ(), minY, maxY, floor);
    }

    /** Builds every page and publishes them into a {@link SurfaceGrid}. */
    public SurfaceGrid grid() {
        return grid(MobilityClass.INFANTRY, NavOverlay.EMPTY);
    }

    public SurfaceGrid grid(MobilityClass mobility, NavOverlay overlay) {
        SurfaceGrid grid = SurfaceGrid.empty(sizeX(), sizeZ(), mobility);
        PageBuilder builder = new PageBuilder(mobility);
        List<SurfacePage> built = new ArrayList<>(pageCount());
        for (int pz = 0; pz < pagesZ; pz++) {
            for (int px = 0; px < pagesX; px++) {
                PageCoord coord = new PageCoord(px, pz);
                built.add(builder.build(slice(coord), overlay, coord));
            }
        }
        return grid.publishAll(built);
    }

    /** Computes the surface count summary across all pages using the standard infantry builder. */
    public Summary summarize() {
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        long standable = 0;
        long totalSurfaces = 0;
        for (int pz = 0; pz < pagesZ; pz++) {
            for (int px = 0; px < pagesX; px++) {
                PageCoord coord = new PageCoord(px, pz);
                SurfacePage page = builder.build(slice(coord), NavOverlay.EMPTY, coord);
                for (int col = 0; col < SurfacePage.COLUMNS; col++) {
                    int c = page.count(col);
                    if (c > 0) {
                        standable++;
                        totalSurfaces += c;
                    }
                }
            }
        }
        long columns = (long) pageCount() * SurfacePage.COLUMNS;
        double mean = columns == 0 ? 0.0 : (double) totalSurfaces / columns;
        return new Summary(pageCount(), standable, totalSurfaces, mean);
    }

    /**
     * Picks two standable start slots inside the bounds with margin for scenario starting entities, searching outward
     * from opposite quadrants.
     */
    public List<StartSlot> defaultStartSlots() {
        int margin = Math.min(START_MARGIN, Math.min(sizeX(), sizeZ()) / 4);
        int x0 = Math.max(margin, sizeX() / 4);
        int z0 = Math.max(margin, sizeZ() / 4);
        int x1 = Math.min(sizeX() - 1 - margin, sizeX() * 3 / 4);
        int z1 = Math.min(sizeZ() - 1 - margin, sizeZ() * 3 / 4);
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        return List.of(
                findStandableSlot(builder, x0, z0, margin, 270f), findStandableSlot(builder, x1, z1, margin, 90f));
    }

    private StartSlot findStandableSlot(PageBuilder builder, int targetX, int targetZ, int margin, float yaw) {
        int maxR = Math.max(sizeX(), sizeZ());
        for (int r = 0; r <= maxR; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue;
                    }
                    int x = targetX + dx;
                    int z = targetZ + dz;
                    if (x < margin || z < margin || x >= sizeX() - margin || z >= sizeZ() - margin) {
                        continue;
                    }
                    PageCoord coord = PageCoord.of(x, z);
                    SurfacePage page = builder.build(slice(coord), NavOverlay.EMPTY, coord);
                    int col = SurfacePage.column(x & 15, z & 15);
                    if (page.count(col) == 0) {
                        continue;
                    }
                    int surface = page.surface(col, 0);
                    int kind = Surface.kind(surface);
                    if (kind == Surface.DEEP_WATER || kind == Surface.HAZARD) {
                        continue;
                    }
                    int y = page.base() + Surface.floor(surface) / 16;
                    return new StartSlot(x, y, z, yaw);
                }
            }
        }
        return new StartSlot(targetX, (int) Math.round(DEFAULT_FLOOR_Y - minY), targetZ, yaw);
    }

    private int index(PageCoord coord) {
        if (coord.x() < 0 || coord.x() >= pagesX || coord.z() < 0 || coord.z() >= pagesZ) {
            throw new IllegalArgumentException("page " + coord + " outside " + pagesX + " x " + pagesZ);
        }
        return coord.z() * pagesX + coord.x();
    }
}
