package dev.strategos.core.sim.formation;

import dev.strategos.core.protocol.FormationShape;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.SlotLayout;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.combat.Engagement;
import java.util.Arrays;
import java.util.Comparator;

/**
 * Chooses the places of a formation's members (ORD-06, ORD-08). Each unit has a class: melee, which stands in front,
 * ranged, which stands behind, and the rest (workers, healers, siege), in the middle. A class takes whole rows, the
 * block of the front class first; a box is {@link SlotLayout#width the square's side} wide, a line or flank a third of
 * its members (three ranks), and a staggered formation half its members (two ranks, alternating ranks offset laterally
 * by half a slot). A flank formation refuses the outer quarter of each rank of four or more back at 45°. Within a
 * class the units are taken greedily by their projection onto the facing, the one farthest ahead first, a row's worth
 * at a time; each row's units then take its columns by their projection across the facing, left to right, so no two of
 * a row cross. Every tie goes to the lower handle, so the result depends on the units' places and nothing else.
 */
public final class FormationLayout {
    private static final int MELEE = 0;
    private static final int OTHER = 1;
    private static final int RANGED = 2;
    private static final double SQRT2 = DetMath.sqrt(2.0);

    private FormationLayout() {}

    /**
     * Gives {@code handles} their places round {@code c}'s anchor, as the unit stand now relative to its facing, and
     * sets them on {@code c}.
     */
    public static void assign(FormationController c, MatchState s, int[] handles) {
        int n = handles.length;
        double[] ahead = new double[n];
        double[] left = new double[n];
        int[] kind = new int[n];
        double spacing = SlotLayout.MIN_SPACING;
        for (int t = 0; t < n; t++) {
            int i = Handle.index(handles[t]);
            double dx = s.motion().x(i) - c.anchorX();
            double dz = s.motion().z(i) - c.anchorZ();
            ahead[t] = dx * c.facingX() + dz * c.facingZ();
            left[t] = -dx * c.facingZ() + dz * c.facingX();
            kind[t] = s.stats().canRanged(i) ? RANGED : s.stats().canAttack(i) ? MELEE : OTHER;
            spacing = Math.max(spacing, SlotLayout.spacing(Engagement.radius(s, i)));
        }
        int width = switch (c.shape()) {
            case BOX -> SlotLayout.width(n);
            case LINE, FLANK -> Math.max(1, (n + 2) / 3);
            case STAGGERED -> Math.max(1, (n + 1) / 2);
        };
        Integer[] order = new Integer[n];
        Arrays.setAll(order, t -> t);
        Arrays.sort(
                order,
                Comparator.<Integer>comparingInt(t -> kind[t])
                        .thenComparingDouble(t -> -ahead[t])
                        .thenComparingDouble(t -> -left[t])
                        .thenComparingInt(t -> handles[t]));
        int rows = 0;
        for (int k = MELEE; k <= RANGED; k++) {
            rows += (count(kind, k) + width - 1) / width;
        }
        int[] members = new int[n];
        double[] lateral = new double[n];
        double[] forward = new double[n];
        if (c.shape() == FormationShape.FLANK) {
            assignFlank(handles, left, kind, order, width, spacing, members, lateral, forward);
        } else {
            assignRows(
                    c.shape() == FormationShape.STAGGERED,
                    handles,
                    left,
                    kind,
                    order,
                    width,
                    rows,
                    spacing,
                    members,
                    lateral,
                    forward);
        }
        c.setPlaces(members, lateral, forward);
    }

    private static void assignRows(
            boolean staggered,
            int[] handles,
            double[] left,
            int[] kind,
            Integer[] order,
            int width,
            int rows,
            double spacing,
            int[] members,
            double[] lateral,
            double[] forward) {
        int n = handles.length;
        int slot = 0;
        int row = 0;
        int at = 0;
        int prevPhase = -1;
        while (at < n) {
            int rowKind = kind[order[at]];
            int inClass = count(kind, rowKind) - classStart(kind, order, at, rowKind);
            int size = Math.min(width, inClass);
            Integer[] chunk = Arrays.copyOfRange(order, at, at + size);
            Arrays.sort(
                    chunk, Comparator.<Integer>comparingDouble(t -> -left[t]).thenComparingInt(t -> handles[t]));
            double stagger = 0;
            if (staggered) {
                int basePhase = (size & 1) == 0 ? 1 : 0;
                if (row > 0 && basePhase == prevPhase) {
                    stagger = 0.5 * spacing;
                    prevPhase = 1 - basePhase;
                } else {
                    prevPhase = basePhase;
                }
            }
            for (int column = 0; column < size; column++) {
                members[slot] = handles[chunk[column]];
                lateral[slot] = ((size - 1) / 2.0 - column) * spacing + stagger;
                forward[slot] = ((rows - 1) / 2.0 - row) * spacing;
                slot++;
            }
            row++;
            at += size;
        }
        if (staggered && n > 0) { // the half-slot shifts lean one way: centre the block across the facing again
            double minLat = lateral[0];
            double maxLat = lateral[0];
            for (int k = 1; k < n; k++) {
                minLat = Math.min(minLat, lateral[k]);
                maxLat = Math.max(maxLat, lateral[k]);
            }
            double centre = 0.5 * (minLat + maxLat);
            for (int k = 0; k < n; k++) {
                lateral[k] -= centre;
            }
        }
    }

