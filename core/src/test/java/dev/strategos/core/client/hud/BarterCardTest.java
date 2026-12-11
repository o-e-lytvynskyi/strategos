package dev.strategos.core.client.hud;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.MarketRules;
import dev.strategos.core.protocol.Barter;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.shared.FactionSlot;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * ECO-13 in the client model (M14 T16): an own finished market's card shows a sell row and a buy row with the prices
 * the server sent, a click on a sell cell picks the resource and a click on a buy cell sends one lot of it, Shift five.
 */
class BarterCardTest {
    private static final int MARKET = CommandCardTest.index("strategos:building/market");
    private static final List<String> RESOURCES = CommandCardTest.RESOURCES;

    private static BuildingState.Entry market(int state, boolean own) {
        return new BuildingState.Entry(
                (1 << 20) + 1,
                MARKET,
                own ? 0 : 1,
                4,
                4,
                0,
                1,
                state,
                1000,
                255,
                own,
                List.of(),
                false,
                0,
                0,
                0,
                -1,
                0);
    }

    private static FactionState faction(long food, List<Integer> prices) {
        return new FactionState(
                CommandCardTest.MATCH,
                0,
                10,
                List.of(food, 500_000L, 0L, 0L),
                List.of(0L, 0L, 0L, 0L),
                List.of(0L, 0L, 0L, 0L),
                3,
                20,
                1,
                List.of(0, 0, 0, 0),
                List.of(),
                0,
                prices);
    }

    private static CommandCard card(BuildingState.Entry market, FactionState faction, int sell) {
        CommandCard base =
                CommandCard.of(new CommandCard.Input(CommandCardTest.T, RESOURCES, faction, List.of(), false), market);
        return BarterCard.with(base, CommandCardTest.T, market, faction, RESOURCES, sell);
    }

    private static List<CommandCard.Button> of(CommandCard card, CommandCard.Kind kind) {
        return card.buttons().stream().filter(b -> b.kind() == kind).toList();
    }

    @Test
    void anOwnFinishedMarketShowsASellRowAndABuyRowBesideItsOwnButtons() {
        CommandCard card = card(market(CommandCard.COMPLETE, true), faction(500_000, List.of()), 0);
        assertThat(of(card, CommandCard.Kind.BARTER_SELL))
                .extracting(CommandCard.Button::slot)
                .containsExactly(5, 6, 7, 8);
        assertThat(of(card, CommandCard.Kind.BARTER_BUY))
                .extracting(CommandCard.Button::slot)
                .containsExactly(10, 11, 12, 13);
        assertThat(of(card, CommandCard.Kind.BARTER_SELL))
                .extracting(CommandCard.Button::template)
                .containsExactly(0, 1, 2, 3);
        assertThat(of(card, CommandCard.Kind.BARTER_SELL))
                .extracting(CommandCard.Button::on)
                .as("the first resource is picked until another is")
                .containsExactly(true, false, false, false);
        assertThat(card.buttons())
                .extracting(CommandCard.Button::slot)
                .as("no two buttons share a cell")
                .doesNotHaveDuplicates();
        assertThat(of(card, CommandCard.Kind.DEMOLISH))
                .as("demolish keeps its corner")
                .hasSize(1);
        assertThat(of(card, CommandCard.Kind.BARTER_BUY).get(0).affordable())
                .as("selling food for food is no deal")
                .isFalse();
        assertThat(of(card, CommandCard.Kind.BARTER_BUY).get(0).reason()).isEqualTo("The resource you sell");
        assertThat(of(card, CommandCard.Kind.BARTER_BUY).get(1).affordable()).isTrue();
        assertThat(of(card, CommandCard.Kind.BARTER_BUY).get(1).cost())
                .as("the lot it is bought with: a hundred of the resource picked")
                .containsExactly(100_000L, 0L, 0L, 0L);
        assertThat(BarterCard.sellOf(of(card, CommandCard.Kind.BARTER_BUY).get(1)))
                .isZero();
    }

    @Test
    void nothingIsOfferedForAnotherFactionsMarketAnUnfinishedOneOrABuildingThatIsNoMarket() {
        FactionState f = faction(500_000, List.of());
        assertThat(card(market(CommandCard.COMPLETE, false), f, 0).buttons())
                .extracting(CommandCard.Button::kind)
                .doesNotContain(CommandCard.Kind.BARTER_SELL, CommandCard.Kind.BARTER_BUY);
        assertThat(card(market(1, true), f, 0).buttons())
                .extracting(CommandCard.Button::kind)
                .doesNotContain(CommandCard.Kind.BARTER_SELL, CommandCard.Kind.BARTER_BUY);
        assertThat(BarterCard.offered(CommandCardTest.T, CommandCardTest.centre(List.of(), 0)))
                .as("a civic centre")
                .isFalse();
        assertThat(BarterCard.offered(CommandCardTest.T, null)).isFalse();
        assertThat(BarterCard.offered(CommandCardTest.T, market(CommandCard.COMPLETE, true)))
                .isTrue();
    }

