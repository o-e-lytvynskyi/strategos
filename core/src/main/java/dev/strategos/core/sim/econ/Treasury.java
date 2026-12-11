package dev.strategos.core.sim.econ;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Every faction's treasury (ECO-01, 04 §11.1): for each resource, in thousandths, the stock and eleven counters: granted
 * (the starting resources and an administrator's grants), gathered, spent, refunded, looted (what kills paid, CMB-13),
 * sited (what sacred sites paid, MATCH-15), traded (what a trader's trip earned, ECO-13) and bartered in and out (what a
 * market's deals took and gave, ECO-13) and tribute sent and received (what one faction gave another, MATCH-11). Its
 * invariant, checked after every step ({@link #broken}), is granted + gathered + refunded + looted + sited + traded +
 * bartered in + tribute received = stock + spent + bartered out + tribute sent; a stock never goes below
 * 0, since a payment either covers every resource or changes nothing. Carried loads and node remainders join the check
 * with gathering (ECO-05).
 */
@CoreApi
public final class Treasury {
    private final int factions;
    private final int resources;
    private final long[] stock;
    private final long[] granted;
    private final long[] gathered;
    private final long[] spent;
    private final long[] refunded;
    private final long[] looted;
    private final long[] sited;
    private final long[] traded;
    private final long[] barteredIn;
    private final long[] barteredOut;
    private final long[] tributeSent;
    private final long[] tributeReceived;
    private boolean anyLooted; // only then does the looted block hash and save, so older states keep their form
    private boolean anySited; // likewise the sited block, after the looted one (MATCH-15)
    private boolean anyTraded; // likewise the traded block, after the sited one (ECO-13)
    private boolean anyBartered; // likewise the two bartered blocks, after the traded one (ECO-13)
    private boolean anyTribute; // likewise the two tribute blocks, after the bartered ones (MATCH-11)

    public Treasury(int factions, int resources) {
        if (factions < 1 || resources < 0) {
            throw new IllegalArgumentException(
                    "a treasury of " + factions + " factions and " + resources + " resources");
        }
        this.factions = factions;
        this.resources = resources;
        int n = factions * resources;
        this.stock = new long[n];
        this.granted = new long[n];
        this.gathered = new long[n];
        this.spent = new long[n];
        this.refunded = new long[n];
        this.looted = new long[n];
        this.sited = new long[n];
        this.traded = new long[n];
        this.barteredIn = new long[n];
        this.barteredOut = new long[n];
        this.tributeSent = new long[n];
        this.tributeReceived = new long[n];
    }

    public int factions() {
        return factions;
    }

    public int resources() {
        return resources;
    }

    private int at(int faction, int resource) {
        if (faction < 0 || faction >= factions || resource < 0 || resource >= resources) {
            throw new IndexOutOfBoundsException("faction " + faction + ", resource " + resource);
        }
        return faction * resources + resource;
    }

    public long stock(int faction, int resource) {
        return stock[at(faction, resource)];
    }

    public long granted(int faction, int resource) {
        return granted[at(faction, resource)];
    }

    public long gathered(int faction, int resource) {
        return gathered[at(faction, resource)];
    }

    public long spent(int faction, int resource) {
        return spent[at(faction, resource)];
    }

    public long refunded(int faction, int resource) {
        return refunded[at(faction, resource)];
    }

    public long looted(int faction, int resource) {
        return looted[at(faction, resource)];
    }

    public long sited(int faction, int resource) {
        return sited[at(faction, resource)];
    }

    public long traded(int faction, int resource) {
        return traded[at(faction, resource)];
    }

    public long barteredIn(int faction, int resource) {
        return barteredIn[at(faction, resource)];
    }

    public long barteredOut(int faction, int resource) {
        return barteredOut[at(faction, resource)];
    }

    public long tributeSent(int faction, int resource) {
        return tributeSent[at(faction, resource)];
    }

    public long tributeReceived(int faction, int resource) {
        return tributeReceived[at(faction, resource)];
    }

    /** A copy of {@code faction}'s counters. */
    public FactionTreasury view(int faction) {
        List<Long> s = new ArrayList<>(resources);
        List<Long> g = new ArrayList<>(resources);
        List<Long> ga = new ArrayList<>(resources);
        List<Long> sp = new ArrayList<>(resources);
        List<Long> re = new ArrayList<>(resources);
        List<Long> lo = new ArrayList<>(resources);
        List<Long> si = new ArrayList<>(resources);
        List<Long> tr = new ArrayList<>(resources);
        List<Long> bi = new ArrayList<>(resources);
        List<Long> bo = new ArrayList<>(resources);
        List<Long> ts = new ArrayList<>(resources);
        List<Long> tre = new ArrayList<>(resources);
        for (int r = 0; r < resources; r++) {
            int k = at(faction, r);
            s.add(stock[k]);
            g.add(granted[k]);
            ga.add(gathered[k]);
            sp.add(spent[k]);
            re.add(refunded[k]);
            lo.add(looted[k]);
            si.add(sited[k]);
            tr.add(traded[k]);
            bi.add(barteredIn[k]);
            bo.add(barteredOut[k]);
            ts.add(tributeSent[k]);
            tre.add(tributeReceived[k]);
        }
        return new FactionTreasury(s, g, ga, sp, re, lo, si, tr, bi, bo, ts, tre);
    }

    /** What {@code faction} lacks to pay {@code cost} (per resource, in thousandths), or null when it can pay. */
    public long @Nullable [] missing(int faction, long[] cost) {
        long[] lack = null;
        for (int r = 0; r < resources; r++) {
            long need = r < cost.length ? cost[r] : 0;
            long lacking = need - stock[at(faction, r)];
            if (lacking > 0) {
                if (lack == null) {
                    lack = new long[resources];
                }
                lack[r] = lacking;
            }
        }
        return lack;
    }

    /** Pays {@code cost} from {@code faction}'s stock if it covers every resource; false and no change otherwise. */
    public boolean pay(int faction, long[] cost) {
        checkAmounts(cost);
        if (missing(faction, cost) != null) {
            return false;
        }
        for (int r = 0; r < Math.min(resources, cost.length); r++) {
            int k = at(faction, r);
            stock[k] -= cost[r];
            spent[k] += cost[r];
        }
        return true;
    }

    /** Gives back {@code amount}, as a cancelled entry's cost (PROD-01). */
    public void refund(int faction, long[] amount) {
        checkAmounts(amount);
        for (int r = 0; r < Math.min(resources, amount.length); r++) {
            int k = at(faction, r);
            stock[k] += amount[r];
            refunded[k] += amount[r];
        }
    }

    /** A delivered load (ECO-05). */
    public void gather(int faction, int resource, long amount) {
        check(amount);
        int k = at(faction, resource);
        stock[k] += amount;
        gathered[k] += amount;
    }

    /** What a kill paid its killer's faction: a source of its own, beside gathering (CMB-13). */
    public void loot(int faction, int resource, long amount) {
        check(amount);
        int k = at(faction, resource);
        stock[k] += amount;
        looted[k] += amount;
        anyLooted |= amount != 0;
    }

    /** What a sacred site paid its owner (MATCH-15): a source of its own, beside gathering. */
    public void site(int faction, int resource, long amount) {
        check(amount);
        int k = at(faction, resource);
        stock[k] += amount;
        sited[k] += amount;
        anySited |= amount != 0;
    }

    /** What a trader's trip earned its faction (ECO-13, T17): a source of its own, beside gathering. */
    public void trade(int faction, int resource, long amount) {
        check(amount);
        int k = at(faction, resource);
        stock[k] += amount;
        traded[k] += amount;
        anyTraded |= amount != 0;
    }

    /**
     * One barter lot of {@code faction} (ECO-13): {@code sold} of {@code sell} leaves its stock and {@code bought} of
     * {@code buy} joins it, each counted in its own flow; false and no change when the stock of {@code sell} falls short.
     */
    public boolean barter(int faction, int sell, long sold, int buy, long bought) {
        check(sold);
        check(bought);
        int out = at(faction, sell);
        int in = at(faction, buy);
        if (stock[out] < sold) {
            return false;
        }
        stock[out] -= sold;
        barteredOut[out] += sold;
        stock[in] += bought;
        barteredIn[in] += bought;
        anyBartered |= sold != 0 || bought != 0;
        return true;
    }

    /**
     * Tribute of {@code faction} to {@code to} (MATCH-11): {@code amount} of {@code resource} leaves one stock and joins
     * the other, each counted in its own flow; false and no change when the stock falls short or the two are one.
     */
    public boolean tribute(int faction, int to, int resource, long amount) {
        check(amount);
        int out = at(faction, resource);
        int in = at(to, resource);
        if (out == in || stock[out] < amount) {
            return false;
        }
        stock[out] -= amount;
        tributeSent[out] += amount;
        stock[in] += amount;
        tributeReceived[in] += amount;
        anyTribute |= amount != 0;
        return true;
    }

    /** The starting resources, or an administrator's grant. */
    public void grant(int faction, int resource, long amount) {
        check(amount);
        int k = at(faction, resource);
        stock[k] += amount;
        granted[k] += amount;
    }

    /** Whether nothing was ever granted, gathered, spent, refunded, looted, sited, traded, bartered or given as tribute: such a treasury hashes and saves as none. */
    public boolean empty() {
        for (int k = 0; k < stock.length; k++) {
            if (stock[k] != 0
                    || granted[k] != 0
                    || gathered[k] != 0
                    || spent[k] != 0
                    || refunded[k] != 0
                    || looted[k] != 0
                    || sited[k] != 0
                    || traded[k] != 0
                    || barteredIn[k] != 0
                    || barteredOut[k] != 0
                    || tributeSent[k] != 0
                    || tributeReceived[k] != 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * The first broken invariant, or null: granted + gathered + refunded + looted + sited + traded + bartered in + tribute
     * received = stock + spent + bartered out + tribute sent, and no stock below 0. The message names the traded, bartered
     * and tribute terms only when they are not 0.
     */
    public @Nullable String broken() {
        for (int f = 0; f < factions; f++) {
            for (int r = 0; r < resources; r++) {
                int k = at(f, r);
                if (stock[k] < 0) {
                    return "faction " + f + " resource " + r + ": stock " + stock[k] + " below 0";
                }
                if (granted[k]
                                + gathered[k]
                                + refunded[k]
                                + looted[k]
                                + sited[k]
                                + traded[k]
                                + barteredIn[k]
                                + tributeReceived[k]
                        != stock[k] + spent[k] + barteredOut[k] + tributeSent[k]) {
                    return "faction " + f + " resource " + r + ": granted " + granted[k] + " + gathered " + gathered[k]
                            + " + refunded " + refunded[k] + " + looted " + looted[k] + " + sited " + sited[k]
                            + (traded[k] != 0 ? " + traded " + traded[k] : "")
                            + (barteredIn[k] != 0 ? " + bartered in " + barteredIn[k] : "")
                            + (tributeReceived[k] != 0 ? " + tribute received " + tributeReceived[k] : "")
                            + " != stock " + stock[k] + " + spent " + spent[k]
                            + (barteredOut[k] != 0 ? " + bartered out " + barteredOut[k] : "")
                            + (tributeSent[k] != 0 ? " + tribute sent " + tributeSent[k] : "");
                }
            }
        }
        return null;
    }

    /** Mixes every counter into {@code h}, faction by faction and resource by resource. */
    public long mix(long h) {
        long x = h;
        for (int k = 0; k < stock.length; k++) {
            x = Hasher.mix(x, stock[k]);
            x = Hasher.mix(x, granted[k]);
            x = Hasher.mix(x, gathered[k]);
            x = Hasher.mix(x, spent[k]);
            x = Hasher.mix(x, refunded[k]);
        }
        if (anyLooted) { // after the five, and only once a kill paid, so older states keep their hashes
            for (int k = 0; k < stock.length; k++) {
                x = Hasher.mix(x, looted[k]);
            }
        }
        if (anySited) { // after the looted block, and only once a sacred site paid (MATCH-15)
            for (int k = 0; k < stock.length; k++) {
                x = Hasher.mix(x, sited[k]);
            }
        }
        if (anyTraded) { // after the sited block, and only once a trip earned (ECO-13)
            for (int k = 0; k < stock.length; k++) {
                x = Hasher.mix(x, traded[k]);
            }
        }
        if (anyBartered) { // after the traded block, and only once a deal was struck (ECO-13)
            for (int k = 0; k < stock.length; k++) {
                x = Hasher.mix(x, barteredIn[k]);
                x = Hasher.mix(x, barteredOut[k]);
            }
        }
        if (anyTribute) { // after the bartered blocks, and only once tribute was given (MATCH-11)
            for (int k = 0; k < stock.length; k++) {
                x = Hasher.mix(x, tributeSent[k]);
                x = Hasher.mix(x, tributeReceived[k]);
            }
        }
        return x;
    }

    /**
     * The counters of every faction and resource, for a snapshot: stock, granted, gathered, spent, refunded, and, only
     * once a kill has paid, every looted counter after them all (CMB-13), and, only once a sacred site has paid, every
     * sited counter after those (MATCH-15), and, only once a trader's trip has earned, every traded counter after those
     * (ECO-13), and, only once a deal was struck, every bartered-in then every bartered-out counter (ECO-13), and, only once tribute
     * was given, every tribute-sent then every tribute-received counter (MATCH-11). A block present brings the blocks
     * before it, zeros where nothing ever flowed: 5, 6, 7, 8, 10 or 12 counters a cell.
     */
    public long[] save() {
        int blocks = anyTribute ? 12 : anyBartered ? 10 : anyTraded ? 8 : anySited ? 7 : anyLooted ? 6 : 5;
        long[] out = new long[stock.length * blocks];
        for (int k = 0; k < stock.length; k++) {
            out[k * 5] = stock[k];
            out[k * 5 + 1] = granted[k];
            out[k * 5 + 2] = gathered[k];
            out[k * 5 + 3] = spent[k];
            out[k * 5 + 4] = refunded[k];
            if (blocks > 5) {
                out[stock.length * 5 + k] = looted[k];
            }
            if (blocks > 6) {
                out[stock.length * 6 + k] = sited[k];
            }
            if (blocks > 7) {
                out[stock.length * 7 + k] = traded[k];
            }
            if (blocks > 8) {
                out[stock.length * 8 + k] = barteredIn[k];
                out[stock.length * 9 + k] = barteredOut[k];
            }
            if (blocks > 10) {
                out[stock.length * 10 + k] = tributeSent[k];
                out[stock.length * 11 + k] = tributeReceived[k];
            }
        }
        return out;
    }

    /** How many counters a cell has in a save of {@code size} counters over {@code cells} cells, or -1 for no such form. */
    public static int savedBlocks(int size, int cells) {
        if (cells == 0) {
            return size == 0 ? 5 : -1;
        }
        int blocks = size / cells;
        boolean form = blocks == 5 || blocks == 6 || blocks == 7 || blocks == 8 || blocks == 10 || blocks == 12;
        return form && size == blocks * cells ? blocks : -1;
    }

    /**
     * Sets every counter from {@link #save}'s form, with any of its optional blocks; it must have this treasury's size
     * in one of those forms.
     */
    public void restore(long[] saved) {
        int blocks = savedBlocks(saved.length, stock.length);
        if (blocks < 0) {
            throw new IllegalArgumentException(
                    "a saved treasury of " + saved.length + " counters, not " + stock.length * 5);
        }
        anyLooted = false;
        anySited = false;
        anyTraded = false;
        anyBartered = false;
        anyTribute = false;
        for (int k = 0; k < stock.length; k++) {
            stock[k] = saved[k * 5];
            granted[k] = saved[k * 5 + 1];
            gathered[k] = saved[k * 5 + 2];
            spent[k] = saved[k * 5 + 3];
            refunded[k] = saved[k * 5 + 4];
            looted[k] = blocks > 5 ? saved[stock.length * 5 + k] : 0;
            sited[k] = blocks > 6 ? saved[stock.length * 6 + k] : 0;
            traded[k] = blocks > 7 ? saved[stock.length * 7 + k] : 0;
            barteredIn[k] = blocks > 8 ? saved[stock.length * 8 + k] : 0;
            barteredOut[k] = blocks > 8 ? saved[stock.length * 9 + k] : 0;
            tributeSent[k] = blocks > 10 ? saved[stock.length * 10 + k] : 0;
            tributeReceived[k] = blocks > 10 ? saved[stock.length * 11 + k] : 0;
            anyLooted |= looted[k] != 0;
            anySited |= sited[k] != 0;
            anyTraded |= traded[k] != 0;
            anyBartered |= barteredIn[k] != 0 || barteredOut[k] != 0;
            anyTribute |= tributeSent[k] != 0 || tributeReceived[k] != 0;
        }
    }

    private static void check(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("a negative amount " + amount);
        }
    }

    private static void checkAmounts(long[] amounts) {
        for (long a : amounts) {
            check(a);
        }
    }
}
