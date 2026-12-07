package dev.strategos.core.sim;

import dev.strategos.core.shared.CoreApi;

/**
 * Emitted at most once per page per tick in ascending page order when a non-resident page is needed: either a grid
 * publication saw its portal node set change while a summary, or a path request asked for a goal inside it.
 */
@CoreApi
public record PageWanted(int px, int pz) implements OutputEvent {}
