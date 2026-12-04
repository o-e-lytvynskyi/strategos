/**
 * The computer player's attack module (04 §14, M11 AI-12): the saved attack plans and the manager that runs them; it
 * implements {@link dev.strategos.core.sim.ai.AiModule} and depends on no other manager. What it needs of another it
 * reads from the {@link dev.strategos.core.sim.ai.board.Blackboard} (M11 AI-10, ADR-0033).
 */
@NullMarked
package dev.strategos.core.sim.ai.attack;

import org.jspecify.annotations.NullMarked;
