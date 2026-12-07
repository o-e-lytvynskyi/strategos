/**
 * The computer player's faction-wide module (04 §14, M11 AI-11): each implements {@link dev.strategos.core.sim.ai.AiModule}, and none
 * depends on another. What one needs of another it reads from the {@link dev.strategos.core.sim.ai.board.Blackboard}
 * (M11 AI-10, ADR-0033).
 */
@NullMarked
package dev.strategos.core.sim.ai.hq;

import org.jspecify.annotations.NullMarked;
