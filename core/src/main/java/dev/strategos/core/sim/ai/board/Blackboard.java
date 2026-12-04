package dev.strategos.core.sim.ai.board;

import dev.strategos.core.content.TechDef;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.Depth;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.board.BuildOrder.Due;
import java.util.List;
import java.util.function.ToLongFunction;
import org.jspecify.annotations.Nullable;

/**
 * What a computer player's managers know of one another (M11 AI-10, ADR-0033): one per player, given the think's view
 * by {@link #begin}. A fact is a function of that view and the player's {@link AiMemory} <em>as they stand when it is
 * read</em>, never a value kept from the think's start: the memory changes while the managers run (the economy reads
 * {@link #due} before the build manager advances its step, technology after). A manager reads another only through
 * here (ArchUnit {@code MANAGERS_TALK_THROUGH_THE_BOARD}).
 */
public final class Blackboard {
    private final StrategyScript script;
    private final AiMemory memory;
    private final AiState state;
    private @Nullable Perception perception;

    /** The board of a player playing {@code script}, over its {@code memory}. */
    public Blackboard(StrategyScript script, AiMemory memory) {
        this(script, memory, new AiState());
    }

    /** The board of a player playing {@code script}, over its {@code memory} and planner {@code state}. */
    public Blackboard(StrategyScript script, AiMemory memory, AiState state) {
        this.script = script;
        this.memory = memory;
        this.state = state;
    }

    /** A board already given {@code view}: what a test of one manager needs. */
    public static Blackboard of(StrategyScript script, AiMemory memory, AiView view) {
        Blackboard board = new Blackboard(script, memory);
        board.begin(view);
        return board;
    }

    /** The records the planner keeps between thinks. */
    public AiState state() {
        return state;
    }

    /** Starts a think: the facts read from now on are read through {@code view}. */
    public void begin(AiView view) {
        perception = new Perception(view);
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

    /** What the stock is kept for ({@link BuildOrder#due}); null for nothing. */
    public @Nullable Due due() {
        return BuildOrder.due(view(), script, memory);
    }

    /** The build order's part of {@link #due} ({@link BuildOrder#stepDue}). */
    public @Nullable Due stepDue() {
        return BuildOrder.stepDue(view(), script, memory);
    }

    /** The technology the priority list saves for ({@link TechOrder#due}); null for none. */
    public @Nullable Due techDue() {
        return TechOrder.due(view(), script, memory);
    }

    /** Whether {@code due} is a phase the priority list saves for. */
    public boolean savingPhase(@Nullable Due due) {
        return TechOrder.savingPhase(due);
    }

    /** How long the stock is kept for {@code tech}, the list's first ({@link TechOrder#hold}). */
    public long techHold(TechDef tech) {
        return TechOrder.hold(script, tech);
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

    /** Whether {@code a} may be spent while {@code due} is kept ({@link Spending#spendable}). */
    public boolean spendable(TemplateId a, Due due) {
        return Spending.spendable(view(), a, due);
    }

    /** As above for any price ({@code cost}, per resource, thousandths). */
    public boolean spendable(ToLongFunction<String> cost, Due due) {
        return Spending.spendable(view(), cost, due);
    }

    /** As {@link #spendable(TemplateId, Due)} for the saved phase's price: kept whole when {@code strict}. */
    public boolean spendable(TemplateId a, Due due, boolean strict) {
        return Spending.spendable(view(), a, due, strict);
    }

    /** As above for any price. */
    public boolean spendable(ToLongFunction<String> cost, Due due, boolean strict) {
        return Spending.spendable(view(), cost, due, strict);
    }

    /** The builders a placement at ({@code x}, {@code z}) sends ({@link Crews#crew}); null when none is free. */
    public @Nullable UnitSet crew(double x, double z, int n) {
        return Crews.crew(view(), x, z, n);
    }

    /** The {@code n} workers nearest ({@code x}, {@code z}) ({@link Crews#nearestWorkers}). */
    public List<Integer> nearestWorkers(double x, double z, int n) {
        return Crews.nearestWorkers(view(), x, z, n);
    }

    /** The tick wave {@code wave} is due to muster ({@link Waves#nominalMuster}). */
    public long nominalMuster(StrategyScript.Attack attack, long wave) {
        return Waves.nominalMuster(attack, wave);
    }
}
