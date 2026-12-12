package dev.strategos.core.client.build;

import dev.strategos.core.client.fog.ShroudExtract;
import dev.strategos.core.client.model.ClientMatchModel;
import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.PlacementRules;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.content.ValuePath;
import dev.strategos.core.protocol.BuildingState;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The client's side of placement (BLD-02): the match as {@link PlacementRules.World} reads it from what a client has,
 * the buildings of its {@code building_state} and the blocks of its loaded chunks ({@link Columns}), and a template's
 * {@link PlacementRules.Params} from its own copy of the set and its faction's stock. Equal inputs give the server's
 * verdict ({@code PlacementParityTest}); a client's view a tick or two behind may differ, and the server's word stands.
 */
public final class ClientPlacement {
    /** The class token of a civic centre, as the server's {@code Placing}. */
    private ClientPlacement() {}

    /** What a client reads of a column from its loaded blocks. */
    public interface Columns {
        /** The height a unit stands at, or {@link PlacementRules#NO_LAND}. */
        double floor(int x, int z);

        /** Whether a block of a node stands in the column: a log or a forage plant, by its resource entry. */
        boolean node(int x, int z);

        /**
         * The level above {@link #minY} of the top water voxel of the topmost naval cell of match-local column ({@code
         * x}, {@code z}) as the server's page builder reads one (two water blocks with room over them, PATH-14), or -1:
         * the view's own blocks through the sim's {@code WaterCells.navalTop}, which this package may not reach. A
         * view that cannot tell has none.
         */
        default int navalTop(int x, int z) {
            return -1;
        }

        /**
         * The floor in sixteenths above {@link #minY} of the dry standable block of column ({@code x}, {@code z})
         * within a block of {@code waterFloor}, as the server's {@code WaterCells.landFloor} reads it, or -1.
         */
        default int landFloor(int x, int z, int waterFloor) {
            return -1;
        }

        /** The absolute height of level 0. */
        default int minY() {
            return 0;
        }

        /** Whether the faction has explored this cell; true by default (no fog). */
        default boolean explored(int x, int z) {
            return true;
        }

        /** The owner of the column's territory tile, -1 for neutral; {@link PlacementRules#NO_GRID} by default. */
        default int territory(int x, int z) {
            return PlacementRules.NO_GRID;
        }
    }

    /**
     * Whether the client's faction has explored match-local block column ({@code x}, {@code z}): the vision grid's cells
     * are {@value ShroudExtract#CELL_BLOCKS} blocks wide, and a client with no vision grid (an observer's, or before the
     * first delta) has nothing hidden; the server checks the placement anyway.
     */
    public static boolean explored(ClientMatchModel model, int x, int z) {
        if (model.visionCellsX() <= 0 || model.visionCellsZ() <= 0) {
            return true;
        }
        return model.isExplored(
                Math.floorDiv(x, ShroudExtract.CELL_BLOCKS), Math.floorDiv(z, ShroudExtract.CELL_BLOCKS));
    }

    /**
     * The match of {@code sizeX} × {@code sizeZ} as the rules read it on a client; {@code centreClass} gives the class
     * token whose buildings are a faction's centres, from its civilisation (CIV-01).
     */
    public static PlacementRules.World world(
            TemplateSet templates,
            List<BuildingState.Entry> buildings,
            int sizeX,
            int sizeZ,
            Columns columns,
            java.util.function.IntFunction<String> centreClass) {
        BitSet taken = new BitSet(sizeX * sizeZ);
        List<PlacementRules.Centre> centres = new ArrayList<>();
        for (BuildingState.Entry e : buildings) {
            Blueprint b = e.template() < 0 ? null : templates.blueprint(e.template());
            if (b == null) {
                continue;
            }
            Footprint at = Footprint.of(b, e.x(), e.z(), e.rotation());
            for (int cell : at.columns(b)) {
                int x = cell >>> 16;
                int z = cell & 0xFFFF;
                if (x < sizeX && z < sizeZ) {
                    taken.set(x * sizeZ + z);
                }
            }
            if (templates.has(e.template())
                    && templates.byIndex(e.template()).classes().contains(centreClass.apply(e.faction()))) {
                centres.add(new PlacementRules.Centre(at, e.faction()));
            }
        }
        List<PlacementRules.Centre> civic = List.copyOf(centres);
        ShoreView shore = new ShoreView(columns, taken, sizeX, sizeZ);
        return new PlacementRules.World() {
            @Override
            public int sizeX() {
                return sizeX;
            }

            @Override
            public int sizeZ() {
                return sizeZ;
            }

            @Override
            public double floor(int x, int z) {
                return columns.floor(x, z);
            }

            @Override
            public boolean occupied(int x, int z) {
                return taken.get(x * sizeZ + z) || columns.node(x, z);
            }

            @Override
            public boolean explored(int x, int z) {
                return columns.explored(x, z);
            }

            @Override
            public double shoreFloor(int x, int z) {
                return shore.shoreFloor(x, z);
            }

            @Override
            public boolean roomyWater(int x, int z) {
                return shore.roomyWater(x, z);
            }

            @Override
            public List<PlacementRules.Centre> civicCentres() {
                return civic;
            }

            @Override
            public int territory(int x, int z) {
                return columns.territory(x, z);
            }
        };
    }

    /**
     * What template {@code template} asks, from the client's set: its values without modifiers, which the server adds,
     * and whether {@code stock}, the faction's per resource of {@code resources} in thousandths, covers its cost; a
     * client with no stock yet predicts it can pay.
     */
    public static PlacementRules.Params params(
            TemplateSet templates,
            int template,
            List<String> resources,
            @Nullable List<Long> stock,
            String centreClass) {
        UnitTemplate t = templates.byIndex(template);
        boolean affordable = true;
        if (stock != null) {
            for (int r = 0; r < resources.size() && r < stock.size(); r++) {
                long cost = Math.round(value(templates, template, "Cost/resources/" + resources.get(r)) * 1_000);
                if (cost > stock.get(r)) {
                    affordable = false;
                }
            }
        }
        boolean centre = t.classes().contains(centreClass);
        return new PlacementRules.Params(
                centre,
                value(templates, template, "Placement/spacing"),
                (int) Math.round(value(templates, template, "Placement/territory")),
                affordable,
                centre || t.classes().contains(PlacementRules.WALL_CLASS)
                        ? PlacementRules.MAX_SPREAD_LARGE
                        : PlacementRules.MAX_SPREAD,
                value(templates, template, "Placement/shore") > 0);
    }

    /** A template's value at {@code path} without modifiers, 0 for none. */
    static double value(TemplateSet templates, int template, String path) {
        ValuePath p = templates.valuePaths().byPath(path);
        double v = p == null ? Double.NaN : templates.value(template, p.id());
        return Double.isFinite(v) ? Math.max(0, v) : 0;
    }
}
