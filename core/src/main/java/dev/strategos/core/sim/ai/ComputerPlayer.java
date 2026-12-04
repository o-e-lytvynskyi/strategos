package dev.strategos.core.sim.ai;

import dev.strategos.core.shared.Rng;
import dev.strategos.core.sim.Streams;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.PlanRecord;
import dev.strategos.core.sim.ai.board.Treasury;
import dev.strategos.core.sim.ai.board.Waves;
import dev.strategos.core.sim.ai.manager.Managers;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A computer player (AI-01, 04 §14): its faction, its profile and strategy, its memory, and its modules, which think
 * in order (economy, production, building, research, military) within one budget. It counts the commands it sends and the tick
 * of the last, which the headless runner's watchdog reads.
 */
public final class ComputerPlayer {
    /**
     * The most commands one think sends, whatever its level allows: the envelope id is {@code (tick << 7) | k}, so
     * {@code k} must stay below 128 (M11 T7); the rest of such a think is dropped and ends it.
     */
    public static final int MAX_COMMANDS = 127;

    private final int faction;
    private final String profile;
    private final String script;
    private final StrategyScript strategy;
    private final AiMemory memory = new AiMemory();
    private final AiState state = new AiState();
    private @Nullable List<AiModule> modules;
    private @Nullable Blackboard board;
    private int lastSpent;
    private int lastRefused;

    /** A scripted player of {@code faction}; a malformed {@code script} throws {@link IllegalArgumentException}. */
    public ComputerPlayer(int faction, String profile, String script) {
        this.faction = faction;
        this.profile = profile;
        this.script = script;
        this.strategy = StrategyScript.parse(script);
    }

    /**
     * The modules, made once the opening is known (AI-04): drawn by weight (or pinned by the script) from {@code Rng(seed, OPENING, 0, faction,
     * 0)} at the first think and kept in memory, so a resumed player takes up the same one without drawing.
     */
    private List<AiModule> modules(AiView view) {
        List<AiModule> m = modules;
        if (m == null) {
            if (memory.get(Slots.OPENING) == 0 && strategy.pinned() >= 0) {
                memory.set(Slots.OPENING, strategy.pinned() + 1L); // pinned: no draw
            } else if (memory.get(Slots.OPENING) == 0 && !strategy.openings().isEmpty()) {
                int roll = Rng.below(view.seed(), Streams.OPENING, 0, faction, 0, strategy.totalWeight());
                memory.set(Slots.OPENING, strategy.pick(roll) + 1L);
            }
            StrategyScript s = strategy.opened((int) memory.get(Slots.OPENING) - 1);
            Blackboard b = new Blackboard(s, memory, state, period());
            m = Managers.create(s, memory, strategy.level().reaction(), b);
            board = b;
            modules = m;
        }
        return m;
    }

    /** The opening it plays, by its index in the script's {@code openings}; -1 before the draw or with none. */
    public int opening() {
        return (int) memory.get(Slots.OPENING) - 1;
    }

    /** The name of the opening it plays, or "" for none. */
    public String openingName() {
        int k = opening();
        return k >= 0 && k < strategy.openings().size()
                ? strategy.openings().get(k).name()
                : "";
    }

    /** Raises the record of a camp at column ({@code x}, {@code z}), ground at block row {@code y}. */
    public void setCamp(int x, int y, int z) {
        memory.set(Slots.CAMP, (((long) x << 32) | (z & 0xFFFFFFFFL)) + 1);
        memory.set(Slots.CAMP_Y, y + 1L);
    }

    /** Forgets the camp. */
    public void clearCamp() {
        memory.set(Slots.CAMP, 0);
        memory.set(Slots.CAMP_Y, 0);
    }

    /** Whether a camp's blocks stand. */
    public boolean campUp() {
        return memory.get(Slots.CAMP) != 0;
    }

    /** The camp's column and ground row: x, y, z. */
    public int[] camp() {
        long at = memory.get(Slots.CAMP) - 1;
        return new int[] {(int) (at >> 32), (int) (memory.get(Slots.CAMP_Y) - 1), (int) at};
    }

    /** Whether a wave is mustering, or a raid stands at its staging point while its telegraph runs: its camp stays up. */
    public boolean mustering() {
        if (memory.get(Slots.MUSTER) != 0) {
            return true;
        }
        for (PlanRecord p : state.plans()) {
            if (p.staging()) {
                return true;
            }
        }
        return false;
    }

    public int faction() {
        return faction;
    }

    /** The ticks between its thinks (its level's, 20 by default). */
    public int period() {
        return strategy.level().think();
    }

    /** Its level's open handicap (none for a script without a level). */
    public StrategyScript.Handicap handicap() {
        return strategy.level().handicap();
    }

    public String profile() {
        return profile;
    }

    public String script() {
        return script;
    }

    public AiMemory memory() {
        return memory;
    }

