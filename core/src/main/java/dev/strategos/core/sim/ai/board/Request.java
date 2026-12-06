package dev.strategos.core.sim.ai.board;

/**
 * What a manager asks the {@link Treasury} for (M11 AI-10): who asks ({@code requester}, a module's ordinal in the
 * order they think), a {@link Treasury} {@code category} and its {@code priority}, the template or technology id wanted
 * ({@code item}) and its {@code cost} per resource in the match's order, in thousandths (shared with the board's price
 * cache: never modified). One request is one {@code requester}, {@code category} and {@code item}: asking again updates
 * it and never repeats it.
 */
@SuppressWarnings("ArrayRecordComponent")
public record Request(int requester, int category, int priority, String item, long[] cost) {}