    private static void assignFlank(
            int[] handles,
            double[] left,
            int[] kind,
            Integer[] order,
            int width,
            double spacing,
            int[] members,
            double[] lateral,
            double[] forward) {
        int n = handles.length;
        double armStep = spacing / SQRT2;
        int slot = 0;
        int row = 0;
        int at = 0;
        double baseFwd = 0;
        int prevWing = 0;
        while (at < n) {
            int rowKind = kind[order[at]];
            int inClass = count(kind, rowKind) - classStart(kind, order, at, rowKind);
            int size = Math.min(width, inClass);
            Integer[] chunk = Arrays.copyOfRange(order, at, at + size);
            Arrays.sort(
                    chunk, Comparator.<Integer>comparingDouble(t -> -left[t]).thenComparingInt(t -> handles[t]));
            int wing = size >= 4 ? size / 4 : 0;
            if (row > 0) {
                baseFwd -= (wing > 0 || prevWing > 0) ? spacing * SQRT2 : spacing;
            }
            int rowStart = slot;
            double[] fwdOffset = new double[size];
            for (int column = 0; column < size; column++) {
                members[slot] = handles[chunk[column]];
                if (column < wing) {
                    int d = wing - column;
                    lateral[slot] = ((size - 1) / 2.0 - wing) * spacing + d * armStep;
                    fwdOffset[column] = -d * armStep;
                } else if (column > size - 1 - wing) {
                    int rightEnd = size - 1 - wing;
                    int d = column - rightEnd;
                    lateral[slot] = ((size - 1) / 2.0 - rightEnd) * spacing - d * armStep;
                    fwdOffset[column] = -d * armStep;
                } else {
                    lateral[slot] = ((size - 1) / 2.0 - column) * spacing;
                }
                slot++;
            }
            // Mixed classes or varying row widths can place a shorter/wider rank under an earlier wing; push back if
            // needed.
            if (row > 0) {
                for (int q = 0; q < size; q++) {
                    double qLat = lateral[rowStart + q];
                    for (int p = 0; p < rowStart; p++) {
                        double dLat = Math.abs(qLat - lateral[p]);
                        if (dLat < spacing) {
                            double minDrop = DetMath.sqrt(spacing * spacing - dLat * dLat) + 1e-9;
                            baseFwd = Math.min(baseFwd, forward[p] - fwdOffset[q] - minDrop);
                        }
                    }
                }
            }
            for (int q = 0; q < size; q++) {
                forward[rowStart + q] = baseFwd + fwdOffset[q];
            }
            prevWing = wing;
            row++;
            at += size;
        }
        if (n > 0) {
            double minFwd = forward[0];
            double maxFwd = forward[0];
            for (int k = 1; k < n; k++) {
                minFwd = Math.min(minFwd, forward[k]);
                maxFwd = Math.max(maxFwd, forward[k]);
            }
            double center = 0.5 * (minFwd + maxFwd);
            for (int k = 0; k < n; k++) {
                forward[k] -= center;
            }
        }
    }

    private static int count(int[] kind, int k) {
        int count = 0;
        for (int v : kind) {
            if (v == k) {
                count++;
            }
        }
        return count;
    }

    /** How many units of {@code rowKind} come before position {@code at} of the sorted {@code order}. */
    private static int classStart(int[] kind, Integer[] order, int at, int rowKind) {
        int before = 0;
        for (int p = 0; p < at; p++) {
            if (kind[order[p]] == rowKind) {
                before++;
            }
        }
        return before;
    }
}
