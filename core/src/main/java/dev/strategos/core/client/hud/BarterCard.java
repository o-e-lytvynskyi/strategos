package dev.strategos.core.client.hud;

import dev.strategos.core.content.MarketRules;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.FactionState;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The barter section of an own finished market's command card (ECO-13, M14 T16): two rows of resource buttons under
 * the building's own. The upper row picks the resource to sell, one cell for each of the first {@value #SELL_CELLS}
 * resources of the match; each cell of the lower row buys one of the first {@value #BUY_CELLS} with one lot of the
 * resource picked: a click sends a {@code Barter} of one lot, Shift of up to {@value #SHIFT_LOTS} (the card's batch
 * convention), as many as the stock covers. A cell the card already uses is left to it. The section reads the prices the server sent in the
 * faction's state ({@link FactionState#prices}: the base while none came), and the market's fee from its template,
 * through {@link MarketRules}, the one formula of the simulation's rule.
 */
public final class BarterCard {
    private BarterCard() {}

    /** The first cell of the sell row: the card's second row. */
    public static final int SELL_ROW = CommandCard.COLUMNS;

    /** The first cell of the buy row: the card's third row, its last cell left to demolish. */
    public static final int BUY_ROW = 2 * CommandCard.COLUMNS;

    public static final int SELL_CELLS = CommandCard.COLUMNS;
    public static final int BUY_CELLS = CommandCard.COLUMNS - 1;

    /** The lots a Shift-click sells. */
    public static final int SHIFT_LOTS = 5;

    /** One resource's quote at the market, in whole units of a resource at its base price. */
    public record Quote(int resource, int price, long sells, long costs) {}

    /** Whether {@code building} is an own finished market. */
    public static boolean offered(TemplateSet templates, BuildingState.@Nullable Entry building) {
        return building != null
                && building.own()
                && building.state() == CommandCard.COMPLETE
                && MarketRules.isMarket(templates, building.template());
    }

    /** The faction's price of {@code resource}, in thousandths: the base while the server sent none. */
    static int price(@Nullable FactionState faction, int resource) {
        return faction == null || resource >= faction.prices().size()
                ? MarketRules.BASE
                : faction.prices().get(resource);
    }

    /** The quote of {@code resource} at the faction's price and the house's {@code fee} thousandths. */
    public static Quote quote(@Nullable FactionState faction, int resource, int fee) {
        int p = price(faction, resource);
        return new Quote(resource, p, MarketRules.sellValue(p, fee), MarketRules.buyCost(p, fee));
    }

    /**
     * The lots a Shift-click sells of resource {@code sell}: {@value #SHIFT_LOTS}, or as many whole lots as the stock
     * covers when fewer, and at least one.
     */
    public static int shiftLots(@Nullable FactionState faction, int sell) {
        long have = faction == null || sell < 0 || sell >= faction.stock().size()
                ? 0
                : faction.stock().get(sell);
        return (int) Math.max(1, Math.min(SHIFT_LOTS, have / MarketRules.LOT));
    }

    /**
     * {@code card} with the barter buttons of own market {@code market} added, when it is one; {@code sell} is the
     * resource picked to sell. A button whose cell the card already uses is left out.
     */
    public static CommandCard with(
            CommandCard card,
            TemplateSet templates,
            BuildingState.@Nullable Entry market,
            @Nullable FactionState faction,
            List<String> resources,
            int sell) {
        if (!offered(templates, market) || resources.size() < 2) {
            return card;
        }
        int picked = Math.max(0, Math.min(sell, resources.size() - 1));
        List<CommandCard.Button> out = new ArrayList<>(card.buttons());
        for (int r = 0; r < Math.min(SELL_CELLS, resources.size()); r++) {
            add(
                    out,
                    new CommandCard.Button(
                            CommandCard.Kind.BARTER_SELL, SELL_ROW + r, r, List.of(), true, r == picked));
        }
        long have = faction == null || picked >= faction.stock().size()
                ? 0
                : faction.stock().get(picked);
        List<Long> lot = new ArrayList<>(resources.size());
        for (int r = 0; r < resources.size(); r++) {
            lot.add(r == picked ? MarketRules.LOT : 0L);
        }
        for (int r = 0; r < Math.min(BUY_CELLS, resources.size()); r++) {
            String why = r == picked
                    ? "The resource you sell"
                    : have < MarketRules.LOT ? "Needs 100 " + resources.get(picked) : null;
            add(out, new CommandCard.Button(CommandCard.Kind.BARTER_BUY, BUY_ROW + r, r, lot, why == null, false, why));
        }
        return new CommandCard(card.page(), out);
    }

    private static void add(List<CommandCard.Button> out, CommandCard.Button button) {
        for (CommandCard.Button b : out) {
            if (b.slot() == button.slot()) {
                return;
            }
        }
        out.add(button);
    }

    /** The resource a buy button sells: the one its cost names, or -1. */
    public static int sellOf(CommandCard.Button buy) {
        for (int r = 0; r < buy.cost().size(); r++) {
            if (buy.cost().get(r) > 0) {
                return r;
            }
        }
        return -1;
    }

    /**
     * The tooltip of a barter button: a sell button says what a hundred of its resource sells for at the price now;
     * a buy button what one lot of the resource picked would pay in it, at the prices as they stand.
     */
    public static String describe(
            CommandCard.Button button, List<String> resources, @Nullable FactionState faction, int fee) {
        int r = button.template();
        String name = r >= 0 && r < resources.size() ? resources.get(r) : "?";
        Quote quote = quote(faction, r, fee);
        int price = quote.price();
        if (button.kind() == CommandCard.Kind.BARTER_SELL) {
            return "Sell " + name + (button.on() ? " (picked)" : "") + ": 100 sell for " + quote.sells() + ", price "
                    + price / 10 + " %";
        }
        int sell = sellOf(button);
        String sold = sell >= 0 && sell < resources.size() ? resources.get(sell) : "?";
        String text = "Buy " + name + ": 100 cost " + quote.costs() + ", price " + price / 10 + " %";
        if (sell >= 0 && sell != r) {
            long pays = MarketRules.payout(price(faction, sell), price, fee) / 1_000;
            text += "; one lot of " + sold + " buys " + pays + " (Shift: up to " + SHIFT_LOTS
                    + " lots, as many as your stock covers, now " + shiftLots(faction, sell) + ")";
        }
        return text;
    }

    /** The item a resource's button is drawn with, or null for a resource without one (the card draws its letter). */
    public static @Nullable String icon(String resource) {
        return switch (resource) {
            case "food" -> "minecraft:bread";
            case "wood" -> "minecraft:oak_log";
            case "stone" -> "minecraft:cobblestone";
            case "iron" -> "minecraft:iron_ingot";
            default -> null;
        };
    }
}
