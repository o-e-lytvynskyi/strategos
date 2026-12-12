package dev.strategos.core.client.build;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.PlacementRules;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.WaterCells;
import java.util.BitSet;
import org.junit.jupiter.api.Test;

/**
 * The client's shore rule over block classes: the column reader (the server's own {@link WaterCells} functions), the
 * one-deep shallow and the building's blocked column, and what a cursor beside a pond reads with and without the
 * per-recompute cache.
 */
class ShoreViewTest {
    private static final short WATER = BlockClass.of(0, BlockClass.PASSABLE | BlockClass.WATER);
    private static final short LAND = BlockClass.SOLID;
    private static final int SIZE = 40;
    private static final int HEIGHT = 12;

    /** Land to level 3 (floor at 4 blocks), a pond x 10..24, z 10..24 two deep, a shallow x 30..34 one deep. */
    private static final class World implements ClientPlacement.Columns {
        int reads;

        @Override
        public int navalTop(int x, int z) {
            return WaterCells.navalTop(voxels, x, z);
        }

        @Override
        public int landFloor(int x, int z, int waterFloor) {
            return WaterCells.landFloor(voxels, x, z, waterFloor);
        }

        final WaterCells.Voxels voxels = new WaterCells.Voxels() {
            @Override
            public int height() {
                return HEIGHT;
            }

            @Override
            public short get(int x, int y, int z) {
                return read(x, y, z);
            }
        };

        @Override
        public double floor(int x, int z) {
            return 4;
        }

        @Override
        public boolean node(int x, int z) {
            return false;
        }

        short read(int x, int y, int z) {
            reads++;
            if (y <= 1) {
                return LAND;
            }
            boolean pond = x >= 10 && x <= 24 && z >= 10 && z <= 24;
            boolean shallow = x >= 30 && x <= 34 && z >= 10 && z <= 24;
            if (y == 2 && (pond || shallow)) {
                return WATER;
            }
            if (y == 3 && pond) {
                return WATER;
            }
            return y <= 3 ? LAND : BlockClass.AIR;
        }
    }

    @Test
    void aTwoDeepRunWithRoomIsAShoreCellOnlyBesideLandAndAShallowIsNone() {
        World w = new World();
        ShoreView view = new ShoreView(w, new BitSet(), SIZE, SIZE);

        assertThat(view.shoreFloor(10, 15))
                .as("the pond's edge: land to its west")
                .isEqualTo(4.0);
        assertThat(view.shoreFloor(17, 17)).as("open water").isNaN();
        assertThat(view.shoreFloor(31, 15))
                .as("a one-deep shallow is no naval cell")
                .isNaN();
        assertThat(view.shoreFloor(5, 5)).as("dry land").isNaN();
        assertThat(view.roomyWater(17, 17)).isTrue();
        assertThat(view.roomyWater(31, 15)).isFalse();
    }

    @Test
    void aColumnUnderAKnownBuildingIsBlockedAsTheServersOverlayBlocksIt() {
        World w = new World();
        BitSet taken = new BitSet();
        taken.set(10 * SIZE + 15); // the pond's edge column itself
        taken.set(9 * SIZE + 20); // the land west of (10, 20)
        ShoreView view = new ShoreView(w, taken, SIZE, SIZE);

        assertThat(view.shoreFloor(10, 15)).as("a building stands on it").isNaN();
        assertThat(view.shoreFloor(10, 20))
                .as("its only land neighbour is a building's")
                .isNaN();
        assertThat(view.shoreFloor(10, 22)).as("an untouched edge").isEqualTo(4.0);
    }

    @Test
    void theCacheReadsEachColumnOnceWhereWithoutItEveryQuestionReadsItAgain() {
        // a cursor beside the pond: a 5 x 8 footprint's 40 cells each ask for a shore floor and for room
        World cached = new World();
        ShoreView view = new ShoreView(cached, new BitSet(), SIZE, SIZE);
        World fresh = new World();
        for (int x = 7; x < 12; x++) {
            for (int z = 12; z < 20; z++) {
                view.shoreFloor(x, z);
                view.roomyWater(x, z);
                new ShoreView(fresh, new BitSet(), SIZE, SIZE).shoreFloor(x, z); // no memory between questions
                new ShoreView(fresh, new BitSet(), SIZE, SIZE).roomyWater(x, z);
            }
        }
        System.out.println("shore view: a pond-side cursor reads " + cached.reads + " voxels with the cache, "
                + fresh.reads + " without");
        assertThat(cached.reads).isLessThan(fresh.reads / 3);
    }

    @Test
    void theNavalColumnReaderIsTheServersRule() {
        World w = new World();

        assertThat(WaterCells.navalTop(w.voxels, 17, 17)).isEqualTo(3);
        assertThat(WaterCells.navalTop(w.voxels, 31, 15)).isEqualTo(-1);
        assertThat(WaterCells.navalTop(w.voxels, 5, 5)).isEqualTo(-1);
        assertThat(WaterCells.landFloor(w.voxels, 9, 15, 4 * 16))
                .as("the bank's top is 3 + 1")
                .isEqualTo(4 * 16);
        assertThat(PlacementRules.NO_LAND).isNaN();
    }
}
