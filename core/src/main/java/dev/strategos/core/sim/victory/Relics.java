package dev.strategos.core.sim.victory;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.RelicRules;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.Placing;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import java.util.ArrayList;
import java.util.List;

/**
 * What happens to relics (MATCH-10, M14 T12), on top of {@link RelicStore}: infantry take one off the ground, a
 * carrier's death drops it where it fell, a carrier going into a building of its own faction leaves it there, and a
 * building's fall drops what it held on its footprint's middle cell. A captured building keeps its relics, which are
 * its new owner's. Nothing here runs in a match without relics.
 */
public final class Relics {
    /** How far from a relic's cell centre a unit may stand and still take it, in blocks. */
    public static final double REACH = 2.5;

    /** How far above or below a relic's floor a unit may stand and still take it: a relic on a wall's top is not taken from below. */
    public static final double REACH_Y = 1.5;

    private Relics() {}

    /** Where a relic is for a view: its kind, the unit's or building's handle (or 0), and the world position to draw. */
    @CoreApi
    public record View(int id, int kind, int holder, double x, double y, double z) {}

    /**
     * Places a match's relics: one on each of {@code cells} ({@code {x, z}} pairs) that is land, and {@code seeded} more
     * where the match's seed puts them ({@link RelicPlacement}); how many were placed.
     */
    public static int place(MatchState s, List<int[]> cells, int seeded) {
        return RelicPlacement.place(s, cells, seeded);
    }

    /** Whether unit {@code index} may carry a relic: it is of the {@value RelicRules#CARRIER_CLASS} class. */
    public static boolean mayCarry(MatchState s, int index) {
        return s.stats().classes(index).contains(RelicRules.CARRIER_CLASS);
    }

    /**
     * Unit {@code handle} takes relic {@code id} off the ground when it stands within {@link #REACH} of its cell; false,
     * and nothing changes, when it cannot: the relic is not on the ground, the unit carries one or is no carrier, or it
     * is too far, across the ground ({@link #REACH}) or up and down ({@link #REACH_Y}).
     */
    public static boolean pickUp(MatchState s, int handle, int id) {
        RelicStore relics = s.play().relics();
        if (id < 0 || id >= relics.count() || relics.kind(id) != RelicStore.GROUND) {
            return false;
        }
        int i = Handle.index(handle);
        if (!s.entities().isAlive(handle) || !mayCarry(s, i) || relics.carriedBy(handle) >= 0) {
            return false;
        }
        double dx = s.motion().x(i) - (relics.a(id) + 0.5);
        double dz = s.motion().z(i) - (relics.c(id) + 0.5);
        if (DetMath.length(dx, dz) > REACH || Math.abs(s.motion().y(i) - relics.b(id)) > REACH_Y) {
            return false;
        }
        relics.pick(id, handle);
        return true;
    }

    /** A unit is being removed: the relic it carries lies where it stood. */
    public static void onUnitRemoved(MatchState s, int handle) {
        RelicStore relics = s.play().relics();
        int id = relics.carriedBy(handle);
        if (id < 0) {
            return;
        }
        int i = Handle.index(handle);
        int x = (int) Math.floor(s.motion().x(i));
        int z = (int) Math.floor(s.motion().z(i));
        relics.drop(id, x, standY(s, x, s.motion().y(i), z), z);
    }

    /**
     * A building falls and its blocks are gone: every relic lying on its footprint's columns above its floor (the
     * wall-top a carrier died on) comes down to {@code floorY}, the floor its foundation leaves.
     */
    public static void onBuildingFallen(MatchState s, Footprint at, Blueprint b, int floorY) {
        RelicStore relics = s.play().relics();
        for (int id = 0; id < relics.count(); id++) {
            if (relics.kind(id) != RelicStore.GROUND || relics.b(id) <= floorY) {
                continue;
            }
            int x = relics.a(id);
            int z = relics.c(id);
            if (x < at.anchorX()
                    || x >= at.anchorX() + at.spanX()
                    || z < at.anchorZ()
                    || z >= at.anchorZ() + at.spanZ()) {
                continue;
            }
            for (int cell : at.columns(b)) {
                if ((cell >>> 16) == x && (cell & 0xFFFF) == z) {
                    relics.drop(id, x, floorY, z);
                    break;
                }
            }
        }
    }

    /**
     * The floor, in whole blocks, that a unit at height {@code y} in column ({@code x}, {@code z}) stands on: the floor
     * of the column's passable surface nearest to {@code y}, or {@code y} itself where the column has none.
     */
    private static int standY(MatchState s, int x, double y, int z) {
        SurfaceGrid grid = s.surfaces();
        int raw = (int) Math.floor(y);
        if (grid.version() == 0 || !grid.inside(x, z)) {
            return raw;
        }
        double minY = s.config().bounds().minY();
        double best = Double.NaN;
        for (int layer = 0; layer < grid.count(x, z); layer++) {
            if (Surface.passable(grid.surface(x, z, layer))) {
                double floor = minY + grid.absFloor(x, z, layer) / 16.0;
                if (Double.isNaN(best) || Math.abs(floor - y) < Math.abs(best - y)) {
                    best = floor;
                }
            }
        }
        return Double.isNaN(best) ? raw : (int) Math.floor(best);
    }

    /** Unit {@code handle} has gone into building {@code building}: a relic it carries stays there when it is its faction's. */
    public static void onGarrisoned(MatchState s, int handle, int building) {
        RelicStore relics = s.play().relics();
        int id = relics.carriedBy(handle);
        if (id >= 0 && s.buildings().faction(building) == s.identity().faction(Handle.index(handle))) {
            relics.deposit(id, building);
        }
    }

    /** Building {@code handle} is about to fall: what it holds lies on the middle cell of its footprint, on its floor. */
    public static void onBuildingDestroyed(MatchState s, int handle) {
        Footprint at = s.footprintOf(handle);
        s.play()
                .relics()
                .dropHeldIn(
                        handle,
                        at.anchorX() + at.spanX() / 2,
                        s.buildings().baseY(handle) + 1,
                        at.anchorZ() + at.spanZ() / 2);
    }

    /** Every relic with the world position to draw it at: a cell's centre, over its carrier, or on top of its building. */
    public static List<View> views(MatchState s) {
        RelicStore relics = s.play().relics();
        List<View> out = new ArrayList<>(relics.count());
        for (int id = 0; id < relics.count(); id++) {
            int a = relics.a(id);
            switch (relics.kind(id)) {
                case RelicStore.GROUND ->
                    out.add(new View(id, RelicStore.GROUND, 0, a + 0.5, relics.b(id), relics.c(id) + 0.5));
                case RelicStore.CARRIED -> {
                    int i = Handle.index(a);
                    out.add(new View(
                            id,
                            RelicStore.CARRIED,
                            a,
                            s.motion().x(i),
                            s.motion().y(i),
                            s.motion().z(i)));
                }
                default -> {
                    Footprint at = s.footprintOf(a);
                    BuildingStore b = s.buildings();
                    out.add(new View(
                            id,
                            RelicStore.HELD,
                            a,
                            at.anchorX() + at.spanX() / 2.0,
                            b.baseY(a) + s.blueprintOf(a).sizeY(),
                            at.anchorZ() + at.spanZ() / 2.0));
                }
            }
        }
        return out;
    }

    /** The floor a relic placed on column ({@code x}, {@code z}) stands on, or NaN where there is no land. */
    static double floor(MatchState s, int x, int z) {
        SurfaceGrid grid = s.surfaces();
        MatchBounds bounds = s.config().bounds();
        return Placing.standFloor(grid, bounds, x, z);
    }
}
