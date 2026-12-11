package dev.strategos.core.sim.build;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.nav.SurfaceGrid;

/**
 * The walkable tops of finished stone walls (BLD-14, M14 spec §2.3): a building whose template has {@code Wall/top}
 * (layers above its base layer, which is the ground's top block: 4 for a stone wall, whose top is then the top of its
 * last layer, 3 above the floor units stand on) gives infantry a surface that high over each of its wall columns, laid in
 * the footprint overlay when it is finished (or restored) and taken away when it falls. Its ground columns stay
 * blocked, so only a tower's stair leads up: a template with {@code Wall/stair} is a tower, whose middle two rows (the
 * wall's, centred on the tower) carry the top except at the two stair cells {@code (door, low)} and
 * {@code (door + 1, low)}; those carry only their step ({@code base + 2}, {@code base + 3}), and the doorway
 * {@code (door, 0)} carries {@code base + 1}, so no column holds two surfaces and the stair links both ways between the
 * ground and the top by the ordinary rule for a step of a block. Gates carry the top too, so a wall walk is
 * continuous.
 */
public final class WallTops {
    /** The height of a building's walkable top over its base layer, in blocks; absent or 0 for a building with none. */
    public static final String TOP = "Wall/top";

    /** Present (above 0) on a tower: the stair that joins the ground to the top. */
    public static final String STAIR = "Wall/stair";

    /** The steps below a 4-block top, one block each. */
    private static final int STEPS = 3;

    private WallTops() {}

    /** Whether template {@code template} for {@code faction} carries a walkable top ({@code Wall/top > 0}). */
    public static boolean hasTop(MatchState s, int template, int faction) {
        int p = s.stats().path(TOP);
        double v = p < 0 ? Double.NaN : s.stats().blockValue(template, faction, p);
        return Double.isFinite(v) && v > 0;
    }

    /** Whether every footprint column of {@code b} at {@code at} stands on the same ground floor (± 0 rise); a non-resident page is treated as flat. */
    public static boolean isFlat(MatchState s, Blueprint b, Footprint at) {
        SurfaceGrid grid = s.surfaces();
        if (grid.version() == 0) {
            return true;
        }
        MatchBounds bounds = s.config().bounds();
        double first = Double.NaN;
        for (int cell : at.columns(b)) {
            int x = cell >>> 16;
            int z = cell & 0xFFFF;
            if (!grid.resident(x >> 4, z >> 4)) {
                continue;
            }
            double f = Placing.floor(grid, bounds, x, z);
            if (Double.isNaN(f)) {
                return false;
            }
            if (Double.isNaN(first)) {
                first = f;
            } else if (Math.abs(f - first) > 1e-6) {
                return false;
            }
        }
        return true;
    }

    /** Marks building {@code handle} as sloped if it has a walkable top template on non-flat ground. */
    public static void checkFlat(MatchState s, int handle, int template, int faction, Blueprint b, Footprint at) {
        if (hasTop(s, template, faction) && !isFlat(s, b, at)) {
            s.buildings().setSloped(handle, true);
        }
    }

    /** Building {@code handle} is finished: its tops are laid ({@code restored}: before the pages are published). */
    public static void raise(MatchState s, int handle, boolean restored) {
        each(s, handle, (x, z, y) -> s.raiseTop(x, z, y, restored));
    }

    /** Building {@code handle} falls: its tops are taken away. */
    public static void lower(MatchState s, int handle) {
        each(s, handle, s::lowerTop);
    }

    @FunctionalInterface
    private interface Cell {
        void at(int x, int z, int y);
    }

    private static void each(MatchState s, int handle, Cell cell) {
        if (s.buildings().sloped(handle)) {
            return; // sloped walls keep no walkable top (M14 §6 risk row)
        }
        int top = (int) WallGates.value(s, handle, TOP);
        if (top <= 0) {
            return;
        }
        boolean tower = WallGates.value(s, handle, STAIR) > 0;
        Blueprint b = s.blueprintOf(handle);
        Footprint at = s.footprintOf(handle);
        int base = s.buildings().baseY(handle) - s.config().bounds().minY();
        int low = tower ? b.sizeZ() / 2 - 1 : 0; // the wall's rows across a tower, every row of a wall
        int high = tower ? b.sizeZ() / 2 : b.sizeZ() - 1;
        boolean stair = tower && top == STEPS + 1;
        int door = b.sizeX() / 2 - 1;
        for (int x = 0; x < b.sizeX(); x++) {
            for (int z = low; z <= high; z++) {
                if (stair && z == low && (x == door || x == door + 1)) {
                    continue;
                }
                if (b.covers(x, z)) {
                    cell.at(at.worldX(x, z), at.worldZ(x, z), base + top);
                }
            }
        }
        if (stair) { // the doorway, then the shaft's two stair cells, one surface each
            cell.at(at.worldX(door, 0), at.worldZ(door, 0), base + 1);
            cell.at(at.worldX(door, low), at.worldZ(door, low), base + 2);
            cell.at(at.worldX(door + 1, low), at.worldZ(door + 1, low), base + 3);
        }
    }
}
