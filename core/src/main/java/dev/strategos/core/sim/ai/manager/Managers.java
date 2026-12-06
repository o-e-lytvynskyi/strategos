package dev.strategos.core.sim.ai.manager;

import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiModule;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.attack.AttackManager;
import dev.strategos.core.sim.ai.base.BaseManager;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.defence.DefenceManager;
import dev.strategos.core.sim.ai.hq.Headquarters;
import java.util.List;

/** The computer player's modules in the order they think; the managers themselves stay package-private. */
public final class Managers {
    private Managers() {}

    /** The modules' ordinals in the order they think: the treasury's requesters. */
    public static final int DEFENCE = 0;

    public static final int SCOUT = 1;
    public static final int BASES = 2;
    public static final int PRODUCTION = 3;
    public static final int HEADQUARTERS = 4;
    public static final int BUILD = 5;
    public static final int TECH = 6;
    public static final int ATTACK = 7;
    public static final int HEALER = 8;
    public static final int REBUILD = 9;

    /**
     * The first module ordinal of slice {@code slice} of {@code slices} (M11 §2.4, T18.2), modules in think order: the
     * cost of a module split by T3's measure (a 200-unit population, three computers: defence 28 %, bases 24 %,
     * building 18 %, attack 14 %, headquarters 10 %, production 6 %), so the slices of one think cost alike. A slice
     * runs from its start to the next one's; the last to the end.
     */
    public static int sliceStart(int slice, int slices) {
        int[] starts = switch (slices) {
            case 1 -> new int[] {0};
            case 2 -> new int[] {0, BASES + 1};
            case 3 -> new int[] {0, SCOUT + 1, BUILD};
            case 4 -> new int[] {0, SCOUT + 1, PRODUCTION + 1, ATTACK};
            default -> throw new IllegalArgumentException("slices " + slices + " is not 1 to 4");
        };
        return starts[slice];
    }

    /**
     * The ten modules for a player playing {@code script} over {@code memory}: defence ({@code reaction} ticks slow),
     * scout, bases, production, headquarters, building, research, attack, healer and rebuild, all reading {@code board}.
     */
    public static List<AiModule> create(StrategyScript script, AiMemory memory, int reaction, Blackboard board) {
        return List.of(
                new DefenceManager(script, memory, reaction, board),
                new ScoutManager(memory, board),
                new BaseManager(script, memory, board, BASES),
                new ProductionManager(script, memory, board),
                new Headquarters(script, memory, board, HEADQUARTERS),
                new BuildManager(script, memory, board),
                new TechManager(script, memory, board),
                new AttackManager(script, memory, board),
                new HealerManager(script, board),
                new RebuildManager(memory, board));
    }
}
