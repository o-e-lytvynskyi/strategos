package dev.strategos.core.sim.ai.board;

import dev.strategos.core.content.TechDef;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.Depth;
import dev.strategos.core.sim.ai.StrategyScript;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * What a computer player's managers know of one another (M11 AI-10, ADR-0033): one per player, given the think's view
 * by {@link #begin}. A fact is a function of that view and the player's {@link AiMemory} <em>as they stand when it is
 * read</em>, never a value kept from the think's start: the memory changes while the managers run. Money is the one
 * exception, read once per think: every spend asks the {@link #treasury}. A manager reads another only through here
 * (ArchUnit {@code MANAGERS_TALK_THROUGH_THE_BOARD}).
 */
public final class Blackboard {
    private static final int DEFAULT_PERIOD = 20;

    private final AiMemory memory;
    private final AiState state;
    private final Treasury treasury;
    private final SortedMap<String, long[]> prices = new TreeMap<>(); // this think's: costs change only with techs
    private final SortedMap<String, long[]> techPrices = new TreeMap<>();
    private @Nullable Perception perception;

    private final java.util.Set<Integer> commanded =
            new java.util.TreeSet<>(); // this think's: units already given an order
    private boolean houseTookThink; // this think's: set by Headquarters, read by the build order's manager
    private List<Threat> threats = List.of(); // this think's: published by the defence
    private @Nullable CounterOffer counterOffer; // this think's: published by the defence, taken by the attack manager

    /** The board of a player playing {@code script}, over its {@code memory}. */
    public Blackboard(StrategyScript script, AiMemory memory) {
        this(script, memory, new AiState());
    }

    /** The board of a player playing {@code script}, over its {@code memory} and planner {@code state}. */
    public Blackboard(StrategyScript script, AiMemory memory, AiState state) {
        this(script, memory, state, DEFAULT_PERIOD);
    }

    /** As above, its player thinking every {@code period} ticks: a standing request expires after two thinks. */
    public Blackboard(StrategyScript script, AiMemory memory, AiState state, int period) {
        this.memory = memory;
        this.state = state;
        this.treasury = new Treasury(state, TreasuryTerms.of(script), period);
    }

    /** A board already given {@code view}: what a test of one manager needs. */
    public static Blackboard of(StrategyScript script, AiMemory memory, AiView view) {
        Blackboard board = new Blackboard(script, memory);
        board.begin(view);
        return board;
    }

    /** A board over the planner {@code state} already given {@code view}: a test of managers that think more than once. */
    public static Blackboard of(StrategyScript script, AiMemory memory, AiView view, AiState state) {
        Blackboard board = new Blackboard(script, memory, state);
        board.begin(view);
        return board;
    }

    /**
     * Whether Headquarters needs a house this think and may pay for it: it is placing one, or searching for its site,
     * and the build order's manager leaves the rest of the think alone (no room to grow comes first).
     */
    public boolean houseTookThink() {
        return houseTookThink;
    }

    /** Headquarters holds this think for a house. */
    public void takeThinkForHouse() {
        houseTookThink = true;
    }

    /** A module gave {@code handle} an order this think: no other takes it for another (a transfer, a crew). */
    public void commanded(int handle) {
        commanded.add(handle);
    }

    /** Whether some module has already ordered unit {@code handle} this think. */
    public boolean isCommanded(int handle) {
        return commanded.contains(handle);
    }

    /** The threats the defence found this think, strongest first; empty before it has run. */
    public List<Threat> threats() {
        return threats;
    }

    /** The defence publishes this think's threats. */
    public void publishThreats(List<Threat> found) {
        threats = List.copyOf(found);
    }

    /** The units the defence armies hold now, by handle: no attack plan takes them. A function of the planner's records. */
    public java.util.SortedSet<Integer> defenders() {
        java.util.SortedSet<Integer> out = new java.util.TreeSet<>();
        for (ArmyRecord a : state.armies()) {
            out.addAll(a.members());
        }
        return out;
    }

    /** The units every attack plan holds, by handle. */
    public java.util.SortedSet<Integer> planned() {
        java.util.SortedSet<Integer> out = new java.util.TreeSet<>();
        for (PlanRecord p : state.plans()) {
            out.addAll(p.members());
        }
        return out;
    }

    /** The units of the attack plans that have not left home (forming, staging, announced), by handle. */
    public java.util.SortedSet<Integer> plannedAtHome() {
        java.util.SortedSet<Integer> out = new java.util.TreeSet<>();
        for (PlanRecord p : state.plans()) {
            if (p.atHome()) {
                out.addAll(p.members());
            }
        }
        return out;
    }

    /** The defence offers an army that beat its threat off for a counter-attack (one offer a think). */
    public void offerCounter(CounterOffer offer) {
        counterOffer = offer;
    }

    /** This think's counter-attack offer, null when none. */
    public @Nullable CounterOffer counterOffer() {
        return counterOffer;
    }

    /** The records the planner keeps between thinks. */
    public AiState state() {
        return state;
    }

    /** The player's one budget and priority queue. */
    public Treasury treasury() {
        return treasury;
    }

    /** Starts a think: the facts read from now on are read through {@code view}, and the treasury reads the stock once. */
    public void begin(AiView view) {
        perception = new Perception(view);
        houseTookThink = false;
        threats = List.of();
        counterOffer = null;
        commanded.clear();
        prices.clear();
        techPrices.clear();
        treasury.begin(TreasuryMarket.of(view));
    }

    /** What template {@code id} costs, per resource in the match's order, thousandths; read once a think, never modified. */
    public long[] price(TemplateId id) {
        long[] cost = prices.get(id.value());
        if (cost == null) {
            AiView v = view();
            List<String> resources = v.resources();
            cost = new long[resources.size()];
            for (int r = 0; r < cost.length; r++) {
                cost[r] = v.cost(id, resources.get(r));
            }
            prices.put(id.value(), cost);
        }
        return cost;
    }

    /** What technology {@code tech} costs, per resource in the match's order, thousandths; read once a think, never modified. */
    public long[] price(TechDef tech) {
        long[] cost = techPrices.get(tech.id().value());
        if (cost == null) {
            AiView v = view();
            List<String> resources = v.resources();
            cost = new long[resources.size()];
            for (int r = 0; r < cost.length; r++) {
                cost[r] = v.cost(tech, resources.get(r));
            }
            techPrices.put(tech.id().value(), cost);
        }
        return cost;
    }

    /** A price of {@code amount} thousandths of {@code resource} alone. */
    public long[] price(String resource, long amount) {
        List<String> resources = view().resources();
        long[] cost = new long[resources.size()];
        int r = resources.indexOf(resource);
        if (r >= 0) {
            cost[r] = amount;
        }
        return cost;
    }

    /** What this think perceives. */
    public Perception perception() {
        Perception p = perception;
        if (p == null) {
            throw new IllegalStateException("the board's think has not begun");
        }
        return p;
    }

    private AiView view() {
        return perception().view();
    }

    /** Whether a defence is going on ({@link Alerts#defending}). */
    public boolean defending() {
        return Alerts.defending(memory, view().tick());
    }

    /** The start scout's handle, 0 for none ({@link Scouting#scoutHandle}). */
    public int scoutHandle() {
        return Scouting.scoutHandle(memory);
    }

    /** Whether veteran {@code u} is out of the fight to heal ({@link Veterans#resting}). */
    public boolean resting(UnitView u, Depth.Veterans v) {
        return Veterans.resting(view(), u, v);
    }

    /** The builders a placement at ({@code x}, {@code z}) sends ({@link Crews#crew}); null when none is free. */
    public @Nullable UnitSet crew(double x, double z, int n) {
        UnitSet crew = Crews.crew(view(), x, z, n);
        if (crew != null) {
            for (int k = 0; k < crew.size(); k++) {
                commanded.add(crew.get(k));
            }
        }
        return crew;
    }

    /** The {@code n} workers nearest ({@code x}, {@code z}) ({@link Crews#nearestWorkers}). */
    public List<Integer> nearestWorkers(double x, double z, int n) {
        List<Integer> workers = Crews.nearestWorkers(view(), x, z, n);
        commanded.addAll(workers);
        return workers;
    }

    /** The tick wave {@code wave} is due to muster ({@link Waves#nominalMuster}). */
    public long nominalMuster(StrategyScript.Attack attack, long wave) {
        return Waves.nominalMuster(attack, wave);
    }
}
