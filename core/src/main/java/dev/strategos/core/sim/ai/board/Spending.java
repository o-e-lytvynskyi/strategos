package dev.strategos.core.sim.ai.board;

import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.board.BuildOrder.Due;
import java.util.List;

/**
 * Whether a spend may go ahead while the stock is kept for what is due (AI-02, AI-09 T25b): the rules the economy, the
 * production, the building and the research share, read through the {@link Blackboard}.
 */
public final class Spending {
    private Spending() {}

    /** As {@link #spendable(long[], long[], long[])} for {@code a} against what {@code due} keeps. */
    public static boolean spendable(AiView view, TemplateId a, Due due) {
        return spendable(view, r -> view.cost(a, r), due);
    }

    /** As above for any price ({@code cost}, per resource, thousandths). */
    public static boolean spendable(AiView view, java.util.function.ToLongFunction<String> cost, Due due) {
        return spendable(view, cost, due, false);
    }

    /** As {@link #spendable(AiView, TemplateId, Due)} for the saved phase's price: kept whole when {@code strict}. */
    public static boolean spendable(AiView view, TemplateId a, Due due, boolean strict) {
        return spendable(view, r -> view.cost(a, r), due, strict);
    }

    /** As above for any price. {@code strict}: see {@link #keeps(long[], long[], long[])}; else the lacking rule. */
    public static boolean spendable(
            AiView view, java.util.function.ToLongFunction<String> cost, Due due, boolean strict) {
        List<String> resources = view.resources();
        long[] stock = new long[resources.size()];
        long[] price = new long[stock.length];
        long[] held = new long[stock.length];
        for (int r = 0; r < stock.length; r++) {
            stock[r] = view.stock(resources.get(r));
            price[r] = cost.applyAsLong(resources.get(r));
            held[r] = due.cost(view, resources.get(r));
        }
        return strict ? keeps(stock, price, held) : spendable(stock, price, held);
    }

    /**
     * The stricter rule above the army's floor: a spend may not take any resource of the reserve's price below its amount
     * ({@code stock - cost >= held} for each resource the spend costs); resources outside the price are free.
     */
    public static boolean keeps(long[] stock, long[] cost, long[] held) {
        for (int r = 0; r < stock.length; r++) {
            if (cost[r] > 0 && stock[r] - cost[r] < held[r]) {
                return false;
            }
        }
        return true;
    }

    /**
     * AI-09 (T25b), the depth path's late game: whether {@code cost} may be spent from {@code stock} while a reserve keeps
     * {@code held}. The stock must pay the price; a resource the reserve still lacks (the stock is under {@code held}) is
     * not spent at all, and one it does not lack is free.
     */
    public static boolean spendable(long[] stock, long[] cost, long[] held) {
        for (int r = 0; r < stock.length; r++) {
            if (stock[r] < cost[r] || (stock[r] < held[r] && cost[r] > 0)) {
                return false;
            }
        }
        return true;
    }
}
