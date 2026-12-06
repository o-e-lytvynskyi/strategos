/**
 * The computer player's defence (04 §14, M11 AI-13): the threats it finds ({@code ThreatJob}), the armies it commits
 * against them, the bell and the counter-attack. {@code DefenceManager} implements {@link
 * dev.strategos.core.sim.ai.AiModule}; it depends on no other manager and reads what it needs of one from the {@link
 * dev.strategos.core.sim.ai.board.Blackboard} (ADR-0033).
 */
@NullMarked
package dev.strategos.core.sim.ai.defence;

import org.jspecify.annotations.NullMarked;
