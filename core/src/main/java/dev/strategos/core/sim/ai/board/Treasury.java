package dev.strategos.core.sim.ai.board;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A computer player's one budget and one priority queue (M11 §2.3, AI-10, ADR-0033). Every spend asks here; the stock is
 * read once at {@link #begin} and the think's grants are a ledger against it, so two managers can never spend the same
 * stock within a think (the view's stock does not fall until the commands apply next tick).
 *
 * <p>This first step keeps M10's rules exactly. What the stock is kept for is the one <em>due</em> item, the highest
 * priority of the standing requests that are still within their patience: a far dropsite, else the build order's due
 * step, else the tree's first technology ({@link #due}); a saved phase is also kept apart ({@link #phase}) and the build
 * order's step apart again ({@link #step}). A manager checks {@link #affords} (the stock less the ledger), then {@link
 * #fits} with the {@link TreasuryMode} of its old rule against the whole price of one of these (read against the
 * think's gross stock, as M10 read the view's), and then {@link #ask}s, which spends the cost from the ledger. Standing
 * requests live in {@link AiState}'s queue keyed by requester, category and item; a request not asked again within
 * {@value #EXPIRY_THINKS} thinks expires, and one past its category's patience ({@link TreasuryTerms}, ticks since it
 * first stood) stops being kept for. The build order's step and research stand until its owner clears them ({@link
 * #cancel}), as M10's due did until the step advanced.
 */
public final class Treasury {
    public static final int DROPSITE = 0;
    public static final int STEP = 1;
    public static final int STEP_HELD = 2;
    public static final int RESEARCH = 3;
    public static final int PHASE = 4;
    public static final int TECH = 5;
    public static final int WORKER = 6;
    public static final int HOUSE = 7;
    public static final int REBUILD = 8;
    public static final int FIELD = 9;
    public static final int CENTRE = 10;
    public static final int HEALER = 11;
    public static final int RAM = 12;
    public static final int SOLDIER = 13;

    /** A marker, not a spend: Headquarters' cooldown after a centre request lapsed (its item is "strategos:cooldown", its cost nothing). */
    public static final int COOLDOWN = 14;

    /** Thinks a standing request survives without being asked again. */
    public static final int EXPIRY_THINKS = 2;

    private final AiState state;
    private final TreasuryTerms terms;
    private final long expiry;
    private final List<long[]> costs = new ArrayList<>(); // parallel to the queue, read again at each begin
    private final List<String> refused = new ArrayList<>(); // this think's spends the ledger alone refused
    private @Nullable TreasuryMarket market;
    private long now;
    private long[] stock = new long[0];
    private long[] spent = new long[0];
    private int grants;
    private int skipped;

    /** A treasury over {@code state}'s queue; a standing request expires after {@value #EXPIRY_THINKS} thinks of {@code period} ticks. */
    public Treasury(AiState state, TreasuryTerms terms, int period) {
        this.state = state;
        this.terms = terms;
        this.expiry = (long) EXPIRY_THINKS * Math.max(1, period);
    }

    /** Starts a think: reads the stock once, clears the ledger and drops the requests not asked for in {@value #EXPIRY_THINKS} thinks. */
    public void begin(TreasuryMarket m) {
        market = m;
        now = m.tick();
        int n = m.resources().size();
        stock = new long[n];
        spent = new long[n];
        for (int r = 0; r < n; r++) {
            stock[r] = m.stock(r);
        }
        grants = 0;
        refused.clear();
        for (int i = state.requests().size() - 1; i >= 0; i--) {
            if (now - state.requests().get(i).lastAsked() >= expiry) {
                state.removeRequest(i);
            }
        }
        costs.clear();
        for (RequestRecord rec : state.requests()) {
            costs.add(m.cost(rec.category(), rec.item()));
        }
    }

    private TreasuryMarket market() {
        TreasuryMarket m = market;
        if (m == null) {
            throw new IllegalStateException("the treasury's think has not begun");
        }
        return m;
    }

    /** A request of {@code category} for {@code item} costing {@code cost} (shared, never modified), at the category's priority. */
    public Request request(int requester, int category, String item, long[] cost) {
        return new Request(requester, category, terms.priority()[category], item, cost);
    }

    /** The patience, in ticks, of {@code category}: how long a standing request of it is kept for. */
    public long patience(int category) {
        return terms.patience()[category];
    }

    /** Whether the stock, less what this think has granted, pays {@code cost}; no count is kept (a picker's probe). */
    public boolean affordable(long[] cost) {
        for (int k = 0; k < stock.length && k < cost.length; k++) {
            if (stock[k] - spent[k] < cost[k]) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether the stock, less what this think has granted, pays {@code r}: a manager's decision to spend. A spend that
     * the think's first stock paid and an earlier grant has used is counted (once a think) in {@link #ledgerRefusals}.
     */
    public boolean affords(Request r) {
        if (affordable(r.cost())) {
            return true;
        }
        boolean gross = true;
        for (int k = 0; gross && k < stock.length && k < r.cost().length; k++) {
            gross = stock[k] >= r.cost()[k];
        }
        if (gross) {
            String key = r.requester() + ":" + r.category() + ":" + r.item();
            if (!refused.contains(key)) {
                refused.add(key);
            }
        }
        return false;
    }

    /**
     * Whether {@code cost} may be spent while {@code held} is kept, under {@code mode}; true for no {@code held}. The
     * rules read the think's gross stock, as M10's read the view's: what this think has granted is {@link #affords}'s.
     */
    public boolean fits(long[] cost, TreasuryMode mode, long @Nullable [] held) {
        if (held == null) {
            return true;
        }
        for (int k = 0; k < stock.length; k++) {
            long have = stock[k];
            long c = k < cost.length ? cost[k] : 0;
            long h = k < held.length ? held[k] : 0;
            boolean ok = switch (mode) {
                case WHOLE -> have >= c + h;
                case LACKING -> have >= c && !(have < h && c > 0);
                case STRICT -> c <= 0 || have - c >= h;
            };
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    /**
     * Spends {@code r}'s cost from this think's ledger; false (nothing spent) when unaffordable. A far dropsite and a
     * technology leave the queue; the build order's step and research stay until their owner clears them.
     */
    public boolean ask(Request r) {
        if (!affordable(r.cost())) {
            return false;
        }
        for (int k = 0; k < spent.length && k < r.cost().length; k++) {
            spent[k] += r.cost()[k];
        }
        if (r.category() == DROPSITE || r.category() == TECH || r.category() == PHASE) {
            int at = find(r.requester(), r.category(), r.item());
            if (at >= 0) {
                state.removeRequest(at);
                costs.remove(at);
            }
        }
        grants++;
        return true;
    }

    /** Keeps {@code r} in the queue, first asked now if it is new. */
    public void stand(Request r) {
        stand(r, now);
    }

    /** As above; a request that is new stands as of {@code since} (the tick its owner first wanted it). */
    public void stand(Request r, long since) {
        if (r.item().length() > RequestRecord.ITEM) {
            skipped++; // ids are capped at content load; never crash a match on one that is not
            return;
        }
        long reserved = 0;
        for (int k = 0; k < stock.length && k < r.cost().length; k++) {
            reserved += Math.min(stock[k], r.cost()[k]);
        }
        int at = find(r.requester(), r.category(), r.item());
        if (at >= 0) {
            RequestRecord old = state.requests().get(at);
            state.setRequest(
                    at,
                    new RequestRecord(
                            r.requester(), r.category(), r.priority(), r.item(), 0, old.since(), reserved, now));
            costs.set(at, r.cost());
            return;
        }
        if (state.requests().size() >= AiState.MAX_REQUESTS) {
            int lowest = 0;
            for (int i = 1; i < state.requests().size(); i++) {
                if (state.requests().get(i).priority()
                        < state.requests().get(lowest).priority()) {
                    lowest = i;
                }
            }
            if (state.requests().get(lowest).priority() >= r.priority()) {
                return;
            }
            state.removeRequest(lowest);
            costs.remove(lowest);
        }
        state.addRequest(
                new RequestRecord(r.requester(), r.category(), r.priority(), r.item(), 0, since, reserved, now));
        costs.add(r.cost());
    }

    /**
     * Counts this think as an ask for every standing request of {@code requester}: its module did not run (the think's
     * work or command cap was spent first), so what it kept for stays kept; only a module that runs and does not ask
     * lets its requests expire.
     */
    public void keepAlive(int requester) {
        for (int i = 0; i < state.requests().size(); i++) {
            RequestRecord rec = state.requests().get(i);
            if (rec.requester() == requester && rec.lastAsked() != now) {
                state.setRequest(
                        i,
                        new RequestRecord(
                                rec.requester(),
                                rec.category(),
                                rec.priority(),
                                rec.item(),
                                rec.base(),
                                rec.since(),
                                rec.reserved(),
                                now));
            }
        }
    }

    /** Withdraws every standing request of {@code requester} in one of {@code categories}. */
    public void cancel(int requester, int... categories) {
        for (int i = state.requests().size() - 1; i >= 0; i--) {
            RequestRecord rec = state.requests().get(i);
            if (rec.requester() == requester && has(categories, rec.category())) {
                state.removeRequest(i);
                costs.remove(i);
            }
        }
    }

    /** Withdraws every standing request of {@code requester} but the one for {@code item}. */
    public void cancelExcept(int requester, String item) {
        for (int i = state.requests().size() - 1; i >= 0; i--) {
            RequestRecord rec = state.requests().get(i);
            if (rec.requester() == requester && !rec.item().equals(item)) {
                state.removeRequest(i);
                costs.remove(i);
            }
        }
    }

    /** Whether a request of one of {@code categories} stands, within its patience or past it. */
    public boolean stands(int... categories) {
        for (RequestRecord rec : state.requests()) {
            if (has(categories, rec.category())) {
                return true;
            }
        }
        return false;
    }

    /** The price of the civic centre being saved for, within its patience; null for none or when the script keeps nothing. */
    public long @Nullable [] centre() {
        return priceOf(CENTRE);
    }

    /** Whether a request of one of {@code categories} stands and is still within its patience. */
    public boolean holds(int... categories) {
        for (RequestRecord rec : state.requests()) {
            if (has(categories, rec.category()) && patient(rec)) {
                return true;
            }
        }
        return false;
    }

    /**
     * What the stock is kept for (M10's one due item): the highest priority of the standing requests within their
     * patience that the stock can be kept for, whole price per resource (shared, never modified); null for none or when
     * the script keeps nothing.
     */
    public long @Nullable [] due() {
        if (!terms.reserve()) {
            return null;
        }
        int best = -1;
        for (int i = 0; i < state.requests().size(); i++) {
            RequestRecord rec = state.requests().get(i);
            if (TreasuryTerms.due(rec.category())
                    && patient(rec)
                    && (best < 0 || rec.priority() > state.requests().get(best).priority())) {
                best = i;
            }
        }
        return best < 0 ? null : costs.get(best);
    }

    /**
     * Whether {@code category}'s priority is above that of the item the stock is kept for ({@link #due}): a personality
     * that prizes soldiers (AI-14) trains them past the reserve; false with nothing due and while a phase is due
     * (every seat reaches its phases). The caller bounds how many soldiers it trains this way. M10's priorities leave every
     * category below its due items that can be asked of the stock, so the neutral script is never outranked.
     */
    public boolean outranksDue(int category) {
        if (!terms.reserve()) {
            return false;
        }
        int best = -1;
        for (int i = 0; i < state.requests().size(); i++) {
            RequestRecord rec = state.requests().get(i);
            if (TreasuryTerms.due(rec.category()) && patient(rec)) {
                if (rec.category() == PHASE) {
                    return false; // a phase due is always saved for, whoever prizes what
                }
                best = Math.max(best, rec.priority());
            }
        }
        return best >= 0 && terms.priority()[category] > best;
    }

    /** The build order's due step's price (a step, a held step or a research step within its patience); null for none. */
    public long @Nullable [] step() {
        return priceOf(STEP, STEP_HELD, RESEARCH);
    }

    /** The saved phase's price; null for none or when the script keeps nothing. */
    public long @Nullable [] phase() {
        return priceOf(PHASE);
    }

    private long @Nullable [] priceOf(int... categories) {
        if (!terms.reserve()) {
            return null;
        }
        for (int i = 0; i < state.requests().size(); i++) {
            RequestRecord rec = state.requests().get(i);
            if (has(categories, rec.category()) && patient(rec)) {
                return costs.get(i);
            }
        }
        return null;
    }

    /** Whether the stock of {@code resource} is short of what the due item or the saved phase costs. */
    public boolean lacksDue(String resource) {
        int r = market().resources().indexOf(resource);
        long[] due = due();
        long[] phase = phase();
        return r >= 0 && ((due != null && stock[r] < due[r]) || (phase != null && stock[r] < phase[r]));
    }

    /** Whether the stock of {@code resource} is short of what the saved phase costs. */
    public boolean phaseLacks(String resource) {
        int r = market().resources().indexOf(resource);
        long[] phase = phase();
        return r >= 0 && phase != null && stock[r] < phase[r];
    }

    /** The queue, oldest first. */
    public List<RequestRecord> standing() {
        return Collections.unmodifiableList(state.requests());
    }

    /** What the grants of this think add up to, per resource. */
    public long[] granted() {
        return spent.clone();
    }

    /** The stock this think began with, per resource. */
    public long[] stockAtBegin() {
        return stock.clone();
    }

    /** The tick this think began at. */
    public long thinkTick() {
        return now;
    }

    /**
     * How many distinct spends this think the ledger alone refused: {@link #affords} said no where the think's first stock
     * said yes, because an earlier grant had used it (a spend is one requester, category and item, counted once).
     */
    public int ledgerRefusals() {
        return refused.size();
    }

    /** How many requests were not kept for an id too long for the saved record (none for ids loaded by content). */
    public int skipped() {
        return skipped;
    }

    /** Whether {@code rec}, standing, is still within its patience and costs no more than the stock, in every resource. */
    public boolean affordableStanding(RequestRecord rec) {
        int i = state.requests().indexOf(rec);
        if (i < 0 || !patient(rec)) {
            return false;
        }
        for (int r = 0; r < stock.length; r++) {
            if (costs.get(i)[r] > stock[r]) {
                return false;
            }
        }
        return true;
    }

    /** How many requests this think has granted. */
    public int grants() {
        return grants;
    }

    private static boolean has(int[] categories, int category) {
        for (int c : categories) {
            if (c == category) {
                return true;
            }
        }
        return false;
    }

    private boolean patient(RequestRecord rec) {
        return now - rec.since() <= terms.patience()[rec.category()];
    }

    private int find(int requester, int category, String item) {
        for (int i = 0; i < state.requests().size(); i++) {
            RequestRecord rec = state.requests().get(i);
            if (rec.requester() == requester
                    && rec.category() == category
                    && rec.item().equals(item)) {
                return i;
            }
        }
        return -1;
    }
}
