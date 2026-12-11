package dev.strategos.core.client.order;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Load;
import dev.strategos.core.protocol.UnitDetail;
import dev.strategos.core.protocol.Unload;
import dev.strategos.core.shared.TemplateId;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/** UNIT-08 (M14 T23): which selected units a right click on a transport or on land sends, and what the rest keep. */
class CarrierOrdersTest {
    private static final TemplateSet SET = TemplateSet.builtin();
    private static final int INFANTRY =
            Objects.requireNonNull(SET.byId(TemplateSet.INFANTRY)).netIndex();
    private static final int TRANSPORT = Objects.requireNonNull(SET.byId(new TemplateId("strategos:unit/transport")))
            .netIndex();
    private static final int WARSHIP = Objects.requireNonNull(SET.byId(new TemplateId("strategos:unit/warship")))
            .netIndex();
    private static final int CATAPULT = Objects.requireNonNull(SET.byId(new TemplateId("strategos:unit/catapult")))
            .netIndex();
    private static final List<String> ORGANIC = List.of("Organic");
    private static final int BARRACKS = Objects.requireNonNull(SET.byId(new TemplateId("strategos:building/dock")))
            .netIndex();

    /** Handles 1..3 infantry, 10 a transport, 11 a warship. */
    private static int templateOf(int handle) {
        return switch (handle) {
            case 10 -> TRANSPORT;
            case 11 -> WARSHIP;
            case 20, 21 -> CATAPULT;
            case 99 -> -1;
            default -> INFANTRY;
        };
    }

    @Test
    void classifiesTemplatesByTheirClasses() {
        assertThat(CarrierOrders.isTransport(SET, TRANSPORT)).isTrue();
        assertThat(CarrierOrders.isTransport(SET, WARSHIP)).isFalse();
        assertThat(CarrierOrders.isTransport(SET, -1)).isFalse();
        assertThat(CarrierOrders.isLandUnit(SET, INFANTRY)).isTrue();
        assertThat(CarrierOrders.isLandUnit(SET, TRANSPORT)).as("a ship").isFalse();
        assertThat(CarrierOrders.isLandUnit(SET, BARRACKS)).as("a building").isFalse();
        assertThat(CarrierOrders.isLandUnit(SET, -1)).isFalse();
        assertThat(CarrierOrders.capacity(SET, TRANSPORT)).isEqualTo(10);
        assertThat(CarrierOrders.capacity(SET, INFANTRY)).isZero();
        assertThat(CarrierOrders.cargoLine(3, 10)).isEqualTo("3 / 10 aboard");
    }

    @Test
    void theClickOnATransportBoardsTheLandUnitsAndLeavesShipsTheOrdinaryOrder() {
        List<Integer> selected = List.of(1, 2, 11, 3, 10);
        Load load = CarrierOrders.load(SET, ORGANIC, selected, CarrierOrdersTest::templateOf, 10);
        assertThat(load).isNotNull();
        assertThat(load.transport()).isEqualTo(10);
        assertThat(load.units().toArray()).containsExactly(1, 2, 3);
        assertThat(CarrierOrders.othersThan(selected, load))
                .as("the warship keeps the click's move; the hull is not sent to itself")
                .containsExactly(11);
    }

    @Test
    void noLandUnitSelectedMakesTheClickAnOrdinaryOne() {
        assertThat(CarrierOrders.load(SET, ORGANIC, List.of(11, 10), CarrierOrdersTest::templateOf, 10))
                .isNull();
        assertThat(CarrierOrders.load(SET, ORGANIC, List.of(99), CarrierOrdersTest::templateOf, 10))
                .isNull();
        assertThat(CarrierOrders.load(SET, ORGANIC, List.of(), CarrierOrdersTest::templateOf, 10))
                .isNull();
    }

