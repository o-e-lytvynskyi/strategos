package dev.strategos.core.sim;

import dev.strategos.core.shared.CoreApi;

/** A deploy unit's arm changed phase (CMB-15): the mod tells the trackers of its body. */
@CoreApi
public record UnitDeployChanged(int handle, DeployView deploy) implements MatchEvent {}
