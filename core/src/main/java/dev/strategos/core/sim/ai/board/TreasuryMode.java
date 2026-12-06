package dev.strategos.core.sim.ai.board;

/** How a spend is held against what is kept (M10's three rules); read by {@link Treasury#fits}. */
public enum TreasuryMode {
    /** The stock must pay the spend and the kept price together, in every resource. */
    WHOLE,
    /** The stock must pay the spend, and a resource the kept price still lacks is not spent at all. */
    LACKING,
    /** The spend may not take any resource it costs below what is kept. */
    STRICT
}
