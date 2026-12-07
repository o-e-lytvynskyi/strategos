package dev.strategos.core.sim.ai.board;

import dev.strategos.core.sim.ai.AiView;

/**
 * What a think perceives (M11 §2.2): the view it was given at {@link Blackboard#begin}. The lazily computed facts of
 * later tasks (bases, army, threats) are held here; for now it carries the view alone.
 */
public final class Perception {
    private final AiView view;

    Perception(AiView view) {
        this.view = view;
    }

    /** The view of this think. */
    public AiView view() {
        return view;
    }
}
