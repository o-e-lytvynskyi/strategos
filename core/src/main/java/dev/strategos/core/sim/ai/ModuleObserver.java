package dev.strategos.core.sim.ai;

/**
 * Told around each module of a think, with the evaluation units the module spent: how the match measures its AI
 * (M11 T3) without the AI reading time. It must not touch state, and no decision may depend on it.
 */
public interface ModuleObserver {
    /** Does nothing. */
    ModuleObserver NONE = new ModuleObserver() {
        @Override
        public void begin(String module) {}

        @Override
        public void end(int units) {}
    };

    /** Module {@code module} (its class's simple name) is about to think. */
    void begin(String module);

    /** The module that began has thought, having spent {@code units}. */
    void end(int units);
}
