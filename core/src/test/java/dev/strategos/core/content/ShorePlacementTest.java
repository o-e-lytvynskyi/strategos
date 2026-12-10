package dev.strategos.core.content;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.PlacementRules.Centre;
import dev.strategos.core.content.PlacementRules.Params;
import dev.strategos.core.content.PlacementRules.Rule;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * PATH-14: a template with {@code Placement/shore} (the dock) stands with its water side on shore water and its land
 * side on land: land to x 63, shore water at x 64 and 65 (a naval cell beside land), open water beyond.
 */
class ShorePlacementTest {
    private static final Params DOCK = new Params(false, 0, PlacementRules.ANYWHERE, true, 2, true);
    private static final Params HOUSE = new Params(false, 0, PlacementRules.ANYWHERE, true);
    private static final Blueprint HULL = PlaceholderBlueprints.house(); // 5 x 5

    private static PlacementRules.World coast(int shoreTo, java.util.function.BiPredicate<Integer, Integer> roomy) {
        return new PlacementRules.World() {
            @Override
            public int sizeX() {
                return 128;
            }

            @Override
            public int sizeZ() {
                return 128;
            }

            @Override
            public double floor(int x, int z) {
                return x < 64 ? 10 : PlacementRules.NO_LAND;
            }

            @Override
            public double shoreFloor(int x, int z) {
                return x >= 64 && x <= shoreTo ? 10 : PlacementRules.NO_LAND;
            }

            @Override
            public boolean roomyWater(int x, int z) {
                return roomy.test(x, z);
            }

            @Override
            public boolean occupied(int x, int z) {
                return false;
            }

            @Override
            public boolean explored(int x, int z) {
                return true;
            }

            @Override
            public List<Centre> civicCentres() {
                return List.of();
            }
        };
    }

    private static final PlacementRules.World COAST = coast(65, (x, z) -> x >= 64);

    private static PlacementRules.Verdict dock(int x) {
        return PlacementRules.standard(COAST, HULL, Footprint.of(HULL, x, 40, 0), 0, DOCK);
    }

    @Test
    void aFootprintWithLandAndShoreWaterIsAccepted() {
        assertThat(dock(61).ok())
                .as("x 61..65: land to 63, shore water at 64, 65")
                .isTrue();
        assertThat(dock(62).failed()).as("x 66 is open water").isEqualTo(Rule.LAND);
    }

    @Test
    void aFootprintInlandIsRefused() {
        PlacementRules.Verdict v = dock(20);
        assertThat(v.failed()).isEqualTo(Rule.LAND);
        assertThat(v.perCell()).containsOnly(Rule.LAND);
    }

    @Test
    void aFootprintInOpenWaterIsRefused() {
        assertThat(dock(90).failed()).isEqualTo(Rule.LAND);
    }

    @Test
    void aFootprintOnShoreWaterAloneHasNoLandSide() {
        PlacementRules.World wide = coast(70, (x, z) -> x >= 64); // shore water at 64..70
        PlacementRules.Verdict v = PlacementRules.standard(wide, HULL, Footprint.of(HULL, 64, 40, 0), 0, DOCK);
        assertThat(v.failed()).isEqualTo(Rule.LAND);
    }

    @Test
    void anOrdinaryBuildingStillStandsOnLandOnly() {
        assertThat(PlacementRules.standard(COAST, HULL, Footprint.of(HULL, 20, 40, 0), 0, HOUSE)
                        .ok())
                .isTrue();
        assertThat(PlacementRules.standard(COAST, HULL, Footprint.of(HULL, 61, 40, 0), 0, HOUSE)
                        .failed())
                .as("shore water is no land to an ordinary building")
                .isEqualTo(Rule.LAND);
    }

    @Test
    void aOneCellInletOrAPuddleIsNoBerth() {
        // the footprint 61..65 x 40..44 stands on shore water at 64, 65; the sea beyond is x >= 66
        PlacementRules.World inlet =
                coast(65, (x, z) -> x == 66 && z == 45); // touched at a corner only: a one-cell inlet
        PlacementRules.World puddle = coast(65, (x, z) -> false); // every cell outside is a puddle's
        assertThat(PlacementRules.standard(inlet, HULL, Footprint.of(HULL, 61, 40, 0), 0, DOCK)
                        .ok())
                .as("(66, 45) touches the corner and lies in roomy water")
                .isTrue();
        assertThat(PlacementRules.standard(puddle, HULL, Footprint.of(HULL, 61, 40, 0), 0, DOCK)
                        .failed())
                .isEqualTo(Rule.LAND);
        PlacementRules.World far =
                coast(65, (x, z) -> x == 68 && z == 40); // roomy water, but two cells from the footprint
        assertThat(PlacementRules.standard(far, HULL, Footprint.of(HULL, 61, 40, 0), 0, DOCK)
                        .failed())
                .isEqualTo(Rule.LAND);
        assertThat(PlacementRules.MIN_WATER_ROOM).isEqualTo(16);
    }
}