    /** Its treasury, once it has thought; null before (a test reads the grants of its last think). */
    public @Nullable Treasury treasury() {
        Blackboard b = board;
        return b == null ? null : b.treasury();
    }

    /** The planner's records between thinks (empty until a manager writes them). */
    public AiState state() {
        return state;
    }

    /** Only the labelled top level may opt into match AI vision (AI-07, D-19). */
    public boolean topDifficulty() {
        return Levels.TOP.equals(strategy.level().name());
    }

    /** Persisted bitmask of map start slots positively observed by this player (AI-07). */
    public long scoutedStartsMask() {
        return memory.get(Slots.STARTS_SCOUTED);
    }

    /** One think: every module in turn, within {@code budget}, sending through {@code sink}. */
    public void think(AiView view, AiBudget budget, CommandSink sink) {
        think(view, budget, sink, ModuleObserver.NONE);
    }

    /** As above, {@code observer} told around each module with the units it spent; it never reaches a decision. */
    public void think(AiView view, AiBudget budget, CommandSink sink, ModuleObserver observer) {
        CommandSink counted =
                counting(view.tick(), budget, sink, strategy.level().commands());
        List<AiModule> all = modules(view);
        Objects.requireNonNull(board).begin(view); // the board reads this think's view from here
        Treasury treasury = Objects.requireNonNull(board).treasury();
        for (int k = 0; k < all.size(); k++) {
            AiModule m = all.get(k);
            if (budget.exhausted()) {
                for (int rest = k; rest < all.size(); rest++) {
                    treasury.keepAlive(rest); // the modules left out keep what they stand for
                }
                break;
            }
            int before = budget.spent();
            observer.begin(m.getClass().getSimpleName());
            m.think(view, budget, counted);
            observer.end(budget.spent() - before);
        }
        AiJob.expire(state, view.tick());
        lastSpent = budget.spent();
        lastRefused = budget.refused();
    }

    /**
     * The sink a think sends through: counts each command, and ends the think at its level's {@code most} commands (0:
     * no limit) or drops what comes past {@value #MAX_COMMANDS}. A command dropped there has already had its side
     * effects in its manager (the memory it set, the treasury it asked), which is why it is a guard and not a policy:
     * no play reaches that count (the busiest think sends a few commands).
     */
    CommandSink counting(long tick, AiBudget budget, CommandSink sink, int most) {
        int[] sent = {0};
        return command -> {
            if (sent[0] >= MAX_COMMANDS) {
                budget.exhaust(); // the envelope id has seven bits for the command's place in the think (AiSystem)
                return;
            }
            memory.set(Slots.COMMANDS, memory.get(Slots.COMMANDS) + 1);
            memory.set(Slots.LAST_COMMAND, tick);
            sink.send(command);
            sent[0]++;
            if (most > 0 && sent[0] >= most) {
                budget.exhaust(); // a level's commands per think: the rest wait for the next one
            }
        };
    }

    /** What its last think spent, in evaluation units: the view's, not the match's, so neither hashed nor saved. */
    public int lastSpent() {
        return lastSpent;
    }

    /** How many spends of its last think did not fit its cap: above 0, that think needed more than the cap. */
    public int lastRefused() {
        return lastRefused;
    }

    /** How many commands it has sent. */
    public long commands() {
        return memory.get(Slots.COMMANDS);
    }

    /** The tick of its last command, 0 before any. */
    public long lastCommand() {
        return memory.get(Slots.LAST_COMMAND);
    }

    /** Nominal departure of a matching wave, or the issued departure once its muster has begun. */
    public long projectedWaveLaunch(long wave) {
        if (wave != waves()) return 0;
        var attack = strategy.attack();
        long mustered = memory.get(Slots.MUSTER);
        long at = mustered == 0 ? Waves.nominalMuster(attack, wave) : mustered - 1;
        return at + 20L * attack.announce();
    }

    /** The waves it launched. */
    public long waves() {
        return memory.get(Slots.WAVE);
    }

    /** The retreats it has ordered (AI-03). */
    public long retreats() {
        return memory.get(Slots.RETREATS);
    }

    /** The enemy unit its wave focuses, 0 for none (AI-03). */
    public int focus() {
        return (int) Math.max(0, memory.get(Slots.FOCUS) - 1);
    }

    /** Its wave's state: 0 none out, 1 out, 2 going home (AI-03). */
    public long fight() {
        return memory.get(Slots.FIGHT);
    }

    /** What it wants trained of each role, in permille: spearmen, archers, horsemen (AI-03). */
    public int[] want() {
        return new int[] {
            (int) Composition.want(memory, AiView.ROLE_SPEAR),
            (int) Composition.want(memory, AiView.ROLE_ARCHER),
            (int) Composition.want(memory, AiView.ROLE_HORSE)
        };
    }

    /** The step of its build order it is on. */
    public long step() {
        return memory.get(Slots.STEP);
    }
}