    @Test
    void thePricesTheServerSentAreQuotedAndABaseIsAssumedBeforeAnyCame() {
        BarterCard.Quote base = BarterCard.quote(faction(0, List.of()), 0, 100);
        assertThat(base.price()).isEqualTo(1_000);
        assertThat(base.sells()).as("a hundred sells for ninety at the base").isEqualTo(90);
        assertThat(base.costs()).as("and a hundred costs a hundred and eleven").isEqualTo(111);
        FactionState priced = faction(0, List.of(980, 1_020, 1_000, 1_000));
        assertThat(BarterCard.quote(priced, 0, 100).price()).isEqualTo(980);
        assertThat(BarterCard.quote(priced, 0, 100).sells()).isEqualTo(88);
        assertThat(BarterCard.quote(priced, 1, 100).sells()).isEqualTo(91);
        assertThat(BarterCard.quote(priced, 1, 100).costs()).isEqualTo(113);

        CommandCard card =
                card(market(CommandCard.COMPLETE, true), faction(500_000, List.of(980, 1_020, 1_000, 1_000)), 0);
        CommandCard.Button food = of(card, CommandCard.Kind.BARTER_SELL).get(0);
        assertThat(BarterCard.describe(food, RESOURCES, faction(0, List.of(980, 1_020, 1_000, 1_000)), 100))
                .contains("Sell food", "picked", "100 sell for 88", "price 98 %");
        CommandCard.Button wood = of(card, CommandCard.Kind.BARTER_BUY).get(1);
        long lot = MarketRules.payout(980, 1_020, 100) / 1_000;
        assertThat(lot).isEqualTo(86);
        assertThat(BarterCard.describe(wood, RESOURCES, faction(0, List.of(980, 1_020, 1_000, 1_000)), 100))
                .contains("Buy wood", "100 cost 113", "one lot of food buys 86", "Shift: up to 5 lots", "now 1");
    }

    @Test
    void aShortStockDisablesTheBuyRowWithItsReason() {
        CommandCard card = card(market(CommandCard.COMPLETE, true), faction(99_000, List.of()), 0);
        assertThat(of(card, CommandCard.Kind.BARTER_BUY).get(1).affordable()).isFalse();
        assertThat(of(card, CommandCard.Kind.BARTER_BUY).get(1).reason()).isEqualTo("Needs 100 food");
        CommandCard wood = card(market(CommandCard.COMPLETE, true), faction(99_000, List.of()), 1);
        assertThat(of(wood, CommandCard.Kind.BARTER_BUY).get(0).affordable())
                .as("500 wood covers a lot")
                .isTrue();
    }

    @Test
    void aClickOnASellCellPicksTheResourceAndAClickOnABuyCellSendsOneLotOfItShiftFive() {
        CardController controller = new CardController();
        BuildingState.Entry market = market(CommandCard.COMPLETE, true);
        controller.selected(List.of(), market.handle());
        List<Command> sent = new ArrayList<>();
        FactionState f = faction(500_000, List.of());
        controller.barterState(f);

        CommandCard card = card(market, f, controller.barterSell());
        CardController.Click pick = controller.click(
                of(card, CommandCard.Kind.BARTER_SELL).get(1), List.of(), market, CommandCardTest.T, sent::add);
        assertThat(pick.effect()).isEqualTo(CardController.Effect.PAGE);
        assertThat(sent).as("a pick sends nothing").isEmpty();
        assertThat(controller.barterSell()).isEqualTo(1);

        card = card(market, f, controller.barterSell());
        assertThat(of(card, CommandCard.Kind.BARTER_SELL))
                .extracting(CommandCard.Button::on)
                .containsExactly(false, true, false, false);
        CardController.Click buy = controller.click(
                of(card, CommandCard.Kind.BARTER_BUY).get(3), List.of(), market, CommandCardTest.T, sent::add);
        assertThat(buy.effect()).isEqualTo(CardController.Effect.SENT);
        assertThat(sent).containsExactly(new Barter(new FactionSlot(0), 1, 3, 1));
        sent.clear();
        controller.click(
                of(card, CommandCard.Kind.BARTER_BUY).get(2), List.of(), market, CommandCardTest.T, sent::add, true);
        assertThat(sent).as("Shift: five lots").containsExactly(new Barter(new FactionSlot(0), 1, 2, 5));
        sent.clear();

        CardController.Click same = controller.click(
                of(card, CommandCard.Kind.BARTER_BUY).get(1), List.of(), market, CommandCardTest.T, sent::add);
        assertThat(same.effect()).as("buying what is sold").isEqualTo(CardController.Effect.NONE);
        assertThat(sent).isEmpty();

        controller.selected(List.of(), null);
        assertThat(controller.barterSell()).as("a new selection starts over").isZero();
    }

    @Test
    void shiftSellsFiveLotsOrAsManyAsTheStockCoversAndAtLeastOne() {
        assertThat(BarterCard.shiftLots(faction(500_000, List.of()), 0)).isEqualTo(5);
        assertThat(BarterCard.shiftLots(faction(499_000, List.of()), 0)).isEqualTo(4);
        assertThat(BarterCard.shiftLots(faction(100_000, List.of()), 0)).isEqualTo(1);
        assertThat(BarterCard.shiftLots(faction(99_000, List.of()), 0))
                .as("never fewer than one")
                .isEqualTo(1);
        assertThat(BarterCard.shiftLots(null, 0)).isEqualTo(1);

        CardController controller = new CardController();
        BuildingState.Entry market = market(CommandCard.COMPLETE, true);
        controller.selected(List.of(), market.handle());
        FactionState f = faction(250_000, List.of());
        controller.barterState(f);
        List<Command> sent = new ArrayList<>();
        CommandCard card = card(market, f, 0);
        controller.click(
                of(card, CommandCard.Kind.BARTER_BUY).get(1), List.of(), market, CommandCardTest.T, sent::add, true);
        assertThat(sent).as("250 in stock: two lots on Shift").containsExactly(new Barter(new FactionSlot(0), 0, 1, 2));
    }
}
