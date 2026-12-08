package dev.strategos.core.sim.nav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.protocol.WireException;
import dev.strategos.core.protocol.WireReader;
import dev.strategos.core.protocol.WireWriter;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** M13 T5.1: {@link PageSummary} edge extraction, canonical byte codec, and memory measurement. */
class PageSummaryTest {

    @Test
    void flatPageRoundTripsThroughCodecAndFitsMemoryBudget() {
        VoxelWorld world = VoxelFixtures.flat(48, 48, 16, 1);
        SurfaceGrid grid = world.grid();
        int pageIndex = 1 * grid.pagesX() + 1;

        PageSummary summary = PageSummary.of(grid, pageIndex);
        byte[] encoded = summary.encode();
        PageSummary decoded = PageSummary.decode(encoded);

        assertThat(decoded).isEqualTo(summary);
        assertThat(decoded.hashCode()).isEqualTo(summary.hashCode());
        assertSummaryMatchesPage(summary, grid.page(1, 1), grid, pageIndex);
        assertThat(summary.bytes()).isBetween(500, 2_000);
        System.out.printf("PageSummary flat page: bytes()=%d, encoded=%d%n", summary.bytes(), encoded.length);
    }

    @Test
    void fourLayerBusyPageWithDropsAndBaseRoundTripsAndFitsMemoryBudget() {
        VoxelWorld world = new VoxelWorld(48, 32, 48);
        // Solid ground at y = 0..1 plus 3 stacked floors along the edges of page (1, 1) -> 4 layers per edge column.
        world.fill(0, 0, 0, 47, 1, 47, VoxelFixtures.SOLID);
        for (int floorY : new int[] {5, 9, 13}) {
            world.fill(16, floorY, 16, 31, floorY, 31, VoxelFixtures.SOLID);
        }
        // Carve a shaft at one interior-edge spot so there are drops too.
        world.fill(18, 2, 18, 19, 13, 19, VoxelFixtures.AIR);
        // Give page (1, 1) a non-zero band base.
        SurfaceGrid baseGrid = SurfaceGrid.empty(48, 48, MobilityClass.INFANTRY);
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        for (int pz = 0; pz < 3; pz++) {
            for (int px = 0; px < 3; px++) {
                PageCoord coord = new PageCoord(px, pz);
                VoxelSlice slice = world.slice(coord);
                if (px == 1 && pz == 1) {
                    slice = sliceWithBase(slice, 42);
                }
                baseGrid = baseGrid.publish(builder.build(slice, NavOverlay.EMPTY, coord));
            }
        }
        int pageIndex = 1 * baseGrid.pagesX() + 1;
        SurfacePage page = baseGrid.page(1, 1);
        assertThat(page.count(SurfacePage.column(0, 0))).isEqualTo(4);

        PageSummary summary = PageSummary.of(baseGrid, pageIndex);
        byte[] encoded = summary.encode();
        PageSummary decoded = PageSummary.decode(encoded);

        assertThat(decoded).isEqualTo(summary);
        assertThat(decoded.base()).isEqualTo(42);
        assertSummaryMatchesPage(decoded, page, baseGrid, pageIndex);
        assertThat(summary.bytes()).isBetween(500, 2_000);
        System.out.printf("PageSummary busy 4-layer page: bytes()=%d, encoded=%d%n", summary.bytes(), encoded.length);
    }

