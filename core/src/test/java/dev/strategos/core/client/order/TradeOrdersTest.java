package dev.strategos.core.client.order;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.client.hud.CommandCard;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.Trade;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.UnitSummary;
import dev.strategos.core.shared.TemplateId;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/**
 * ECO-13 in L1 (M14 T17, the HUD): a right click on a finished market of one's own or an ally's with traders selected
 * is a trade of those traders to it; on anything else, or with no trader in the selection, it is an ordinary click.
 */
class TradeOrdersTest {
    private static final TemplateSet T = TemplateSet.builtin();
    private static final int MARKET = index("strategos:building/market");
    private static final int HOUSE = index("strategos:building/house");
    private static final int TRADER = index("strategos:unit/trader");
    private static final int WORKER = index("strategos:unit/worker");

    private static int index(String id) {
        return Objects.requireNonNull(T.byId(new TemplateId(id))).netIndex();
    }

    private static int handle(int index) {
        return (1 << 20) | index;
    }

    private static BuildingState.Entry building(int handle, int template, boolean own, int state) {
        return new BuildingState.Entry(
                handle, template, own ? 0 : 1, 40, 40, 0, 1, state, 1000, 255, own, List.of(), false, 0, 0, 0, -1, 0);
    }

    private static UnitSummary.Entry unit(int index, int template) {
        return new UnitSummary.Entry(index, 0, template, 0, 16 * 8, 16 * 8);
    }

    private static final List<UnitSummary.Entry> UNITS = List.of(unit(1, TRADER), unit(2, WORKER), unit(3, TRADER));

    private static UnitSummary.Entry unitOf(int index) {
        return UNITS.stream().filter(u -> u.index() == index).findFirst().orElse(null);
    }

    @Test
    void aRightClickOnAFriendlyFinishedMarketSendsTheSelectedTradersAndOnlyThem() {
        BuildingState.Entry market = building(0x100009, MARKET, true, CommandCard.COMPLETE);
        List<Integer> selected = List.of(handle(1), handle(2), handle(3));

        Trade trade = TradeOrders.at(T, selected, TradeOrdersTest::unitOf, market, true, false);
        assertThat(trade).isEqualTo(Trade.replace(UnitSet.of(handle(1), handle(3)), 0x100009));
        assertThat(TradeOrders.at(
                        T,
                        selected,
                        TradeOrdersTest::unitOf,
                        building(0x10000a, MARKET, false, CommandCard.COMPLETE),
                        true,
                        false))
                .as("an allied market is as good as one's own")
                .isNotNull();
    }

    @Test
    void anythingElseIsAnOrdinaryClick() {
        List<Integer> traders = List.of(handle(1));
        assertThat(TradeOrders.at(
                        T,
                        traders,
                        TradeOrdersTest::unitOf,
                        building(0x100009, MARKET, false, CommandCard.COMPLETE),
                        false,
                        false))
                .as("an enemy's market is not traded with")
                .isNull();
        assertThat(TradeOrders.at(
                        T, traders, TradeOrdersTest::unitOf, building(0x100009, MARKET, true, 1), true, false))
                .as("an unfinished market")
                .isNull();
        assertThat(TradeOrders.at(
                        T,
                        traders,
                        TradeOrdersTest::unitOf,
                        building(0x100009, HOUSE, true, CommandCard.COMPLETE),
                        true,
                        false))
                .as("a building that is no market")
                .isNull();
        assertThat(TradeOrders.at(
                        T,
                        List.of(handle(2)),
                        TradeOrdersTest::unitOf,
                        building(0x100009, MARKET, true, CommandCard.COMPLETE),
                        true,
                        false))
                .as("no trader selected")
                .isNull();
        assertThat(TradeOrders.at(
                        T,
                        List.of(handle(9)),
                        TradeOrdersTest::unitOf,
                        building(0x100009, MARKET, true, CommandCard.COMPLETE),
                        true,
                        false))
                .as("a unit the summary lacks")
                .isNull();
        assertThat(TradeOrders.at(
                        T,
                        List.of(),
                        TradeOrdersTest::unitOf,
                        building(0x100009, MARKET, true, CommandCard.COMPLETE),
                        true,
                        false))
                .isNull();
    }

    @Test
    void aMixedSelectionSendsTheTradersToTradeAndLeavesTheOthersTheirOrdinaryClick() {
        BuildingState.Entry market = building(0x100009, MARKET, true, CommandCard.COMPLETE);
        List<Integer> selected = List.of(handle(1), handle(2), handle(3), handle(4));
        List<UnitSummary.Entry> mixed = List.of(unit(1, TRADER), unit(2, WORKER), unit(3, TRADER), unit(4, WORKER));

        Trade trade = TradeOrders.at(
                T,
                selected,
                i -> mixed.stream().filter(u -> u.index() == i).findFirst().orElse(null),
                market,
                true,
                false);
        assertThat(trade).isEqualTo(Trade.replace(UnitSet.of(handle(1), handle(3)), 0x100009));
        assertThat(TradeOrders.others(selected, Objects.requireNonNull(trade)))
                .as("the workers keep the click's ordinary order (repair, garrison, a move)")
                .containsExactly(handle(2), handle(4));
        assertThat(TradeOrders.others(List.of(handle(1), handle(3)), trade))
                .as("a selection of traders only has nothing left over")
                .isEmpty();
    }

    @Test
    void shiftQueuesTheTradeBehindTheTradersOrders() {
        Trade queued = TradeOrders.at(
                T,
                List.of(handle(1)),
                TradeOrdersTest::unitOf,
                building(0x100009, MARKET, true, CommandCard.COMPLETE),
                true,
                true);
        assertThat(queued)
                .isEqualTo(new Trade(UnitSet.of(handle(1)), 0x100009, dev.strategos.core.protocol.QueueMode.QUEUE));
    }
}
