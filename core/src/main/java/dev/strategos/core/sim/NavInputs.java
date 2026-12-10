package dev.strategos.core.sim;

import dev.strategos.core.sim.nav.FootprintOverlay;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.nav.TerrainEdits;
import java.util.function.Supplier;

/** The infantry-side state the derived grids ({@link LargeNavigation}, {@link WaterNavigation}) rebuild from. */
final class NavInputs implements LargeNavigation.Inputs {
    private final Supplier<SurfaceGrid> infantry;
    private final byte[][] slices;
    private final TerrainEdits edits;
    private final FootprintOverlay footprints;

    NavInputs(Supplier<SurfaceGrid> infantry, byte[][] slices, TerrainEdits edits, FootprintOverlay footprints) {
        this.infantry = infantry;
        this.slices = slices;
        this.edits = edits;
        this.footprints = footprints;
    }

    @Override
    public SurfaceGrid infantry() {
        return infantry.get();
    }

    @Override
    public byte[][] slices() {
        return slices;
    }

    @Override
    public TerrainEdits edits() {
        return edits;
    }

    @Override
    public FootprintOverlay footprints() {
        return footprints;
    }
}
