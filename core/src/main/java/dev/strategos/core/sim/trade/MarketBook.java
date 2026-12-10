package dev.strategos.core.sim.trade;

import dev.strategos.core.content.MarketRules;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.econ.FactionTreasury;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Each faction's barter prices (ECO-13, M14 §2.10, spec §1.6 row 12): per faction and per resource, in thousandths of
 * a base price of {@link MarketRules#BASE}. A faction's prices are its own, as in 0 A.D.: nobody else's deals move
 * them.
 *
 * <p>A lot of a hundred sold lowers the sold resource's price by the market's {@code step} and the same lot bought
 * raises the bought resource's by it. The step is <em>added</em>, not multiplied, so prices stay integers; both are
 * kept within {@code priceMin} and {@code priceMax}, so they stay positive. Selling and buying the same amount
 * restores the prices exactly, and the order of deals never changes where they end, only while no deal hits a bound:
 * a deal that is clamped at a bound loses the part of its step beyond it, so then the way back is shorter. Every {@code recoverTicks} each price
 * moves toward the base by {@code recover}, and by no more than its distance from it, so it reaches the base exactly
 * and never overshoots ({@link #recover}); that runs only while some price is off the base.
 *
 * <p>Saved and hashed only once a deal was struck, so a match that never bartered saves and hashes as it did before
 * ECO-13: {@link Saved#EMPTY} is "no deal yet". After the first deal every price of every faction is saved, a price
 * back at the base included, so a restored book is the saved one and a hash does not depend on when the last price
 * healed.
 */
public final class MarketBook {
    /** The most a restored price may be: far above any data's {@code priceMax}, so a corrupt save is caught. */
    private static final int HARD_MAX = 1_000_000;

    /** The saved prices, faction by faction and resource by resource; empty while no deal was struck. */
    @CoreApi
    public record Saved(List<Integer> prices) {
        public static final Saved EMPTY = new Saved(List.of());

        public Saved {
            prices = List.copyOf(prices);
        }
    }

    private final int factions;
    private final int resources;
    private final int[] prices;
    private boolean dealt;
    private int off; // how many prices differ from the base
    private @Nullable TemplateSet rulesFor;
    private @Nullable MarketRules rules;

    public MarketBook(int factions, int resources) {
        this.factions = factions;
        this.resources = resources;
        this.prices = new int[factions * resources];
        java.util.Arrays.fill(prices, MarketRules.BASE);
    }

    /** Whether no deal was ever struck: such a book saves and hashes as none. */
    public boolean empty() {
        return !dealt;
    }

    /** Whether some price is off the base, so recovery has work. */
    public boolean active() {
        return off > 0;
    }

    /** Faction {@code faction}'s price of {@code resource}, in thousandths. */
    public int price(int faction, int resource) {
        return prices[at(faction, resource)];
    }

    /** {@code faction}'s prices, one per resource, or none while no deal was struck (every price is then the base). */
    public List<Integer> prices(int faction) {
        if (!dealt) {
            return List.of();
        }
        List<Integer> out = new ArrayList<>(resources);
        for (int r = 0; r < resources; r++) {
            out.add(prices[at(faction, r)]);
        }
        return out;
    }

    /** {@code treasury}, a view of {@code faction}'s, with its barter prices (none before its first deal). */
    public FactionTreasury priced(FactionTreasury treasury, int faction) {
        return treasury.withPrices(prices(faction));
    }

    /** The market rules of {@code templates}, found once per template set; null when it has no market. */
    public @Nullable MarketRules rules(TemplateSet templates) {
        if (rulesFor != templates) {
            rules = MarketRules.of(templates);
            rulesFor = templates;
        }
        return rules;
    }

    /**
     * What one lot of {@code sell} pays in {@code buy} for {@code faction} at its current prices, in thousandths of
     * {@code buy}, the house's {@code fee} taken.
     */
    public long payout(int faction, int sell, int buy, int fee) {
        return MarketRules.payout(prices[at(faction, sell)], prices[at(faction, buy)], fee);
    }

    /** One lot struck: {@code sell}'s price falls by {@code step}, {@code buy}'s rises by it, within the bounds. */
    public void moved(int faction, int sell, int buy, MarketRules rules) {
        set(at(faction, sell), Math.max(rules.priceMin(), prices[at(faction, sell)] - rules.step()));
        set(at(faction, buy), Math.min(rules.priceMax(), prices[at(faction, buy)] + rules.step()));
        dealt = true;
    }

    /** Every price moves {@code by} toward the base, and no further than it. Allocation-free. */
    public void recover(int by) {
        for (int k = 0; k < prices.length; k++) {
            int p = prices[k];
            if (p < MarketRules.BASE) {
                set(k, Math.min(MarketRules.BASE, p + by));
            } else if (p > MarketRules.BASE) {
                set(k, Math.max(MarketRules.BASE, p - by));
            }
        }
    }

    /** Folds the prices into {@code h}; {@code h} untouched while {@link #empty()}. */
    public long mix(long h) {
        if (!dealt) {
            return h;
        }
        long x = Hasher.mix(h, 0x4D4B5442L);
        for (int price : prices) {
            x = Hasher.mix(x, price);
        }
        return x;
    }

    /** Snapshot form: {@link Saved#EMPTY} while no deal was struck. */
    public Saved save() {
        if (!dealt) {
            return Saved.EMPTY;
        }
        List<Integer> out = new ArrayList<>(prices.length);
        for (int price : prices) {
            out.add(price);
        }
        return new Saved(out);
    }

    /**
     * Restores the prices, strictly: none (no deal yet), or exactly one per faction and resource, each above 0 and
     * within {@value #HARD_MAX}.
     */
    public void restore(Saved saved) {
        java.util.Arrays.fill(prices, MarketRules.BASE);
        dealt = false;
        off = 0;
        if (saved.prices().isEmpty()) {
            return;
        }
        if (saved.prices().size() != prices.length) {
            throw new IllegalArgumentException("a saved market book of "
                    + saved.prices().size() + " prices for " + factions + " factions and " + resources + " resources");
        }
        for (int k = 0; k < prices.length; k++) {
            int p = saved.prices().get(k);
            if (p < 1 || p > HARD_MAX) {
                throw new IllegalArgumentException("a saved market price of " + p);
            }
            set(k, p);
        }
        dealt = true;
    }

    private void set(int k, int price) {
        if (prices[k] != MarketRules.BASE) {
            off--;
        }
        prices[k] = price;
        if (price != MarketRules.BASE) {
            off++;
        }
    }

    private int at(int faction, int resource) {
        if (faction < 0 || faction >= factions || resource < 0 || resource >= resources) {
            throw new IndexOutOfBoundsException("faction " + faction + ", resource " + resource);
        }
        return faction * resources + resource;
    }
}
