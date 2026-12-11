package dev.strategos.core.sim;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.sim.econ.EconomyTimes;
import dev.strategos.core.sim.unitai.ActivityTiers;
import java.util.ArrayList;
import java.util.List;

/**
 * What a match derives or measures as it runs and never hashes or saves: this tick's agents, commanders and path
 * deliveries, the units' activity tiers, the stuck ladder's rung counts, the night factor's flag and the systems'
 * times. Moved out of {@link MatchState}, as its play state was (M10 T1, M11 T1).
 */
public final class MatchScratch {
    private final long[] rungs = new long[Stuck.GIVE_UP + 1]; // the stuck ladder's rungs reached in this run, by rung
    private final List<Agent> agents = new ArrayList<>();
    private final Leaders leaders = new Leaders();
    private final ActivityTiers tiers = new ActivityTiers();
    private final List<JobDelivery> deliveries = new ArrayList<>();
    private final EconomyTimes economyTimes = new EconomyTimes();
    private final dev.strategos.core.sim.combat.CombatTimes combatTimes =
            new dev.strategos.core.sim.combat.CombatTimes();
    private final dev.strategos.core.diag.SystemTimes systemTimes = new dev.strategos.core.diag.SystemTimes();
    private final dev.strategos.core.diag.AiTimers aiTimers = new dev.strategos.core.diag.AiTimers();
    private final DamageRankCache damageRanks = new DamageRankCache();
    private boolean nightApplied;
    private int giveUpUnit = -1;
    private @org.jspecify.annotations.Nullable String giveUpText;
    private dev.strategos.core.sim.nav.@org.jspecify.annotations.Nullable GridAStar gridSearch;

    MatchScratch() {}

    /** A tick starts: its agents, commanders and deliveries are those its inputs bring. */
    void beginTick() {
        agents.clear();
        leaders.clear();
        deliveries.clear();
    }

    private final int[] cell = new int[2];
    private final it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap shoalsShown =
            new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();

    /** What the shoals' pictures last written show, by node: the bed's height doubled, plus 1 for a pickle; never saved or hashed. */
    public it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap shoalsShown() {
        return shoalsShown;
    }

    /** A column's {x, z} to fill in, for a query that must not allocate (UNIT-08's dock choice); never saved or hashed. */
    public int[] cell() {
        return cell;
    }

    /** The grid search a ship's choice of dropsite uses (UNIT-08), made on first use and kept; never saved or hashed. */
    public dev.strategos.core.sim.nav.GridAStar gridSearch() {
        dev.strategos.core.sim.nav.GridAStar search = gridSearch;
        if (search == null) {
            search = new dev.strategos.core.sim.nav.GridAStar();
            gridSearch = search;
        }
        return search;
    }

    /** PERF-07.4's times of the node index and the dropsite queries; measured, never saved or hashed. */
    public EconomyTimes economyTimes() {
        return economyTimes;
    }

    /** PERF-08's times of the combat systems; measured, never saved or hashed. */
    public dev.strategos.core.sim.combat.CombatTimes combatTimes() {
        return combatTimes;
    }

    /** PERF-16's times of the territory, garrison and capture systems; measured, never saved or hashed. */
    public dev.strategos.core.diag.SystemTimes systemTimes() {
        return systemTimes;
    }

    /** M11 T3's cost of the computer players' thinking; measured, never saved or hashed. */
    public dev.strategos.core.diag.AiTimers aiTimers() {
        return aiTimers;
    }

    /** Counts a rung of the stuck ladder reached (PATH-07): statistics for the overlay and the soak, not state. */
    public void countRung(int rung) {
        rungs[rung]++;
    }

    /**
     * The stuck ladder's last rung is being delivered to unit {@code unit}: if its handler fails the order, the
     * order's finish tells {@code text} and counts the rung ({@link #takeGiveUp}); a handler that keeps the order
     * (a unit waiting for its hull) tells nothing.
     */
    public void armGiveUp(int unit, String text) {
        giveUpUnit = unit;
        giveUpText = text;
    }

    /** The delivery ended: whatever was armed and not taken is dropped. */
    public void disarmGiveUp() {
        giveUpUnit = -1;
        giveUpText = null;
    }

    /** The text of the last rung armed for {@code unit}, counted now and disarmed; null when none is armed for it. */
    public @org.jspecify.annotations.Nullable String takeGiveUp(int unit) {
        String text = giveUpText;
        if (giveUpUnit != unit || text == null) {
            return null;
        }
        disarmGiveUp();
        countRung(Stuck.GIVE_UP);
        return text;
    }

    /**
     * How often each rung of the stuck ladder was reached in this run, by rung; index 0 is unused. The last rung
     * ({@link Stuck#GIVE_UP}) counts orders failed by it, not deliveries a handler kept its order through.
     */
    public long[] rungs() {
        return rungs.clone();
    }

    /** This tick's agents, from its {@link AgentUpdate}s in order; none on a tick without one. */
    public List<Agent> agents() {
        return agents;
    }

    void addAgents(List<Agent> more) {
        agents.addAll(more);
    }

    /** When each unit was last ordered, for its activity tier (UNIT-05): a statistic, not state. */
    public ActivityTiers tiers() {
        return tiers;
    }

    /** This tick's commanders in first person (CAM-07). */
    public Leaders leaders() {
        return leaders;
    }

    /** Whether this tick's {@link JobDelivery} inputs list path request {@code id}; none on a tick without one. */
    public boolean delivered(int id) {
        for (JobDelivery delivery : deliveries) {
            if (delivery.contains(id)) {
                return true;
            }
        }
        return false;
    }

    void addDelivery(JobDelivery delivery) {
        deliveries.add(delivery);
    }

    /** Blueprint {@code b}'s damage ranks (BLD-05), worked out once a match: derived, neither hashed nor saved. */
    public int[] damageRanks(Blueprint b) {
        return damageRanks.of(b);
    }

    /** Whether {@link NightFactor}'s modifiers are in the stats now: derived, never saved. */
    boolean nightApplied() {
        return nightApplied;
    }

    void setNightApplied(boolean applied) {
        nightApplied = applied;
    }
}
