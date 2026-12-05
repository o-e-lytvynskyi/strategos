package dev.strategos.core.sim.ai.board;

import java.util.List;

/**
 * A defence army that beat its threat off, offered to the attack manager as a counter-attack (M11 AI-13): the units and
 * the enemy building they would go for. Lives one think; an offer not taken lapses and the units are simply free.
 *
 * @param members the army's living units, ascending
 * @param targetX the building's block column
 * @param targetZ the building's block row
 */
public record CounterOffer(List<Integer> members, int targetX, int targetZ) {
    public CounterOffer {
        members = List.copyOf(members);
    }
}
