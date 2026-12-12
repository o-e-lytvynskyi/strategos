package dev.strategos.core.sim;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;

/** A hold-to-win countdown started (or updated) for {@code holder} under {@code condition}, ending at {@code endTick}. */
@CoreApi
public record CountdownStarted(int condition, FactionSlot holder, long endTick) implements MatchEvent {}
