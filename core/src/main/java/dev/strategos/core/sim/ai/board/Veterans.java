package dev.strategos.core.sim.ai.board;

import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.Depth;
import dev.strategos.core.sim.build.BuildingView;

/** The hurt veterans (AI-09, M10 §2.9): which of them are out of the fight to heal, a fact the healers publish. */
public final class Veterans {
    private Veterans() {}

    /** The role of the unit that heals, and of the building that trains it and heals the units inside. */
    public static final String HEALER = "healer";

    /** Blocks from the civic centre's middle to the healers' station at home: clear of its footprint. */
    public static final double HOME_BESIDE = 10;

    /**
     * Whether veteran {@code u} is out of the fight to heal: it is of the rank, and its health is under {@code below}, or
     * under {@code resume} while it stands idle or is on its way into a building. A garrisoned one is out of every list.
     */
    public static boolean resting(AiView view, UnitView u, Depth.Veterans v) {
        if (!v.veteran(view.rank(u)) || view.role(u) == AiView.ROLE_NONE) {
            return false;
        }
        double health = view.health(u);
        return health < v.below()
                || (health < v.resume()
                        && (u.state() == UnitState.IDLE || view.garrisoning(u) || walkingHome(view, u)));
    }

    /** Whether {@code u} is on a plain move that ends beside an own civic centre: a hurt unit on its way to heal. */
    private static boolean walkingHome(AiView view, UnitView u) {
        Vec2d t = u.target();
        if (u.state() != UnitState.WALKING || t == null) {
            return false;
        }
        for (BuildingView b : view.buildings()) {
            if (view.isCentre(b)
                    && DetMath.length(
                                    t.x()
                                            - (b.footprint().anchorX()
                                                    + b.footprint().spanX() / 2.0),
                                    t.z()
                                            - (b.footprint().anchorZ()
                                                    + b.footprint().spanZ() / 2.0))
                            <= 2 * HOME_BESIDE) {
                return true;
            }
        }
        return false;
    }
}
