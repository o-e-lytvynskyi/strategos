package dev.strategos.core.sim;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.vision.VisionGrid;
import dev.strategos.core.sim.vision.VisionSystem;

/** What a faction sees and has explored: the vision queries of {@link QueriesImpl}, moved out of it. */
final class VisibilityQueries {
    private final MatchState state;

    VisibilityQueries(MatchState state) {
        this.state = state;
    }

    public boolean visibleUnit(int faction, int handle) {
        if (faction < 0 || faction >= state.config().factions()) return false;
        if (seesAll()) {
            return true;
        }
        VisionSystem vision = state.visionSystem();
        return vision != null && vision.visibility(faction).isVisible(handle);
    }

    public boolean visibleBuilding(int faction, BuildingView building) {
        if (faction < 0 || faction >= state.config().factions()) return false;
        if (seesAll()) {
            return true;
        }
        VisionSystem vision = state.visionSystem();
        if (vision == null) return false;
        VisionGrid grid = vision.grid(faction);
        Footprint f = building.footprint();
        for (int x = f.anchorX(); x < f.anchorX() + f.spanX(); x++) {
            for (int z = f.anchorZ(); z < f.anchorZ() + f.spanZ(); z++) {
                if (grid.count(VisionGrid.cellOf(x), VisionGrid.cellOf(z)) > 0) {
                    return true;
                }
            }
        }
        return false;
    }

    public boolean explored(int faction, double x, double z) {
        if (faction < 0
                || faction >= state.config().factions()
                || !Double.isFinite(x)
                || !Double.isFinite(z)
                || x < 0
                || z < 0
                || x >= state.config().bounds().sizeX()
                || z >= state.config().bounds().sizeZ()) return false;
        VisionSystem vision = state.visionSystem();
        if (seesAll() || state.config().rules().play().explored() || vision == null) {
            return true;
        }
        return vision.isExplored(
                faction, VisionGrid.cellOf((int) Math.floor(x)), VisionGrid.cellOf((int) Math.floor(z)));
    }

    public boolean visibleCell(int faction, double x, double z) {
        if (faction < 0
                || faction >= state.config().factions()
                || !Double.isFinite(x)
                || !Double.isFinite(z)
                || x < 0
                || z < 0
                || x >= state.config().bounds().sizeX()
                || z >= state.config().bounds().sizeZ()) return false;
        VisionSystem vision = state.visionSystem();
        if (seesAll() || vision == null) {
            return true;
        }
        return vision.grid(faction)
                        .count(VisionGrid.cellOf((int) Math.floor(x)), VisionGrid.cellOf((int) Math.floor(z)))
                > 0;
    }

    /** A public revealed map or the legacy absence of a vision system; never the private AI exception. */
    private boolean seesAll() {
        PlayRules play = state.config().rules().play();
        return play.revealMap() || state.visionSystem() == null;
    }
}