    @Test
    void theClickOnLandUnloadsEveryHullWithCargoAndEveryoneElseMoves() {
        List<CarrierOrders.Hull> hulls =
                List.of(new CarrierOrders.Hull(10, 5, 6, 4), new CarrierOrders.Hull(12, 8, 9, 0));
        List<Unload> sent = CarrierOrders.unload(hulls, 40, 41);
        assertThat(sent).containsExactly(new Unload(10, 40, 41));
        assertThat(CarrierOrders.othersThan(List.of(1, 10, 12), sent))
                .as("an empty hull and a soldier take the move")
                .containsExactly(1, 12);
        assertThat(CarrierOrders.unload(List.of(), 1, 1)).isEmpty();
    }

    @Test
    void theCardButtonUnloadsAtTheLandNearestEachHullAndSkipsOneWithNone() {
        List<CarrierOrders.Hull> hulls = List.of(
                new CarrierOrders.Hull(10, 5, 6, 4),
                new CarrierOrders.Hull(12, 50, 60, 2),
                new CarrierOrders.Hull(13, 7, 7, 0));
        List<Unload> sent = CarrierOrders.unloadHere(hulls, (x, z) -> x < 20 ? new int[] {x + 1, z + 2} : null);
        assertThat(sent)
                .as("the first has land beside it, the second none near, the third nobody aboard")
                .containsExactly(new Unload(10, 6, 8));
    }

    @Test
    void aMixedArmyBoardsOnlyWhatTheHullAdmitsAndTheCatapultsTakeThePlainMove() {
        List<Integer> selected = List.of(1, 20, 2, 21, 10);
        Load load = CarrierOrders.load(SET, ORGANIC, selected, CarrierOrdersTest::templateOf, 10);
        assertThat(load).isNotNull();
        assertThat(load.units().toArray()).as("the infantry only").containsExactly(1, 2);
        assertThat(CarrierOrders.othersThan(selected, load)).containsExactly(20, 21);
        assertThat(CarrierOrders.load(SET, ORGANIC, List.of(20, 21), CarrierOrdersTest::templateOf, 10))
                .as("only siege selected: the click is an ordinary move")
                .isNull();
        assertThat(CarrierOrders.boards(SET, List.of("Infantry"), INFANTRY)).isTrue();
        assertThat(CarrierOrders.boards(SET, List.of("Worker"), INFANTRY))
                .as("a class it does not admit")
                .isFalse();
        assertThat(CarrierOrders.boards(SET, ORGANIC, CATAPULT)).isFalse();
    }

    @Test
    void aHullWhoseCargoIsNotKnownYetIsSentAndOnlyAKnownEmptyOneIsLeftOut() {
        List<CarrierOrders.Hull> hulls = List.of(
                new CarrierOrders.Hull(10, 5, 6, UnitDetail.NO_CARGO),
                new CarrierOrders.Hull(12, 8, 9, 0),
                new CarrierOrders.Hull(13, 8, 9, 3));
        assertThat(CarrierOrders.unload(hulls, 40, 41))
                .as("no detail yet: the server decides; known empty: a plain move")
                .containsExactly(new Unload(10, 40, 41), new Unload(13, 40, 41));
        assertThat(CarrierOrders.unloadHere(hulls, (x, z) -> new int[] {x, z}))
                .as("the card button exists only for known cargo")
                .extracting(Unload::transport)
                .containsExactly(13);
    }

    @Test
    void theNearestLandSearchWalksRingsAndGivesUpAtItsReach() {
        assertThat(CarrierOrders.nearestLand((x, z) -> x == 10 && z == 5, 7, 5, 24))
                .containsExactly(10, 5);
        assertThat(CarrierOrders.nearestLand((x, z) -> x >= 10, 7, 5, 24))
                .as("the first of the ring's ties, in its fixed order")
                .containsExactly(10, 2);
        assertThat(CarrierOrders.nearestLand((x, z) -> x == 7 && z == 5, 7, 5, 24))
                .as("the cell itself")
                .containsExactly(7, 5);
        assertThat(CarrierOrders.nearestLand((x, z) -> x >= 40, 7, 5, 24))
                .as("out of reach")
                .isNull();
        assertThat(CarrierOrders.nearestLand((x, z) -> false, 0, 0, 3)).isNull();
    }
}
