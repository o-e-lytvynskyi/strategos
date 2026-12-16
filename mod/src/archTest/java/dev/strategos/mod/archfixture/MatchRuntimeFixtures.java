package dev.strategos.mod.archfixture;

import dev.strategos.mod.server.match.MatchRuntime;

/** A MatchRuntime-construction guard's violating fixture: creating a runtime outside the registry. */
public final class MatchRuntimeFixtures {
    private MatchRuntimeFixtures() {}

    public static final class Create {
        static MatchRuntime create() {
            return new MatchRuntime();
        }
    }
}
