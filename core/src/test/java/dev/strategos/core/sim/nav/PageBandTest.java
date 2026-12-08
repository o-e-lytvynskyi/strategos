package dev.strategos.core.sim.nav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.protocol.WireException;
import dev.strategos.core.protocol.WireWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** PATH-13 (M13 spec §2.2): a Y band per page; every arena page is base 0 and nothing about it changes. */
class PageBandTest {
    private static final int HEIGHT = 20;
    private static final int MIN_Y = -64;

    /** A page of {@code HEIGHT} levels, solid below {@code top(x, z)}. */
    private static VoxelSlice slice(int base, java.util.function.BiFunction<Integer, Integer, Integer> top) {
        return slice(base, HEIGHT, top);
    }

    private static VoxelSlice slice(
            int base, int height, java.util.function.BiFunction<Integer, Integer, Integer> top) {
        short[] voxels = new short[VoxelSlice.SIDE * VoxelSlice.SIDE * height];
        Arrays.fill(voxels, BlockClass.AIR);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = 0; y < top.apply(x, z); y++) {
                    voxels[VoxelSlice.index(x, y, z, height)] = BlockClass.SOLID;
                }
            }
        }
        return new VoxelSlice(height, base, voxels, SliceMaterials.none());
    }

    @Test
    void baseZeroEncodesAsItAlwaysDid() {
        VoxelSlice s = slice(0, (x, z) -> 3);
        WireWriter old = new WireWriter(1_024);
        old.writeVarInt(HEIGHT);
        for (int column = 0; column < 256; column++) {
            old.writeVarInt(2); // two runs: three solid levels, then air
            old.writeVarInt(BlockClass.SOLID & 0xFFFF);
            old.writeVarInt(3);
            old.writeVarInt(BlockClass.AIR & 0xFFFF);
            old.writeVarInt(HEIGHT - 3);
        }

        assertThat(s.encode()).isEqualTo(old.toByteArray());
        assertThat(VoxelSlice.decode(s.encode())).isEqualTo(s);
        assertThat(VoxelSlice.decode(s.encode()).base()).isZero();
    }

    @Test
    void aBaseRoundTripsAndChangesTheHash() {
        VoxelSlice zero = slice(0, (x, z) -> 3);
        VoxelSlice based = slice(37, (x, z) -> 3);

        VoxelSlice back = VoxelSlice.decode(based.encode());

        assertThat(back).isEqualTo(based);
        assertThat(back.base()).isEqualTo(37);
        assertThat(VoxelSlice.baseOf(based.encode())).isEqualTo(37);
        assertThat(VoxelSlice.baseOf(zero.encode())).isZero();
        assertThat(based.hash()).isNotEqualTo(zero.hash());
        assertThat(based).isNotEqualTo(zero);
        assertThat(based.edited(new int[] {0}, new short[] {BlockClass.AIR}).base())
                .isEqualTo(37);
    }

    @Test
    void aMalformedBaseIsRefused() {
        WireWriter outOfRange = new WireWriter(16);
        outOfRange.writeVarInt(HEIGHT | 0x100);
        outOfRange.writeVarInt(600); // 600 + 20 > 512
        WireWriter zero = new WireWriter(16);
        zero.writeVarInt(HEIGHT | 0x100);
        zero.writeVarInt(0); // a base of 0 has one form only
        WireWriter noHeight = new WireWriter(16);
        noHeight.writeVarInt(0x100);
        noHeight.writeVarInt(5);

        assertThatThrownBy(() -> VoxelSlice.decode(outOfRange.toByteArray())).isInstanceOf(WireException.class);
        assertThatThrownBy(() -> VoxelSlice.decode(zero.toByteArray())).isInstanceOf(WireException.class);
        assertThatThrownBy(() -> VoxelSlice.decode(noHeight.toByteArray())).isInstanceOf(WireException.class);
        assertThatThrownBy(() -> slice(500, (x, z) -> 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theBandStartsBelowTheLowestGround() {
        int[] flat = new int[256];
        Arrays.fill(flat, 64);
        int[] ridge = flat.clone();
        ridge[17] = 30;

        assertThat(PageBand.base(flat, MIN_Y, 319, 128)).isEqualTo(64 - 16 + 64);
        assertThat(PageBand.base(ridge, MIN_Y, 319, 128)).isEqualTo(30 - 16 + 64);
        assertThat(PageBand.base(flat, MIN_Y, 319, 128))
                .as("a page at the match's foot")
                .isEqualTo(112);
        assertThat(PageBand.base(sea(-60), MIN_Y, 319, 128))
                .as("clamped at the bottom")
                .isZero();
        assertThat(PageBand.base(sea(300), MIN_Y, 319, 128))
                .as("clamped so the band stays inside: 384 - 128")
                .isEqualTo(256);
        assertThat(PageBand.base(sea(300), MIN_Y, 50, 128))
                .as("a band as tall as the match")
                .isZero();
    }

    private static int[] sea(int y) {
        int[] h = new int[256];
        Arrays.fill(h, y);
        return h;
    }

    /**
     * Two pages whose bands lie 50 blocks apart over ground 151 blocks above the match's bottom: page 0's band starts
     * at 100, page 1's at 150, so their relative floors (816 and 16) differ by 800 sixteenths while the ground is level.
     * The first eight rows of page 1 stay level; the others stand two blocks higher.
     */
    private static SurfaceGrid ridge() {
        VoxelSlice left = slice(100, 60, (x, z) -> 51); // 51 solid levels: ground 151 blocks up
        VoxelSlice right = slice(150, 20, (x, z) -> z < 8 ? 1 : 3); // ground 151, and 153 for rows 8..15
        SurfaceGrid grid = SurfaceGrid.empty(32, 16, MobilityClass.INFANTRY);
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        List<SurfacePage> pages = new ArrayList<>();
        pages.add(builder.build(left, NavOverlay.EMPTY, new PageCoord(0, 0)));
        pages.add(builder.build(right, NavOverlay.EMPTY, new PageCoord(1, 0)));
        return grid.publishAll(pages);
    }

    @Test
    void floorsAreAbsoluteAcrossAPageEdge() {
        SurfaceGrid grid = ridge();

        assertThat(grid.base(3, 3)).isEqualTo(100);
        assertThat(grid.base(20, 3)).isEqualTo(150);
        assertThat(grid.absFloor(3, 3, 0)).isEqualTo(151 * 16);
        assertThat(grid.absFloor(20, 3, 0)).isEqualTo(151 * 16);
        assertThat(grid.absFloor(20, 10, 0)).isEqualTo(153 * 16);
        assertThat(Surface.floor(grid.surface(20, 3, 0)))
                .as("relative to its own page")
                .isEqualTo(16);
        assertThat(grid.page(1, 0).base()).isEqualTo(150);
        assertThat(grid.page(1, 0).hash()).isNotEqualTo(grid.page(0, 0).hash());
    }

    @Test
    void edgeLinksFollowTheAbsoluteRise() {
        SurfaceGrid grid = ridge();

        for (int z = 0; z < 16; z++) {
            int east = grid.neighbour(15, z, 0, Dir.E);
            int west = grid.neighbour(16, z, 0, Dir.W);
            if (z < 8) {
                assertThat(east).as("level at row %d", z).isZero();
                assertThat(west).isZero();
            } else {
                assertThat(east).as("two blocks up at row %d", z).isNegative();
                assertThat(west)
                        .as("two blocks down at row %d is a drop within 3", z)
                        .isZero();
            }
        }
    }

    @Test
    void aPathCrossesTheEdgeAndTheNodeKnowsItsWorldHeight() {
        SurfaceGrid grid = ridge();
        GridAStar search = new GridAStar();

        GridAStar.Result r = search.search(grid, grid.node(2, 2, 0), 20, 2, 20_000);

        assertThat(r.status()).isEqualTo(PathStatus.OK);
        assertThat(r.nodes()).contains(grid.node(15, 2, 0), grid.node(16, 2, 0)).endsWith(grid.node(20, 2, 0));
        double worldY = MIN_Y + grid.absFloor(grid.node(20, 2, 0)) / 16.0;
        assertThat(worldY).isEqualTo(MIN_Y + 150 + Surface.floor(grid.surface(20, 2, 0)) / 16.0);
        assertThat(PathService.startNode(grid, 20.5, worldY, 2.5, MIN_Y)).isEqualTo(grid.node(20, 2, 0));
        assertThat(PathService.startNode(grid, 2.5, MIN_Y + 151.0, 2.5, MIN_Y)).isEqualTo(grid.node(2, 2, 0));
        assertThat(LineOfWalk.walk(grid, grid.node(2, 2, 0), 2.5, 2.5, 20.5, 2.5))
                .isEqualTo(grid.node(20, 2, 0));
    }
}
