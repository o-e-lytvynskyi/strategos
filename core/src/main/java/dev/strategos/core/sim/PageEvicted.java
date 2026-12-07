package dev.strategos.core.sim;

import dev.strategos.core.shared.CoreApi;

/**
 * Emitted in {@code WORLD} when an open-world page is evicted to a {@link dev.strategos.core.sim.nav.PageSummary}, in
 * ascending page order: the adapter drops any capture caches it keeps for the page.
 */
@CoreApi
public record PageEvicted(int px, int pz) implements OutputEvent {}
