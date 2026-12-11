package dev.strategos.core.content;

import dev.strategos.core.shared.CoreApi;
import org.jspecify.annotations.Nullable;

/**
 * What a market's data says (ECO-13, M14 T16): the {@code Market} component of the first template of the set that has
 * one, in thousandths (a price of 1,000 is the base), and the one formula of a barter lot, shared by the simulation's
 * rule and the client's quotes.
 *
 * <p>{@code fee} is the share of a lot's payout the house keeps, {@code step} what a lot moves the two prices it
 * touches, {@code recover} how far a price moves toward the base each {@code recoverTicks}, and {@code priceMin} and
 * {@code priceMax} the bounds a price stays within. {@code tradeGain} and {@code alliedBonus} are T17's traders'.
 */
@CoreApi
public record MarketRules(
        int template,
        int fee,
        int step,
        int recover,
        int recoverTicks,
        int priceMin,
        int priceMax,
        int tradeGain,
        int alliedBonus) {
    /** A price at rest, in thousandths. */
    public static final int BASE = 1_000;

    /** The most any price, step or recovery of the data may be, so no sum of them overflows. */
    private static final int BOUND = 1_000_000;

    /** What one lot sells: a hundred units, in the treasury's thousandths. */
    public static final long LOT = 100_000L;

    /** The paths of the component's values. */
    public static final String FEE = "Market/barterFee";

    public static final String STEP = "Market/barterStep";
    public static final String RECOVER = "Market/barterRecover";
    public static final String RECOVER_TICKS = "Market/barterRecoverTicks";
    public static final String PRICE_MIN = "Market/priceMin";
    public static final String PRICE_MAX = "Market/priceMax";
    public static final String TRADE_GAIN = "Market/tradeGain";
    public static final String ALLIED_BONUS = "Market/alliedBonus";

    /**
     * The rules of the first template (lowest net index) of {@code templates} with a market's step above 0, or null
     * when the set has none. Whatever the data says, the fee is kept to 0..999 thousandths, {@code priceMin} to 1..{@value #BASE}
     * and {@code priceMax} at or above the base (so above {@code priceMin}): a payout is never negative and a division
     * never by 0. A market with no recovery period gets 200 ticks; bounds it omits are a quarter and four times the base.
     */
    public static @Nullable MarketRules of(TemplateSet templates) {
        ValuePath step = templates.valuePaths().byPath(STEP);
        if (step == null) {
            return null;
        }
        for (UnitTemplate t : templates.all()) {
            int k = t.netIndex();
            if (templates.value(k, step.id()) > 0) {
                int min = Math.min(MarketRules.BASE, Math.max(1, whole(templates, k, PRICE_MIN, 250)));
                int max = Math.min(BOUND, Math.max(BASE, whole(templates, k, PRICE_MAX, 4_000)));
                return new MarketRules(
                        k,
                        Math.min(999, whole(templates, k, FEE, 100)),
                        Math.min(BOUND, whole(templates, k, STEP, 0)),
                        Math.min(BOUND, whole(templates, k, RECOVER, 10)),
                        Math.max(1, whole(templates, k, RECOVER_TICKS, 200)),
                        min,
                        max,
                        whole(templates, k, TRADE_GAIN, 0),
                        whole(templates, k, ALLIED_BONUS, 0));
            }
        }
        return null;
    }

    /** Whether template {@code netIndex} is a market: a {@code Market/barterStep} above 0. */
    public static boolean isMarket(TemplateSet templates, int netIndex) {
        ValuePath step = templates.valuePaths().byPath(STEP);
        return step != null && templates.has(netIndex) && templates.value(netIndex, step.id()) > 0;
    }

    private static int whole(TemplateSet templates, int netIndex, String path, int otherwise) {
        ValuePath p = templates.valuePaths().byPath(path);
        double v = p == null ? Double.NaN : templates.value(netIndex, p.id());
        return Double.isFinite(v) && v >= 0 ? (int) Math.min(BOUND * 1_000L, Math.round(v)) : otherwise;
    }

    /** What a lot of 100 of a resource priced {@code price} sells for, in whole base-priced units, the {@code fee} taken. */
    public static long sellValue(int price, int fee) {
        return 100L * price * (1_000 - fee) / 1_000_000;
    }

    /** What 100 of a resource priced {@code price} costs, in whole base-priced units, the {@code fee} paid. */
    public static long buyCost(int price, int fee) {
        return 100L * price / (1_000 - fee);
    }

    /**
     * What a lot of {@link #LOT} of a resource priced {@code sellPrice} pays in a resource priced {@code buyPrice}:
     * {@code floor(LOT · sellPrice / buyPrice)}, less {@code fee} thousandths of it, rounded down, in thousandths of the
     * bought resource.
     */
    public static long payout(int sellPrice, int buyPrice, int fee) {
        long gross = LOT * sellPrice / buyPrice;
        return gross - gross * fee / 1_000;
    }
}
