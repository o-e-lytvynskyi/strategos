package dev.strategos.core.sim;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;

/** A hold-to-win countdown for {@code holder} under {@code condition} was cancelled before reaching its end tick. */
@CoreApi
public record CountdownCancelled(int condition, FactionSlot holder) implements MatchEvent {}
