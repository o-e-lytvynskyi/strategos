package dev.strategos.core.sim.nav;

import java.util.Arrays;
import java.util.List;

/**
 * A coarse path across the first contiguous run of non-resident ({@link PageSummary}) pages on an abstract route
 * (PATH-13, CORE-09): portal {@link #points()} in order of travel from the entry node on the last resident page before
 * the run to the exit node on the first resident page after it (or the last portal node in the goal page when the goal
 * itself lies on a summary page), {@link #legCosts()} between consecutive points in {@link GridAStar} cost units, and
 * the distinct non-resident {@link #pages()} indices crossed in order of travel.
 */
@SuppressWarnings("ArrayRecordComponent")
public record CoarseStretch(List<Point> points, double[] legCosts, int[] pages) {
    /** One portal point on the stretch: grid node id, column centre (x, z), and absolute floor in 1/16 blocks. */
    public record Point(int node, double x, double z, int absFloor) {}

    public CoarseStretch {
        points = List.copyOf(points);
        legCosts = legCosts.clone();
        pages = pages.clone();
        if (points.size() < 2) {
            throw new IllegalArgumentException("coarse stretch requires at least 2 points, got " + points.size());
        }
        if (legCosts.length != points.size() - 1) {
            throw new IllegalArgumentException(
                    "expected " + (points.size() - 1) + " leg costs, got " + legCosts.length);
        }
        if (pages.length == 0) {
            throw new IllegalArgumentException("coarse stretch must cross at least one non-resident page");
        }
    }

    /** The cost of leg {@code k}, from point {@code k} to point {@code k + 1}, without copying the array. */
    public double legCost(int k) {
        return legCosts[k];
    }

    @Override
    public double[] legCosts() {
        return legCosts.clone();
    }

    @Override
    public int[] pages() {
        return pages.clone();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof CoarseStretch other
                && points.equals(other.points)
                && Arrays.equals(legCosts, other.legCosts)
                && Arrays.equals(pages, other.pages);
    }

    @Override
    public int hashCode() {
        int h = points.hashCode();
        h = 31 * h + Arrays.hashCode(legCosts);
        h = 31 * h + Arrays.hashCode(pages);
        return h;
    }

    @Override
    public String toString() {
        return "CoarseStretch[points="
                + points
                + ", legCosts="
                + Arrays.toString(legCosts)
                + ", pages="
                + Arrays.toString(pages)
                + "]";
    }
}
