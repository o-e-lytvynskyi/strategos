package dev.strategos.core.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * BLD-13.1 in L1 (M9 spec §2.10): a line is cut into end-to-end segments with no gap and no overlap, in either
 * direction and along either axis; each stands at its own base, the highest floor under its columns, so a step puts the next
 * segment at its own height; the named indices are gates.
 */
class WallLineTest {
    static final WallLine.Floor FLAT = (x, z) -> 33;

    /** The columns a segment covers along its run, as the footprint of a 4 x 1 blueprint at its rotation does. */
    private static List<Integer> run(WallLine.Segment s, boolean alongX) {
        List<Integer> out = new ArrayList<>();
        for (int k = 0; k < 4; k++) {
            out.add(alongX ? s.x() + k : s.z() + k);
        }
        return out;
    }

    @Test
    void segmentsRunEndToEndWithNoGapAndNoOverlapInEveryDirection() {
        java.util.Random rng = new java.util.Random(7);
        for (int trial = 0; trial < 200; trial++) {
            int x1 = 20 + rng.nextInt(60);
            int z1 = 20 + rng.nextInt(60);
            int x2 = 20 + rng.nextInt(60);
            int z2 = 20 + rng.nextInt(60);
            boolean alongX = Math.abs(x2 - x1) >= Math.abs(z2 - z1);
            List<WallLine.Segment> segments = WallLine.of(x1, z1, x2, z2, 4, List.of(), FLAT);
            assertThat(segments).hasSize(WallLine.count(x1, z1, x2, z2, 4));
            TreeSet<Integer> covered = new TreeSet<>();
            int cells = 0;
            for (WallLine.Segment s : segments) {
                assertThat(s.rotation()).isEqualTo(alongX ? 0 : 1);
                assertThat(alongX ? s.z() : s.x()).as("the fixed coordinate").isEqualTo(alongX ? z1 : x1);
                covered.addAll(run(s, alongX));
                cells += 4;
            }
            assertThat(covered).as("no overlap").hasSize(cells);
            assertThat(covered.last() - covered.first() + 1).as("no gap").isEqualTo(cells);
            int from = alongX ? x1 : z1;
            int to = alongX ? x2 : z2;
            assertThat(covered).as("the run lies inside").contains(from, to);
            assertThat(cells - 4)
                    .as("only the last segment reaches past the end")
                    .isLessThan(Math.abs(to - from) + 1);
            assertThat(segments.get(0).index()).isZero();
        }
    }

    @Test
    void theCountIsLongArithmeticSoExtremeCoordinatesNeverWrap() {
        assertThat(WallLine.count(Integer.MIN_VALUE, 0, Integer.MAX_VALUE, 0, 4))
                .isEqualTo(1 << 30);
        assertThat(WallLine.count(0, Integer.MIN_VALUE, 0, Integer.MAX_VALUE, 1))
                .isEqualTo(Integer.MAX_VALUE);
        assertThat(WallLine.count(Integer.MAX_VALUE, 5, Integer.MIN_VALUE, 5, 1))
                .isEqualTo(Integer.MAX_VALUE);
        assertThat(WallLine.count(3, 3, 3, 3, 0)).as("no length, no segments").isZero();
    }

    @Test
    void aSinglePointIsOneSegmentAlongX() {
        List<WallLine.Segment> one = WallLine.of(30, 40, 30, 40, 4, List.of(), FLAT);
        assertThat(one).hasSize(1);
        assertThat(one.get(0).rotation()).isZero();
        assertThat(one.get(0).x()).isEqualTo(30);
    }

    @Test
    void aRunToTheLowerSideStartsAtThePressedColumn() {
        List<WallLine.Segment> back = WallLine.of(50, 40, 39, 40, 4, List.of(), FLAT);
        assertThat(back).extracting(WallLine.Segment::x).containsExactly(47, 43, 39);
        assertThat(back.get(0).x() + 3)
                .as("its first segment ends on the pressed column")
                .isEqualTo(50);
    }

