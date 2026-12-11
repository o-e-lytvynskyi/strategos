package dev.strategos.core.sim.nav;

import dev.strategos.core.shared.CoreApi;
import org.jspecify.annotations.Nullable;

/**
 * Where a ship puts a land goal's troops ashore (PATH-14, ADR-0035): a SHORE cell of the water grid and its land
 * neighbour, the landing point.
 *
 * <p>The landing nearest a goal is the pair, over the SHORE cells in the ship's water component and the land cells of
 * the goal's component beside them (orthogonal, a floor within {@link WaterCells#SHORE_RISE} of the water's surface),
 * whose land cell lies nearest the goal in a straight line; a tie goes to the pair found first, scanning rings of
 * growing Chebyshev radius round the goal, each by ascending x and then z, so the choice is a function of the two grids
 * and nothing else. The straight line, not the walk, ranks the landings: it is what a ring scan can bound, and a land
 * cell of the goal's component is walked to anyway. A call allocates the landing it returns and nothing else.
 */
@CoreApi
public final class Landings {
    /**
     * The farthest ring, in cells, the scan looks at: a goal with no landing within it has none, so a goal on land
     * that no shore of the ship's water touches (an inland pocket of a large map) costs a bounded scan, not a sweep of
     * the whole grid. A landing farther than this from the goal is no landing: the troops would walk the rest.
     */
    public static final int MAX_RING = 64;

    private Landings() {}

    /** A landing point: the SHORE cell a ship waits in, and the land cell its cargo steps onto. */
    public record Landing(int shoreX, int shoreZ, int landX, int landZ) {}

    /**
     * The landing nearest the goal for a ship at {@code waterNode} of {@code water}, a land goal at {@code goalNode} of
     * {@code land}; null when no SHORE cell of the ship's water component touches the goal's land component.
     */
    public static @Nullable Landing nearest(SurfaceGrid water, int waterNode, SurfaceGrid land, int goalNode) {
        int goalX = land.nodeX(goalNode);
        int goalZ = land.nodeZ(goalNode);
        int goalComponent = land.component(goalNode);
        int waterComponent = water.component(waterNode);
        int radius = Math.min(MAX_RING, Math.max(land.sizeX(), land.sizeZ()));
        int bestX = 0;
        int bestZ = 0;
        int bestDir = -1;
        long bestDistance = Long.MAX_VALUE;
        for (int r = 0; r <= radius; r++) {
            if (bestDir >= 0 && (long) r * r > bestDistance) {
                break; // no cell of this ring or a later one is nearer
            }
            for (int x = goalX - r; x <= goalX + r; x++) {
                boolean edge = x == goalX - r || x == goalX + r;
                int step = edge || r == 0 ? 1 : 2 * r;
                for (int z = goalZ - r; z <= goalZ + r; z += step) {
                    int dir = landingAt(water, waterComponent, land, goalComponent, x, z);
                    if (dir >= 0) {
                        long dx = (long) x - goalX;
                        long dz = (long) z - goalZ;
                        long distance = dx * dx + dz * dz;
                        if (distance < bestDistance) {
                            bestX = x;
                            bestZ = z;
                            bestDir = dir;
                            bestDistance = distance;
                        }
                    }
                }
            }
        }
        return bestDir < 0 ? null : new Landing(bestX + Dir.dx(bestDir), bestZ + Dir.dz(bestDir), bestX, bestZ);
    }

    /** The first direction, in order, from land cell ({@code x}, {@code z}) to a usable SHORE cell, or -1. */
    private static int landingAt(
            SurfaceGrid water, int waterComponent, SurfaceGrid land, int goalComponent, int x, int z) {
        if (!land.inside(x, z)) {
            return -1;
        }
        for (int layer = 0; layer < land.count(x, z); layer++) {
            int surface = land.surface(x, z, layer);
            if (!Surface.passable(surface)
                    || Surface.kind(surface) == Surface.SHALLOW_WATER
                    || land.component(land.node(x, z, layer)) != goalComponent) {
                continue;
            }
            int floor = land.absFloor(x, z, layer);
            for (int dir = 0; dir < Dir.COUNT; dir += 2) { // the orthogonal ones
                int nx = x + Dir.dx(dir);
                int nz = z + Dir.dz(dir);
                if (!water.inside(nx, nz)) {
                    continue;
                }
                for (int w = 0; w < water.count(nx, nz); w++) {
                    if (Surface.kind(water.surface(nx, nz, w)) == Surface.SHORE
                            && Math.abs(water.absFloor(nx, nz, w) - floor) <= WaterCells.SHORE_RISE
                            && water.component(water.node(nx, nz, w)) == waterComponent) {
                        return dir;
                    }
                }
            }
        }
        return -1;
    }
}