    @Test
    void zeroSurfacePageAndPartialBorderPageRoundTrip() {
        // Non-16-aligned grid (40 x 40) gives partial boundary pages where Components builds non-null local labels,
        // and an all-air page (0, 0) gives zero surfaces.
        VoxelWorld world = new VoxelWorld(48, 16, 48);
        world.fill(16, 0, 0, 47, 1, 47, VoxelFixtures.SOLID);
        SurfaceGrid grid = SurfaceGrid.empty(40, 40, MobilityClass.INFANTRY);
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        for (int pz = 0; pz < grid.pagesZ(); pz++) {
            for (int px = 0; px < grid.pagesX(); px++) {
                PageCoord coord = new PageCoord(px, pz);
                grid = grid.publish(builder.build(world.slice(coord), NavOverlay.EMPTY, coord));
            }
        }

        PageSummary emptySummary = PageSummary.of(grid, 0);
        assertThat(emptySummary.local().count).isZero();
        assertThat(PageSummary.decode(emptySummary.encode())).isEqualTo(emptySummary);

        int partialIndex = 2 * grid.pagesX() + 2;
        PageSummary partialSummary = PageSummary.of(grid, partialIndex);
        assertThat(partialSummary.local().labels).isNotNull();
        assertThat(PageSummary.decode(partialSummary.encode())).isEqualTo(partialSummary);
    }

    @Test
    void nonEdgeColumnsHaveZeroCountAndThrowOnSurfaceAccess() {
        SurfaceGrid grid = VoxelFixtures.flat(48, 48, 16, 1).grid();
        PageSummary summary = PageSummary.of(grid, 4);
        int interior = SurfacePage.column(5, 7);

        assertThat(summary.count(interior)).isZero();
        assertThatThrownBy(() -> summary.surface(interior, 0)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> summary.target(interior, 0, Dir.N)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> summary.component(interior, 0)).isInstanceOf(IndexOutOfBoundsException.class);
    }

    @Test
    void codecRejectsMalformedOrNonCanonicalEncodings() {
        SurfaceGrid grid = VoxelFixtures.flat(48, 48, 16, 1).grid();
        PageSummary summary = PageSummary.of(grid, 4);
        byte[] valid = summary.encode();

        // Truncated
        byte[] truncated = Arrays.copyOf(valid, valid.length - 1);
        assertThatThrownBy(() -> PageSummary.decode(truncated)).isInstanceOf(WireException.class);

        // Trailing byte
        byte[] trailing = Arrays.copyOf(valid, valid.length + 1);
        assertThatThrownBy(() -> PageSummary.decode(trailing)).isInstanceOf(WireException.class);

        // Invalid packed edge-column triple (>= 125)
        byte[] badCounts = valid.clone();
        // Skip coord(0,0)->2B? Wait: write a dedicated bad packet using WireWriter.
        WireWriter badPack = new WireWriter();
        badPack.writeVarInt(1).writeVarInt(1).writeVarInt(0).writeLong(summary.hash());
        badPack.writeVarInt(1); // localCount = 1
        badPack.writeBoolean(false);
        for (int i = 0; i < 4; i++) {
            badPack.writeLong(0);
        }
        badPack.writeVarInt(0); // drops = 0
        badPack.writeByte(125); // invalid triple >= 125
        for (int i = 1; i < 20; i++) {
            badPack.writeByte(0);
        }
        assertThatThrownBy(() -> PageSummary.decode(badPack.toByteArray())).isInstanceOf(WireException.class);
        assertThat(badCounts.length).isGreaterThan(0);

        // Unlinked direction with non-zero target bits in edgeLayers
        WireWriter badTarget = new WireWriter();
        badTarget.writeVarInt(0).writeVarInt(0).writeVarInt(0).writeLong(123L);
        badTarget.writeVarInt(1).writeBoolean(false);
        for (int i = 0; i < 4; i++) {
            badTarget.writeLong(0);
        }
        badTarget.writeVarInt(0);
        badTarget.writeByte(1); // column 0 has 1 surface
        for (int i = 1; i < 20; i++) {
            badTarget.writeByte(0);
        }
        badTarget.writeInt(Surface.pack(16, 32, Surface.GROUND, 0, 0)); // no links!
        badTarget.writeShort(1); // non-zero target bits for dir 0 despite not linked
        badTarget.writeVarInt(0);
        badTarget.writeVarInt(0); // 0 portals
        assertThatThrownBy(() -> PageSummary.decode(badTarget.toByteArray())).isInstanceOf(WireException.class);

        // Non-canonical -0.0 or NaN portal cost
        WireWriter badCost = new WireWriter();
        badCost.writeVarInt(0).writeVarInt(0).writeVarInt(0).writeLong(123L);
        badCost.writeVarInt(1).writeBoolean(false);
        for (int i = 0; i < 4; i++) {
            badCost.writeLong(0);
        }
        badCost.writeVarInt(0);
        badCost.writeByte(1 + 5); // columns 0 and 1 have 1 surface each
        for (int i = 1; i < 20; i++) {
            badCost.writeByte(0);
        }
        for (int s = 0; s < 2; s++) {
            badCost.writeInt(Surface.pack(16, 32, Surface.GROUND, 0, 0));
            badCost.writeShort(0);
            badCost.writeVarInt(0);
        }
        badCost.writeVarInt(2); // 2 portal nodes
        badCost.writeVarInt(0); // node 0 (col 0, layer 0)
        badCost.writeVarInt(3); // delta-1 = 3 -> node 4 (col 1, layer 0)
        badCost.writeDouble(-0.0); // non-canonical -0.0
        badCost.writeDouble(1.0);
        assertThatThrownBy(() -> PageSummary.decode(badCost.toByteArray())).isInstanceOf(WireException.class);

        // Embedded read leaves remaining bytes untouched
        WireWriter embedded = new WireWriter();
        summary.write(embedded);
        embedded.writeInt(999);
        WireReader in = new WireReader(embedded.toByteArray());
        assertThat(PageSummary.read(in)).isEqualTo(summary);
        assertThat(in.readInt()).isEqualTo(999);
        in.expectEnd();
    }

