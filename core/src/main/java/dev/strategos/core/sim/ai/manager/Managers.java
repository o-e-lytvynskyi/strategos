package dev.strategos.core.sim.ai.manager;

import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiModule;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.board.Blackboard;
import java.util.List;

/** The computer player's modules in the order they think; the managers themselves stay package-private. */
public final class Managers {
    private Managers() {}

    /** The modules' ordinals in the order they think: the treasury's requesters. */
    public static final int DEFENCE = 0;

    public static final int SCOUT = 1;
    public static final int ECONOMY = 2;
    public static final int PRODUCTION = 3;
    public static final int BUILD = 4;
    public static final int TECH = 5;
    public static final int MILITARY = 6;
    public static final int HEALER = 7;
    public static final int REBUILD = 8;

    /**
     * The nine modules for a player playing {@code script} over {@code memory}: defence ({@code reaction} ticks slow),
     * scout, economy, production, building, research, military, healer and rebuild, all reading {@code board}.
     */
    public static List<AiModule> create(StrategyScript script, AiMemory memory, int reaction, Blackboard board) {
        return List.of(
                new DefenceManager(memory, reaction, board),
                new ScoutManager(memory, board),
                new EconomyManager(script, memory, board),
                new ProductionManager(script, memory, board),
                new BuildManager(script, memory, board),
                new TechManager(script, memory, board),
                new MilitaryManager(script, memory, board),
                new HealerManager(script, board),
                new RebuildManager(memory, board));
    }
}
