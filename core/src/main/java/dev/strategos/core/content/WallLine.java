package dev.strategos.core.content;

import dev.strategos.core.shared.CoreApi;
import java.util.ArrayList;
import java.util.List;

/**
 * A line of walls (BLD-13, M9 spec §2.10), pure: the run from one cell towards another along its dominant axis (the
 * other coordinate stays the start's: a diagonal is not a staircase, the owner's wall runs straight), cut into
 * segments of {@code length} blocks from the start, the last one reaching past the end when the run is not a multiple.
 * A segment is a blueprint turned along the run (rotation 0 along X, 1 along Z), so segments touch end to end with no
 * gap and no overlap whatever the direction; each stands at its own base, the highest floor under every column of its
 * own footprint (so nothing of it is dug, and the preview's base is the placement's), and a step
 * between neighbours simply puts the next at its own height (a spread over a segment's own columns is the placement's
 * to refuse, leaving a gap). A segment's index counts from the start; the indices in {@code gates} are gates.
 *
 * <p>A wall template that sets a tower spacing (BLD-14, M14 spec §2.3) has towers at both ends of a line and every
 * spacing blocks from the start: such a segment is a tower's place, not a wall's, its corner moved back across the run
 * so the wider tower stands centred on the wall. A gate asked for at a tower's index stays a gate.
 */
@CoreApi
public final class WallLine {
    /** The value path of a wall template's segment length, in blocks; present on every template that is a wall. */
    public static final String SEGMENT = "Wall/segment";

    /** The value path of a wall template's tower spacing, in blocks; absent or 0 for a wall with no towers (palisades). */
    public static final String TOWER_SPACING = "Wall/tower";

    /** The token path of a wall template's tower template; present with {@link #TOWER_SPACING}. */
    public static final String TOWER_TEMPLATE = "Wall/towerTemplate";

    /** What a gate template's id adds to its wall template's. */
    public static final String GATE_SUFFIX = "_gate";

    private WallLine() {}

    /** The floor under a column, as {@link PlacementRules.World#floor}. */
    @FunctionalInterface
    public interface Floor {
        double at(int x, int z);
    }

    /**
     * One segment: its index along the line, the match-local corner of its footprint, its rotation (0 along X, 1 along
     * Z), the block its lowest layer stands at ({@code Integer.MIN_VALUE} without land under it), whether it is a gate
     * and whether it is a tower's place (its corner is then the tower's).
     */
    @CoreApi
    public record Segment(int index, int x, int z, int rotation, int baseY, boolean gate, boolean tower) {}

    /**
     * How many segments the run from (x1, z1) to (x2, z2) needs for {@code length}-block segments, at least one,
     * counted in {@code long} so no pair of coordinates wraps and capped at {@link Integer#MAX_VALUE}; 0 for a length
     * below 1.
     */
    public static int count(int x1, int z1, int x2, int z2, int length) {
        if (length < 1) {
            return 0;
        }
        long run = Math.max(Math.abs((long) x2 - x1), Math.abs((long) z2 - z1)) + 1;
        return (int) Math.min(Integer.MAX_VALUE, (run + length - 1) / length);
    }

    /** The segments of the run, in order, with no towers, each a single row thick; none for a length below 1. */
    public static List<Segment> of(int x1, int z1, int x2, int z2, int length, List<Integer> gates, Floor floor) {
        return of(x1, z1, x2, z2, length, gates, 0, 0, 1, 1, floor);
    }

    /**
     * The segments of the run, in order; none for a length below 1. A segment is {@code wallDepth} rows thick across
     * the run, from the run's row. With {@code towerSpacing} above 0 the first and last segments and every one whose
     * start is a multiple of {@code towerSpacing} blocks from the run's start are towers' places (but gates, when
     * asked, and not the one next to an end tower, so no two interior towers touch), a tower {@code towerDepth} rows
     * across with its corner {@code towerShift} blocks back across the run. Each piece's {@code baseY} is read over
     * every column of its own footprint, as the placement does.
     */
    public static List<Segment> of(
            int x1,
            int z1,
            int x2,
            int z2,
            int length,
            List<Integer> gates,
            int towerSpacing,
            int towerShift,
            int wallDepth,
            int towerDepth,
            Floor floor) {
        List<Segment> out = new ArrayList<>();
        if (length < 1) {
            return out;
        }
        boolean alongX = Math.abs(x2 - x1) >= Math.abs(z2 - z1);
        int step = (alongX ? x2 >= x1 : z2 >= z1) ? 1 : -1;
        int n = count(x1, z1, x2, z2, length);
        for (int k = 0; k < n; k++) {
            int from = (alongX ? x1 : z1) + step * k * length; // the segment's first column along the run
            int low = step > 0 ? from : from - length + 1; // its lowest column: the footprint's corner
            boolean gate = gates.contains(k);
            boolean tower = !gate
                    && towerSpacing > 0
                    && (k == 0 || k == n - 1 || (k != 1 && k != n - 2 && (long) k * length % towerSpacing == 0));
            int across = alongX ? z1 : x1; // the run's row, the footprint's first across
            int rows = tower ? towerDepth : wallDepth;
            int first = tower ? across - towerShift : across;
            double f = Double.NaN; // the highest floor under the piece's own columns, so nothing of it is ever dug
            for (int c = low; c < low + length; c++) {
                for (int r = first; r < first + rows; r++) {
                    double at = alongX ? floor.at(c, r) : floor.at(r, c);
                    if (!Double.isNaN(at) && (Double.isNaN(f) || at > f)) {
                        f = at;
                    }
                }
            }
            int baseY = Double.isNaN(f) ? Integer.MIN_VALUE : (int) Math.round(f) - 1;
            out.add(new Segment(k, alongX ? low : first, alongX ? first : low, alongX ? 0 : 1, baseY, gate, tower));
        }
        return out;
    }
}
