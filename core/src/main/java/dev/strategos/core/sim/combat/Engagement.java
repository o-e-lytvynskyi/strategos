package dev.strategos.core.sim.combat;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.order.OrderQueues;
import java.util.Arrays;

/**
 * Where melee attackers stand round their target (CMB-02.2): rings of places about the target, the first
 * {@value #GAP} blocks out from the two bodies' edges and each next {@value #RING_STEP} farther, with places
 * {@value #SPACING} blocks apart, centre to centre, so neighbours do not overlap. Places are numbered ring by ring
 * from angle 0, each ring turned half a place from the last. An attacker takes the free place of the innermost ring
 * that has one, the nearest to it there; the places taken are those of every unit attacking the same target, near or
 * still on its way, read from their orders, so nothing else needs keeping.
 */
public final class Engagement {
    public static final double GAP = 0.15;
    public static final double RING_STEP = 0.75;
    public static final double SPACING = 0.8;
    public static final int RINGS = 4;
    /** The most places round one target: the four rings' worth for the largest bodies is far below this. */
    public static final int MAX_PLACES = 128;

    private final boolean[] taken = new boolean[MAX_PLACES];

    /** The ring place {@code place} lies on, for attacker and target radii summing to {@code radii}. */
    public static int ring(int place, double radii, double body) {
        int first = 0;
        for (int k = 0; k < RINGS; k++) {
            int n = places(k, radii, body);
            if (place < first + n) {
                return k;
            }
            first += n;
        }
        return RINGS - 1;
    }

    /** How many places ring {@code k} holds, for an attacker of radius {@code body}. */
    public static int places(int k, double radii, double body) {
        double r = radii + GAP + k * RING_STEP;
        return Math.max(4, (int) Math.floor(2 * Math.PI * r / Math.max(SPACING, 2 * body)));
    }

    /** The places of all rings. */
    public static int total(double radii, double body) {
        int n = 0;
        for (int k = 0; k < RINGS; k++) {
            n += places(k, radii, body);
        }
        return Math.min(n, MAX_PLACES);
    }

    /** The X offset of place {@code place} from its target's centre. */
    public static double offsetX(int place, double radii, double body) {
        return radius(place, radii, body) * DetMath.cos(angle(place, radii, body));
    }

    /** The Z offset of place {@code place} from its target's centre. */
    public static double offsetZ(int place, double radii, double body) {
        return radius(place, radii, body) * DetMath.sin(angle(place, radii, body));
    }

    private static double radius(int place, double radii, double body) {
        return radii + GAP + ring(place, radii, body) * RING_STEP;
    }

    private static double angle(int place, double radii, double body) {
        int k = ring(place, radii, body);
        int first = 0;
        for (int j = 0; j < k; j++) {
            first += places(j, radii, body);
        }
        int n = places(k, radii, body);
        return 2 * Math.PI * ((place - first) + (k % 2) * 0.5) / n;
    }

    /** Whether (x, z) lies on a building's footprint: no attacker can stand there (QA-12). */
    private static boolean inBuilding(MatchState s, double x, double z) {
        int cx = (int) Math.floor(x);
        int cz = (int) Math.floor(z);
        return cx >= 0
                && cz >= 0
                && cx < s.config().bounds().sizeX()
                && cz < s.config().bounds().sizeZ()
                && s.footprintAt(cx, cz);
    }

    /**
     * The place unit {@code i} takes round {@code target}: the innermost ring's free place nearest to it, among those
     * the other attackers of {@code target} have not taken.
     */
    public int choose(MatchState s, int i, int target) {
        int t = Handle.index(target);
        double body = radius(s, i);
        double radii = body + radius(s, t);
        int total = total(radii, body);
        Arrays.fill(taken, 0, total, false);
        double tx = s.motion().x(t);
        double tz = s.motion().z(t);
        OrderQueues orders = s.orders();
        for (int j = 0; j < s.entities().highWater(); j++) { // attackers still on their way count too
            if (j != i
                    && s.entities().aliveAt(j)
                    && !s.garrisoned(j)
                    && OrderKind.attacks(orders.kind(j))
                    && orders.target(j) == target) {
                int place = orders.slot(j);
                if (place >= 0 && place < total) {
                    taken[place] = true;
                }
            }
        }
        double x = s.motion().x(i);
        double z = s.motion().z(i);
        // the innermost ring within the unit's reach that has a free place, the nearest there; a place further out
        // is beyond its reach (it would never strike from there), so it is the last resort
        double reach = s.stats().meleeReach(i);
        int first = 0;
        int best = -1;
        double bestCost = Double.POSITIVE_INFINITY;
        for (int k = 0; k < RINGS; k++) {
            int n = places(k, radii, body);
            if (k > 0 && GAP + k * RING_STEP > reach) {
                break; // a place that far out is beyond the unit's reach: it would never strike from there
            }
            for (int p = first; p < Math.min(first + n, total); p++) {
                if (taken[p] || inBuilding(s, tx + offsetX(p, radii, body), tz + offsetZ(p, radii, body))) {
                    continue;
                }
                double d = DetMath.length(tx + offsetX(p, radii, body) - x, tz + offsetZ(p, radii, body) - z);
                if (d < bestCost) {
                    best = p;
                    bestCost = d;
                }
            }
            first += n;
            if (best >= 0) {
                break;
            }
        }
        if (best >= 0) {
            return best;
        }
        first = 0;
        for (int k = 0; k < RINGS; k++) { // none within reach is free: the first free place further out
            int n = places(k, radii, body);
            for (int p = first; p < Math.min(first + n, total); p++) {
                if (!taken[p] && !inBuilding(s, tx + offsetX(p, radii, body), tz + offsetZ(p, radii, body))) {
                    return p;
                }
            }
            first += n;
        }
        return 0; // every place is taken: the first ring's first, behind the others
    }

    /**
     * Whether unit handle {@code target} is no longer there to fight: dead, or inside a building (BLD-16), where it
     * cannot be reached.
     */
    public static boolean gone(MatchState s, int target) {
        return !s.entities().isAlive(target) || s.garrisoned(Handle.index(target));
    }

    /** The radius of unit {@code i}'s body. */
    public static double radius(MatchState s, int i) {
        return s.templates().byIndex(s.identity().templateIndex(i)).radius();
    }

    /** How far apart the edges of units {@code i} and {@code j} are. */
    public static double gap(MatchState s, int i, int j) {
        double d = DetMath.length(
                s.motion().x(j) - s.motion().x(i), s.motion().z(j) - s.motion().z(i));
        return d - radius(s, i) - radius(s, j);
    }

    /** Distance from unit {@code i}'s edge to the nearest point of building {@code building}'s footprint. */
    public static double buildingGap(MatchState s, int i, int building) {
        Footprint at = s.footprintOf(building);
        double mx = s.motion().x(i);
        double mz = s.motion().z(i);
        double dx = Math.max(Math.max(at.anchorX() - mx, mx - (at.anchorX() + at.spanX())), 0);
        double dz = Math.max(Math.max(at.anchorZ() - mz, mz - (at.anchorZ() + at.spanZ())), 0);
        return DetMath.length(dx, dz) - radius(s, i);
    }

    /** Distance from unit {@code i}'s edge to ground coordinate ({@code x}, {@code z}). */
    public static double cellGap(MatchState s, int i, double x, double z) {
        double d = DetMath.length(x - s.motion().x(i), z - s.motion().z(i));
        return d - radius(s, i);
    }
}
