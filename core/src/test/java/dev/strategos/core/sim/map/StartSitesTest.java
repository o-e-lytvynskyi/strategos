package dev.strategos.core.sim.map;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.StartSlot;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.IntBinaryOperator;
import org.junit.jupiter.api.Test;

/** AI-16 (M13 T15): where the computer players start when the map names no starts. */
class StartSitesTest {
    static final int SIZE = 512;

    /** A square ground: {@code floors} gives each column's floor, {@code inside} whether it is in the space. */
    record Land(int size, IntBinaryOperator floors, BiPredicate<Integer, Integer> in) implements StartSites.Ground {
        Land(int size, IntBinaryOperator floors) {
            this(size, floors, (x, z) -> true);
        }

        @Override
        public int sizeX() {
            return size;
        }

        @Override
        public int sizeZ() {
            return size;
        }

        @Override
        public boolean inside(int x, int z) {
            return in.test(x, z);
        }

        @Override
        public int floor(int x, int z) {
            return floors.applyAsInt(x, z);
        }
    }

    /** {@code n} trees in a clump round (x, z), a few blocks apart. */
    static List<StartSites.Resource> grove(int x, int z, int n) {
        List<StartSites.Resource> out = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            out.add(new StartSites.Resource("wood", x + (k % 5) * 4 - 8, z + (k / 5) * 4 - 8));
        }
        return out;
    }

    static double distance(StartSlot a, StartSlot b) {
        return Math.hypot(a.x() - b.x(), a.z() - b.z());
    }

    @Test
    void flatBareGroundTiesBreakByIdNorthWestFirst() {
        List<StartSlot> starts = StartSites.pick(new Land(SIZE, (x, z) -> 64), List.of(), List.of(), 1, 90f);
        assertThat(starts).hasSize(1);
        assertThat(starts.getFirst().x()).isEqualTo(StartSites.WINDOW / 2);
        assertThat(starts.getFirst().z()).isEqualTo(StartSites.WINDOW / 2);
        assertThat(starts.getFirst().y()).isEqualTo(64);
        assertThat(starts.getFirst().yaw()).isEqualTo(90f);
    }

    @Test
    void theSameInputGivesTheSameStartsAndTheyKeepTheirDistance() {
        Land land = new Land(SIZE, (x, z) -> 64 + (x / 64) % 2);
        List<StartSites.Resource> nodes = new ArrayList<>(grove(100, 300, 20));
        nodes.addAll(grove(400, 100, 20));
        nodes.addAll(grove(400, 420, 20));
        List<StartSlot> human = List.of(new StartSlot(260, 64, 260, 0f));
        List<StartSlot> a = StartSites.pick(land, nodes, human, 4, 90f);
        List<StartSlot> b = StartSites.pick(land, nodes, human, 4, 90f);
        assertThat(a).isEqualTo(b).hasSize(4).startsWith(human.getFirst());
        for (int i = 0; i < a.size(); i++) {
            for (int j = i + 1; j < a.size(); j++) {
                assertThat(distance(a.get(i), a.get(j)))
                        .as("starts %d and %d", i, j)
                        .isGreaterThanOrEqualTo(StartSites.MIN_DISTANCE);
            }
        }
    }

    @Test
    void aStartHasWoodInReachWhereTheGroundHasAnyAndTheNearestFlatBareSpotLoses() {
        // flat everywhere, trees only in the far south-east: the first lattice window has none, the pick goes there
        List<StartSites.Resource> nodes = grove(440, 440, 25);
        List<StartSlot> starts = StartSites.pick(new Land(SIZE, (x, z) -> 64), nodes, List.of(), 1, 0f);
        long near = nodes.stream()
                .filter(r -> Math.hypot(
                                r.x() - starts.getFirst().x(),
                                r.z() - starts.getFirst().z())
                        <= StartSites.WOOD_REACH)
                .count();
        assertThat(near).isGreaterThanOrEqualTo(StartSites.WOOD_NODES);
    }

    @Test
    void stoneInReachBreaksATieOfFlatness() {
        List<StartSites.Resource> nodes = new ArrayList<>(grove(200, 200, 20));
        nodes.addAll(grove(400, 400, 20));
        nodes.add(new StartSites.Resource("stone", 420, 420));
        StartSlot start = StartSites.pick(new Land(SIZE, (x, z) -> 64), nodes, List.of(), 1, 0f)
                .getFirst();
        assertThat(Math.hypot(start.x() - 420, start.z() - 420)).isLessThanOrEqualTo(StartSites.STONE_REACH);
    }

    @Test
    void theFlatterWindowWinsAndWaterOrADropUnderTheKitLoses() {
        // rolling ground, a block per 4 columns up and down, but flat from x 400 on, joined to it; a pond at the
        // north-west
        Land land = new Land(SIZE, (x, z) -> x >= 400 ? 64 : 64 + Math.abs(x / 4 % 40 - 20));
        StartSlot start = StartSites.pick(land, List.of(), List.of(), 1, 0f).getFirst();
        assertThat(start.x()).isGreaterThanOrEqualTo(400 + StartSites.WINDOW / 2 - 8);
        Land pond = new Land(SIZE, (x, z) -> x < 200 && z < 200 ? StartSites.NO_FLOOR : 64);
        StartSlot dry = StartSites.pick(pond, List.of(), List.of(), 1, 0f).getFirst();
        assertThat(dry.x() >= 200 + StartSites.WINDOW / 2 || dry.z() >= 200 + StartSites.WINDOW / 2)
                .as("not in the pond")
                .isTrue();
    }

    @Test
    void windowsStayInsideTheMaskAndReachFromTheFixedStart() {
        // a mask of two squares apart: the human's, and one it cannot walk to (a ravine of no floor between)
        Land land = new Land(
                SIZE,
                (x, z) -> x >= 200 && x < 300 ? StartSites.NO_FLOOR : 64,
                (x, z) -> (x < 120 && z < 120) || x >= 380);
        List<StartSlot> human = List.of(new StartSlot(60, 64, 60, 0f));
        List<StartSlot> starts = StartSites.pick(land, List.of(), human, 2, 0f);
        assertThat(starts)
                .as("the far side is not reachable from the human's start")
                .isEqualTo(human);
        List<StartSlot> alone = StartSites.pick(land, List.of(), List.of(), 2, 0f);
        // no fixed start: the region of the best window (the first by id, all alike), and no second place in it
        assertThat(alone).hasSize(1);
        assertThat(alone.getFirst().x()).isLessThan(120);
    }

    @Test
    void noRoomMeansFewerStartsNotAFailure() {
        List<StartSlot> starts = StartSites.pick(new Land(120, (x, z) -> 64), List.of(), List.of(), 3, 0f);
        assertThat(starts).hasSize(1);
    }

    @Test
    void aStartIsQualifiedOnlyWithWoodAndStoneInReachAndTheFixedOnesAlwaysAre() {
        Land land = new Land(SIZE, (x, z) -> 64);
        StartSites.Resource rock = new StartSites.Resource("stone", 260, 260);
        List<StartSites.Resource> both = new ArrayList<>(grove(250, 250, 20));
        both.add(rock);
        List<StartSlot> human = List.of(new StartSlot(40, 64, 40, 0f));

        StartSites.Picked full = StartSites.pickQualified(land, both, human, 2, 90f);
        assertThat(full.starts()).hasSize(2);
        assertThat(full.qualified()).containsExactly(true, true);

        StartSites.Picked noStone = StartSites.pickQualified(land, grove(250, 250, 20), human, 2, 90f);
        assertThat(noStone.qualified()).containsExactly(true, false);

        StartSites.Picked fewTrees = StartSites.pickQualified(land, List.of(rock), human, 2, 90f);
        assertThat(fewTrees.qualified()).containsExactly(true, false);

        StartSites.Picked bare = StartSites.pickQualified(land, List.of(), List.of(), 1, 90f);
        assertThat(bare.qualified()).containsExactly(false);
        assertThat(StartSites.pick(land, both, human, 2, 90f)).isEqualTo(full.starts());
    }

    @Test
    void aWindowBelowTheLandShareIsNotQualifiedEvenWithWoodAndStone() {
        // a pit in every ninth column: 89 % land, under the 90 % wanted, so only the fallback pass finds a window
        Land land = new Land(SIZE, (x, z) -> x % 3 == 0 && z % 3 == 0 ? StartSites.NO_FLOOR : 64);
        List<StartSites.Resource> nodes = new ArrayList<>(grove(250, 250, 20));
        nodes.add(new StartSites.Resource("stone", 260, 260));
        StartSites.Picked picked = StartSites.pickQualified(land, nodes, List.of(), 1, 90f);
        assertThat(picked.starts()).hasSize(1);
        assertThat(picked.qualified()).containsExactly(false);
    }

    @Test
    void aWoodedWindowBeatsAClearerBareOne() {
        // the clearing north-west is bare and flat; the wood and the rock are south-east on ground with a few pits
        Land land =
                new Land(SIZE, (x, z) -> x > 300 && z > 300 && x % 7 == 0 && z % 11 == 0 ? StartSites.NO_FLOOR : 64);
        List<StartSites.Resource> nodes = new ArrayList<>(grove(400, 400, 20));
        nodes.add(new StartSites.Resource("stone", 410, 410));
        StartSites.Picked picked = StartSites.pickQualified(land, nodes, List.of(), 1, 0f);
        assertThat(picked.qualified()).containsExactly(true);
        assertThat(Math.hypot(
                        picked.starts().getFirst().x() - 400,
                        picked.starts().getFirst().z() - 400))
                .isLessThanOrEqualTo(StartSites.WOOD_REACH);
    }

    /** Every fourth column has no floor; {@code land} says whether such a column is land (a tree) or water. */
    static StartSites.Ground gapped(boolean land) {
        return new StartSites.Ground() {
            @Override
            public int sizeX() {
                return SIZE;
            }

            @Override
            public int sizeZ() {
                return SIZE;
            }

            @Override
            public boolean inside(int x, int z) {
                return true;
            }

            @Override
            public int floor(int x, int z) {
                return x % 4 == 2 ? StartSites.NO_FLOOR : 64;
            }

            @Override
            public boolean land(int x, int z) {
                return land || x % 4 != 2;
            }
        };
    }

    @Test
    void aColumnUnderATreeIsLandForTheShareButWaterIsNot() {
        List<StartSites.Resource> nodes = new ArrayList<>(grove(250, 250, 20));
        nodes.add(new StartSites.Resource("stone", 260, 260));
        // a quarter of the columns have no floor: trees, and the window still has the wanted 90 % of land
        assertThat(StartSites.pickQualified(gapped(true), nodes, List.of(), 1, 0f)
                        .qualified())
                .containsExactly(true);
        assertThat(StartSites.qualifyingWindows(gapped(true), nodes)).isPositive();
        // the same gaps as ponds: 75 % land, short of 90
        assertThat(StartSites.pickQualified(gapped(false), nodes, List.of(), 1, 0f)
                        .qualified())
                .containsExactly(false);
        assertThat(StartSites.qualifyingWindows(gapped(false), nodes)).isZero();
        assertThat(StartSites.landColumn(0, 0)).as("no surface: a trunk").isTrue();
        assertThat(StartSites.landColumn(2, 0)).as("two surfaces: a canopy").isTrue();
    }
}