    @Test
    void eachSegmentStandsAtItsHighestFloorSoAStepPutsTheNextAtItsOwnHeight() {
        WallLine.Floor stairs = (x, z) -> x < 44 ? 33 : x < 48 ? 37 : 40.4; // steps of 4 and 3 blocks
        List<WallLine.Segment> line = WallLine.of(40, 10, 51, 10, 4, List.of(), stairs);
        assertThat(line)
                .extracting(WallLine.Segment::baseY)
                .containsExactly(32, 36, 39); // a segment's highest floor: 40.4 rounds to 40
        WallLine.Floor ramp = (x, z) -> 33 + (x - 40) * 0.25; // a gentle slope: the segment's highest floor, rounded
        assertThat(WallLine.of(40, 10, 51, 10, 4, List.of(), ramp))
                .extracting(WallLine.Segment::baseY)
                .containsExactly(33, 34, 35);
    }

    @Test
    void aSegmentWithNoLandUnderItHasNoBase() {
        WallLine.Floor lake = (x, z) -> x >= 44 && x < 48 ? PlacementRules.NO_LAND : 33;
        assertThat(WallLine.of(40, 10, 51, 10, 4, List.of(), lake))
                .extracting(WallLine.Segment::baseY)
                .containsExactly(32, Integer.MIN_VALUE, 32);
    }

    @Test
    void theNamedIndicesAreGates() {
        List<WallLine.Segment> line = WallLine.of(40, 10, 40, 40, 4, List.of(1, 5), FLAT);
        assertThat(line).hasSize(8);
        assertThat(line)
                .filteredOn(WallLine.Segment::gate)
                .extracting(WallLine.Segment::index)
                .containsExactly(1, 5);
        assertThat(line.get(1).rotation()).as("along Z").isEqualTo(1);
    }

    @Test
    void noLengthMakesNoSegments() {
        assertThat(WallLine.of(0, 0, 10, 0, 0, List.of(), FLAT)).isEmpty();
    }

    @Test
    void aSegmentOverASpreadOfThreeStandsAtTheHighestColumnSoNothingIsDug() {
        // the floor climbs three blocks across the segment: the middle is 1 under the top, the old base
        WallLine.Floor spread = (x, z) -> x < 41 ? 33 : x < 42 ? 34 : x < 43 ? 35 : 36;
        List<WallLine.Segment> line = WallLine.of(40, 10, 43, 10, 4, List.of(), spread);
        assertThat(line).extracting(WallLine.Segment::baseY).containsExactly(35); // the top floor 36, less one
        for (int x = 40; x < 44; x++) {
            assertThat(line.getFirst().baseY()).as("column %d", x).isGreaterThanOrEqualTo((int) spread.at(x, 10) - 1);
        }
    }

    /** BLD-14: a wall that sets a tower spacing has towers at both ends and every 12 blocks; a palisade has none. */
    @Test
    void towersStandAtBothEndsAndEveryTwelveBlocks() {
        List<WallLine.Segment> line = WallLine.of(40, 10, 87, 10, 4, List.of(), 12, 1, 2, 4, FLAT); // 12 segments
        assertThat(line).hasSize(12);
        assertThat(line.stream().filter(WallLine.Segment::tower).map(WallLine.Segment::index))
                .containsExactly(0, 3, 6, 9, 11);
        for (WallLine.Segment s : line) {
            assertThat(s.z())
                    .as("a tower's corner is a block back across the run")
                    .isEqualTo(s.tower() ? 9 : 10);
            assertThat(s.x()).isEqualTo(40 + 4 * s.index());
        }
        assertThat(WallLine.of(40, 10, 87, 10, 4, List.of(), FLAT))
                .as("no spacing, no towers: the palisade's line")
                .noneMatch(WallLine.Segment::tower)
                .hasSize(12);
        assertThat(WallLine.of(40, 10, 87, 10, 4, List.of(), 0, 1, 2, 4, FLAT)).noneMatch(WallLine.Segment::tower);
    }

