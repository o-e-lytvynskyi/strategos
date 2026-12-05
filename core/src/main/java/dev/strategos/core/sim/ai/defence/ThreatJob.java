package dev.strategos.core.sim.ai.defence;

import dev.strategos.core.shared.DetMath;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.ScoutKnowledge;
import dev.strategos.core.sim.ai.board.Threat;
import dev.strategos.core.sim.build.BuildingView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The threats of a think (M11 AI-13, §2.6): the seen enemy units, fog-fair, clustered by single linkage within {@value
 * #LINK} blocks, each cluster that stands in our land, at one of our buildings or in an ally's land a {@link Threat}.
 * A pure function of the view, run whole every think and charged by the units listed ({@link AiBudget#listing}); it
 * saves no cursor, so a threat is always current. The cost is linear in the units: a {@value #LINK}-block grid bins
 * them, a union-find joins the bins' neighbours, and our buildings are binned by {@value #NEAR_BUILDING} blocks.
 */
final class ThreatJob {
    /** Blocks within which two enemy units are one cluster. */
    static final double LINK = 16;

    /** Blocks from one of our buildings within which a cluster is at our door. */
    static final double NEAR_BUILDING = 32;

    private ThreatJob() {}

    /** The threats in {@code view}, strongest first (then by x, z and first member); empty when none or the think's budget is spent. */
    static List<Threat> run(AiView view, AiBudget budget) {
        List<ScoutKnowledge.Target> seen = new ArrayList<>(view.enemyUnits());
        if (seen.isEmpty() || !budget.spend(AiBudget.listing(seen.size()))) {
            return List.of();
        }
        seen.sort(Comparator.comparingInt(ScoutKnowledge.Target::handle));
        int n = seen.size();
        int[] root = cluster(seen);
        TreeMap<Integer, List<Integer>> groups = new TreeMap<>();
        for (int i = 0; i < n; i++) {
            groups.computeIfAbsent(find(root, i), k -> new ArrayList<>()).add(i);
        }
        Map<Long, List<double[]>> ours = ownBuildings(view);
        List<Threat> out = new ArrayList<>();
        for (List<Integer> group : groups.values()) {
            Threat t = threat(view, seen, group, ours);
            if (t != null) {
                out.add(t);
            }
        }
        out.sort(Comparator.<Threat>comparingLong(Threat::strength)
                .reversed()
                .thenComparingInt(Threat::x)
                .thenComparingInt(Threat::z)
                .thenComparingInt(t -> t.members().get(0)));
        return out;
    }

    /** The cluster of each unit, as the lowest index in it, by single linkage within {@link #LINK}. */
    private static int[] cluster(List<ScoutKnowledge.Target> seen) {
        int n = seen.size();
        int[] root = new int[n];
        Map<Long, List<Integer>> bins = new TreeMap<>();
        for (int i = 0; i < n; i++) {
            root[i] = i;
            bins.computeIfAbsent(
                            key(cell(seen.get(i).x(), LINK), cell(seen.get(i).z(), LINK)), k -> new ArrayList<>())
                    .add(i);
        }
        for (int i = 0; i < n; i++) {
            ScoutKnowledge.Target a = seen.get(i);
            int bx = cell(a.x(), LINK);
            int bz = cell(a.z(), LINK);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    List<Integer> bin = bins.get(key(bx + dx, bz + dz));
                    for (int j = 0; bin != null && j < bin.size(); j++) {
                        int other = bin.get(j);
                        if (other > i
                                && find(root, other) != find(root, i)
                                && DetMath.length(
                                                seen.get(other).x() - a.x(),
                                                seen.get(other).z() - a.z())
                                        <= LINK) {
                            join(root, i, other);
                        }
                    }
                }
            }
        }
        return root;
    }

    private static @org.jspecify.annotations.Nullable Threat threat(
            AiView view, List<ScoutKnowledge.Target> seen, List<Integer> group, Map<Long, List<double[]>> ours) {
        boolean home = false;
        boolean allied = false;
        double sx = 0;
        double sz = 0;
        double strength = 0;
        int soldiers = 0;
        List<Integer> members = new ArrayList<>(group.size());
        for (int i : group) { // ascending index is ascending handle
            ScoutKnowledge.Target e = seen.get(i);
            int owner = view.territoryOwner((int) Math.floor(e.x()), (int) Math.floor(e.z()));
            if (owner == view.faction() || atOurBuilding(ours, e.x(), e.z())) {
                home = true;
            } else if (owner >= 0 && !view.hostileFaction(owner)) {
                allied = true;
            }
            sx += e.x();
            sz += e.z();
            strength += view.worth(e) * view.health(e);
            soldiers += view.role(e) != AiView.ROLE_NONE ? 1 : 0;
            members.add(e.handle());
        }
        if (!home && !allied) {
            return null;
        }
        int size = group.size();
        return new Threat(
                (int) Math.round(sx / size),
                (int) Math.round(sz / size),
                Math.round(strength * 1_000),
                soldiers,
                members,
                !home);
    }

    /** Our buildings' middles by {@value #NEAR_BUILDING}-block cell. */
    private static Map<Long, List<double[]>> ownBuildings(AiView view) {
        Map<Long, List<double[]>> bins = new TreeMap<>();
        for (BuildingView b : view.buildings()) {
            double x = b.footprint().anchorX() + b.footprint().spanX() / 2.0;
            double z = b.footprint().anchorZ() + b.footprint().spanZ() / 2.0;
            bins.computeIfAbsent(key(cell(x, NEAR_BUILDING), cell(z, NEAR_BUILDING)), k -> new ArrayList<>())
                    .add(new double[] {x, z});
        }
        return bins;
    }

    private static boolean atOurBuilding(Map<Long, List<double[]>> ours, double x, double z) {
        int bx = cell(x, NEAR_BUILDING);
        int bz = cell(z, NEAR_BUILDING);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                List<double[]> bin = ours.get(key(bx + dx, bz + dz));
                for (int k = 0; bin != null && k < bin.size(); k++) {
                    if (DetMath.length(bin.get(k)[0] - x, bin.get(k)[1] - z) <= NEAR_BUILDING) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static int cell(double v, double size) {
        return (int) Math.floor(v / size);
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFF_FFFFL);
    }

    private static int find(int[] root, int i) {
        int r = i;
        while (root[r] != r) {
            r = root[r];
        }
        for (int k = i; root[k] != r; ) { // path compression
            int next = root[k];
            root[k] = r;
            k = next;
        }
        return r;
    }

    /** Joins the clusters of {@code a} and {@code b} under the lower of their roots. */
    private static void join(int[] root, int a, int b) {
        int ra = find(root, a);
        int rb = find(root, b);
        if (ra < rb) {
            root[rb] = ra;
        } else if (rb < ra) {
            root[ra] = rb;
        }
    }
}
