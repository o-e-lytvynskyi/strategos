/**
 * The blackboard of a computer player (M11 AI-10, ADR-0033): the facts its managers share, each a pure function of the
 * view and the player's memory, evaluated when read, so a manager never calls another.
 */
@NullMarked
package dev.strategos.core.sim.ai.board;

import org.jspecify.annotations.NullMarked;
