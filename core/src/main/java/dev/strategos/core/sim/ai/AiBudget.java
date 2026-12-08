package dev.strategos.core.sim.ai;

/**
 * A think's work cap in evaluation units (AI-01, 04 §14): each unit, building or node the view lists, and each command
 * sent, spends from it; once spent, the think stops where it is. Never time, so a think is deterministic.
 *
 * <p>A unit is a list read, about 100 ns on the M4 Pro (M11 T3 measured 118-132 ns a unit in the economy and defence
 * managers, whose units include some arithmetic; a bare read ran 80-130 ns). Work that costs more is charged in units
 * at its measured ratio to a read, so the cap bounds time and not only counts (M11 T7). Method: a scratch build of
 * {@link SiteJob} timed each step with {@code System.nanoTime} inside seeded Normal mirrors on the first skirmish map
 * (seeds 1-3, 45 minutes, fog, game minute 5 onward so the JIT is warm), and a micro-run on the live view of a
 * minute-15 match (5,000 probes, 60 walks, 200 listings, 5,000 screenings a round, six rounds) for the listing and
 * screening. M4 Pro, nothing else running.
 */
public final class AiBudget {
    /**
     * A placement probe ({@link AiView#placementRefusal}): in a match 2.2-3.3 µs for the refusals that make up
     * nearly all of them (TERRITORY 2.6, LAND 3.3, EXPLORED 2.2; 120,000 probes), 18 µs for FREE and 32 µs for the
     * accepted one; 1.3 µs in a warm loop. Charged 30 (it was 1). A far grove's remote search ran 9-11 µs a probe,
     * three times its price: its cost is bounded by {@link AiJob#STEP_ALLOWANCE} and the cap, not by this price.
     */
    public static final int PROBE = 30;

    /**
     * A floor walk of the 113 x 113 region round the centre (the reachability a site must keep, {@link
     * SiteFinder.Reach}): 97-102 µs in the warm loop and 144 µs in a match (58 pairs of walks, 288 µs a pair),
     * charged 1,400. It was charged 10, and its floor and footprint reads nothing.
     */
    public static final int WALK = 1_400;

    /**
     * Screening a site candidate against the buildings and work slots round it: 75 ns measured, charged 1. It was
     * free.
     */
    public static final int SCREEN = 1;

    /**
     * The candidates of a search that are listed and ordered for one unit: 5,089 corners in 70 µs, 1,268 in 18 µs,
     * which is about 14 ns a candidate, so 7 a unit; 8 is charged. Each advance of a job lists them afresh.
     */
    static final int LISTED_PER_UNIT = 8;

    /**
     * The most a think may spend: 16,000 units, which is 2 ms at 125 ns a unit (T3's figure) and 1.6 ms at a bare read.
     * It was 5,000 units, which at the probe's real cost (13 µs a unit in T3's worst thinks) was 65 ms. T3 measured
     * the busiest think at 895 units and the median at 441, so no think of today's play reaches it; it bounds the one
     * that would (PERF-11: 5 ms a think), and a job's {@link AiJob#STEP_ALLOWANCE} keeps one search below half of it
     * (the allowance and the two walks its first look may overrun it by).
     */
    public static final int CAP = 16_000;

    private final int cap;
    private int spent;
    private int refused;

    public AiBudget(int cap) {
        this.cap = cap;
    }

    /** The units of listing and ordering {@code candidates} site candidates. */
    public static int listing(int candidates) {
        return (candidates + LISTED_PER_UNIT - 1) / LISTED_PER_UNIT;
    }

    /** Spends {@code units} if they fit; whether they did. One that does not fit is counted ({@link #refused}). */
    public boolean spend(int units) {
        if (spent + units > cap) {
            refused++;
            spent = cap;
            return false;
        }
        spent += units;
        return true;
    }

    /** Spends what is left: the think ends where it is (a level's commands per think, AI-05). */
    public void exhaust() {
        spent = cap;
    }

    public boolean exhausted() {
        return spent >= cap;
    }

    /** How many spends did not fit: the think needed more than its cap ({@link #exhaust} is no refusal). */
    public int refused() {
        return refused;
    }

    public int spent() {
        return spent;
    }

    public int cap() {
        return cap;
    }
}