    @Test
    void towersAlongZShiftTheOtherCoordinateAndAGateKeepsItsPlace() {
        List<WallLine.Segment> line = WallLine.of(30, 90, 30, 50, 4, List.of(0, 3), 12, 1, 2, 4, FLAT);
        assertThat(line).hasSize(11);
        assertThat(line.get(0).gate()).isTrue();
        assertThat(line.get(0).tower())
                .as("a gate asked for at a tower's index stays a gate")
                .isFalse();
        assertThat(line.get(3).gate()).isTrue();
        assertThat(line.stream().filter(WallLine.Segment::tower).map(WallLine.Segment::index))
                .as("9 is next to the end tower: skipped")
                .containsExactly(6, 10);
        for (WallLine.Segment s : line) {
            assertThat(s.rotation()).isEqualTo(1);
            assertThat(s.x()).isEqualTo(s.tower() ? 29 : 30);
        }
    }

    @Test
    void aSingleSegmentLineIsOneTower() {
        assertThat(WallLine.of(30, 40, 31, 40, 4, List.of(), 12, 1, 2, 4, FLAT))
                .singleElement()
                .matches(WallLine.Segment::tower);
    }

    private static List<Integer> towers(int blocks) {
        return WallLine.of(40, 10, 40 + blocks - 1, 10, 4, List.of(), 12, 1, 2, 4, FLAT).stream()
                .filter(WallLine.Segment::tower)
                .map(WallLine.Segment::index)
                .toList();
    }

    /** BLD-14: ends always, every 12 blocks between, none beside an end tower. */
    @Test
    void towerPositionsForLinesOfFiveToThirteenBlocksAndLongerOnes() {
        assertThat(towers(1)).as("a run of one segment is one tower").containsExactly(0);
        assertThat(towers(4)).containsExactly(0);
        for (int blocks = 5; blocks <= 8; blocks++) {
            assertThat(towers(blocks)).as("%d blocks: two segments", blocks).containsExactly(0, 1);
        }
        for (int blocks = 9; blocks <= 12; blocks++) {
            assertThat(towers(blocks)).as("%d blocks: three segments", blocks).containsExactly(0, 2);
        }
        assertThat(towers(13)).as("four segments: the interior 12 is the end").containsExactly(0, 3);
        assertThat(towers(25)).containsExactly(0, 3, 6);
        assertThat(towers(41)).as("11 segments: 9 is beside the end tower").containsExactly(0, 3, 6, 10);
        assertThat(towers(53)).as("14 segments: 12 is beside the end tower").containsExactly(0, 3, 6, 9, 13);
        assertThat(towers(65)).as("17 segments").containsExactly(0, 3, 6, 9, 12, 16);
        for (int blocks = 17; blocks <= 120; blocks++) {
            List<Integer> t = towers(blocks);
            for (int k = 2; k < t.size(); k++) {
                assertThat(t.get(k) - t.get(k - 1))
                        .as("%d blocks: no towers side by side", blocks)
                        .isGreaterThan(1);
            }
        }
    }

    /** BLD-14: a piece stands at the highest floor under every column of its own footprint, as the placement reads it. */
    @Test
    void aPiecesBaseIsReadOverEveryRowOfItsFootprint() {
        // ground rises across the run's rows: row 10 is 33, row 11 is 36, row 9 is 38, nothing past them
        WallLine.Floor across = (x, z) -> z == 9 ? 38 : z == 10 ? 33 : z == 11 ? 36 : 33;
        List<WallLine.Segment> line = WallLine.of(40, 10, 51, 10, 4, List.of(), 12, 1, 2, 4, across);
        assertThat(line.get(0).tower()).isTrue();
        assertThat(line.get(0).baseY()).as("the tower's rows 9..12: the 38").isEqualTo(37);
        assertThat(line.get(1).tower()).isFalse();
        assertThat(line.get(1).baseY()).as("the wall's rows 10 and 11: the 36").isEqualTo(35);
        assertThat(WallLine.of(40, 10, 51, 10, 4, List.of(), across).get(1).baseY())
                .as("a single row, the palisade's")
                .isEqualTo(32);
        // along Z the rows are columns of x
        WallLine.Floor sideways = (x, z) -> x == 31 ? 40 : 33;
        List<WallLine.Segment> z = WallLine.of(30, 10, 30, 21, 4, List.of(), 12, 1, 2, 4, sideways);
        assertThat(z.get(0).baseY()).as("a tower along Z covers x 29..32").isEqualTo(39);
        assertThat(z.get(1).baseY()).as("the wall covers x 30..31").isEqualTo(39);
    }
}