    private static void assertSummaryMatchesPage(
            PageSummary summary, SurfacePage page, SurfaceGrid grid, int pageIndex) {
        assertThat(summary.coord()).isEqualTo(page.coord());
        assertThat(summary.base()).isEqualTo(page.base());
        assertThat(summary.hash()).isEqualTo(page.hash());
        for (int x = 0; x < VoxelSlice.SIDE; x++) {
            for (int z = 0; z < VoxelSlice.SIDE; z++) {
                int col = SurfacePage.column(x, z);
                boolean edge = x == 0 || x == VoxelSlice.SIDE - 1 || z == 0 || z == VoxelSlice.SIDE - 1;
                if (!edge) {
                    assertThat(summary.count(col)).isZero();
                    continue;
                }
                assertThat(summary.count(col)).isEqualTo(page.count(col));
                for (int layer = 0; layer < page.count(col); layer++) {
                    assertThat(summary.surface(col, layer)).isEqualTo(page.surface(col, layer));
                    assertThat(summary.component(col, layer)).isEqualTo(page.component(col, layer));
                    for (int dir = 0; dir < Dir.COUNT; dir++) {
                        assertThat(summary.target(col, layer, dir)).isEqualTo(page.target(col, layer, dir));
                    }
                }
            }
        }
        Portals.Node node = grid.portals().page(pageIndex);
        assertThat(summary.portalNodes()).isEqualTo(node.nodes);
        assertThat(summary.portalCost()).isEqualTo(node.cost);
        Components.Local local = grid.components().local(pageIndex);
        assertThat(summary.local().count).isEqualTo(local.count);
        assertThat(summary.local().labels).isEqualTo(local.labels);
        assertThat(summary.local().masks).isEqualTo(local.masks);
        assertThat(summary.local().drops).isEqualTo(local.drops);
    }

    private static VoxelSlice sliceWithBase(VoxelSlice slice, int base) {
        short[] voxels = new short[VoxelSlice.SIDE * VoxelSlice.SIDE * slice.height()];
        for (int x = 0; x < VoxelSlice.SIDE; x++) {
            for (int z = 0; z < VoxelSlice.SIDE; z++) {
                for (int y = 0; y < slice.height(); y++) {
                    voxels[VoxelSlice.index(x, y, z, slice.height())] = slice.get(x, y, z);
                }
            }
        }
        return new VoxelSlice(slice.height(), base, voxels, slice.materials());
    }
}
