package dev.strategos.core.sim.ai.hq;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiJob;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.Base;
import dev.strategos.core.sim.ai.Placement;
import dev.strategos.core.sim.ai.ScoutKnowledge;
import dev.strategos.core.sim.ai.SiteFinder;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.civ.AiHint;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.nav.MaterialKind;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Where the next civic centre goes (M11 AI-11, §2.5): a search in steps over the places {@link
 * dev.strategos.core.sim.ai.SiteJob#neutral}'s sampling lists (a stride of {@value SiteFinder#CENTRE_STRIDE} blocks,
 * {@value SiteFinder#CENTRE_SPACING} to {@value SiteFinder#CENTRE_REACH} blocks from an own centre, here from any of
 * them and not nearer than the spacing to any), each scored and the best kept.
 *
 * <p>A place counts when its middle is on no one's land and the ground's rules take a centre there (the probe, priced
 * as in T7). Its score is what lies within the economy's reach ({@link Base#REACH}) of it: the live nodes of the
 * script's ratio that the faction has explored (AI-18: a deposit in the fog is not known), each worth its resource's weight (the ratio's share, tripled for a resource the stock is short of)
 * and its amount (at most {@value #NODE_CAP} units), scaled to the weights' total (read from {@link Grid}'s cell sums, so the cost of a place does not grow with the nodes); less {@value #PER_BLOCK} a block
 * from the nearest own centre; less the threat, {@value #PER_BUILDING} for each known enemy building and {@value
 * #PER_UNIT} for each enemy unit seen within {@value #THREAT} blocks (what the fog shows: the view only). Equal scores
 * go to the lower corner, x then z.
 *
 * <p>The cursor packs the next candidate (12 bits), the best so far's candidate plus one (12), the places scored (11)
 * and the best score offset to a non-negative (29). The candidate list is geometry and the centres, so an index means
 * the same place on every think; a search of other centres is another search by key. The weights and the threat are
 * read afresh each advance, so a score kept from an earlier think is of the view it was read in.
 */
public final class ExpansionJob implements AiJob {
    public static final int KIND = 6;

    /** The most places scored: the stride's ring holds about 1,300 on an open map, and the nearest are met first. */
    static final int LOOKS = 1_500;

    static final int NODE_CAP = 400;
    static final int PER_BLOCK = 10;
    static final int PER_BUILDING = 1_500;
    static final int PER_UNIT = 400;
    static final double THREAT = 64;

    /** The side of the cells the nodes are binned in, in blocks. */
    static final int CELL = 16;

    /** The units a place's worth costs to read: about 17 rows of cells, two reads each, at 8 reads a unit. */
    static final int AREA_COST = 5;

    /**
     * The most one look costs, apart from the threats it is scored against: the screening, the worth of the area and a
     * placement probe. A search is at most {@value #LOOKS} looks, so its work is at most {@value #LOOKS} of these and
     * the binning of each advance; at the allowance ({@link AiJob#STEP_ALLOWANCE}) that is under 15 thinks whatever the
     * density of nodes (ten with a few threats in sight), and in practice far fewer, as a place that cannot beat the
     * best is not probed.
     */
    static final int LOOK_COST = AiBudget.SCREEN + AREA_COST + AiBudget.PROBE;

    /** A resource under this stock, in thousandths, is short. */
    static final long SHORT = 100_000;

    private static final int INDEX_BITS = 12;
    private static final int LOOK_BITS = 11;
    private static final int SCORE_BITS = 29;
    private static final long SCORE_ZERO = 1L << (SCORE_BITS - 1);

    private final TemplateId centre;
    private final List<double[]> centres;
    private final Map<String, Integer> ratio;

    /** A search for {@code centre} from the own centres' middles, scoring by {@code ratio}'s resources. */
    ExpansionJob(TemplateId centre, List<double[]> centres, Map<String, Integer> ratio) {
        this.centre = centre;
        this.centres = List.copyOf(centres);
        this.ratio = ratio;
    }

    /** The search a think of {@code view} asks for: from every finished own centre. */
    static ExpansionJob of(AiView view, TemplateId centre, Map<String, Integer> ratio) {
        List<double[]> middles = new ArrayList<>();
        for (BuildingView b : view.buildings()) {
            if (b.state() == 2 && view.isCentre(b)) {
                Footprint f = b.footprint();
                middles.add(new double[] {f.anchorX() + f.spanX() / 2.0, f.anchorZ() + f.spanZ() / 2.0});
            }
        }
        return new ExpansionJob(centre, middles, ratio);
    }

    @Override
    public int kind() {
        return KIND;
    }

    @Override
    public long key() {
        long h = Hasher.mix(Hasher.start(KIND), centre.value().hashCode());
        for (double[] c : centres) {
            h = Hasher.mix(h, ((long) Math.floor(c[0]) << 20) ^ (long) Math.floor(c[1]));
        }
        return Hasher.finish(h);
    }

    /** Runs to its end, as far as the budget allows: for tests; a think takes the steps of {@link AiJob#drive}. */
    Step complete(AiView view, AiBudget budget) {
        return advance(view, budget, 0, Integer.MAX_VALUE);
    }

    @Override
    public Step advance(AiView view, AiBudget budget, long cursor, int allowance) {
        UnitTemplate t = view.templates().byId(centre);
        Blueprint bp = t == null ? null : view.templates().blueprint(t.netIndex());
        if (bp == null || centres.isEmpty()) {
            return Step.none();
        }
        Footprint probe = Footprint.of(bp, 0, 0, 0);
        long[] candidates = candidates(view, probe);
        int start = budget.spent();
        if (!budget.spend(AiBudget.listing(candidates.length))) {
            return Step.pending(cursor);
        }
        List<NodeView> nodes = view.nodes();
        List<BuildingView> enemies = view.enemyBuildings();
        List<ScoutKnowledge.Target> seen = view.enemyUnits();
        double[] weights = weights(view);
        double total = 0;
        for (double w : weights) {
            total += w;
        }
        Grid grid = grid(view, nodes, weights);
        int threats = AiBudget.listing(enemies.size() + seen.size());
        if (!budget.spend(AiBudget.listing(nodes.size()) + AiBudget.listing(grid.cells()))) {
            return Step.pending(cursor); // binning the nodes once an advance: a read each, not a walk per place
        }
        int next = (int) (cursor >>> (64 - INDEX_BITS));
        int best = (int) ((cursor >>> (64 - 2 * INDEX_BITS)) & ((1 << INDEX_BITS) - 1)) - 1;
        int looks = (int) ((cursor >>> SCORE_BITS) & ((1 << LOOK_BITS) - 1));
        long bestScore = (cursor & ((1L << SCORE_BITS) - 1)) - SCORE_ZERO;
        boolean needsSight = !view.needs(AiHint.NEEDS_BUILDERS);
        if (needsSight && best >= 0) {
            int x = (int) (candidates[best] >>> 20) & 0xFFFFF;
            int z = (int) candidates[best] & 0xFFFFF;
            if (!Placement.footprintVisible(view, bp, x, z, 0)) {
                best = -1; // the best candidate from an earlier think can fall back into fog
            }
        }
        for (; next < candidates.length; next++) {
            if (looks == LOOKS) {
                break;
            }
            int cost = LOOK_COST + threats; // the dearest look: screened, scored, probed
            if (budget.spent() - start + cost > allowance || budget.cap() - budget.spent() < cost) {
                return Step.pending(pack(next, best, looks, bestScore));
            }
            budget.spend(AiBudget.SCREEN);
            int x = (int) (candidates[next] >>> 20) & 0xFFFFF;
            int z = (int) candidates[next] & 0xFFFFF;
            if (view.territoryOwner(x + probe.spanX() / 2, z + probe.spanZ() / 2) != -1) {
                continue; // on someone's land: not a look
            }
            if (needsSight && !Placement.footprintVisible(view, bp, x, z, 0)) {
                continue;
            }
            looks++;
            budget.spend(AREA_COST + threats);
            double mx = x + probe.spanX() / 2.0;
            double mz = z + probe.spanZ() / 2.0;
            long score = score(grid, mx, mz, enemies, seen, total);
            boolean beats = best < 0
                    || score > bestScore
                    || (score == bestScore && packed(candidates[next]) < packed(candidates[best]));
            if (beats && view.placementRefusal(centre, x, z) == null) { // charged by the view: AiBudget.PROBE
                best = next; // a place that cannot win is not probed: the best placeable is the same
                bestScore = score;
            }
        }
        if (best < 0) {
            return Step.none();
        }
        return Step.found((int) (candidates[best] >>> 20) & 0xFFFFF, (int) candidates[best] & 0xFFFFF);
    }

    /** The score of the place whose middle is ({@code mx}, {@code mz}) as the search computes it, for tests. */
    long scoreAt(AiView view, double mx, double mz) {
        double[] weights = weights(view);
        double total = 0;
        for (double w : weights) {
            total += w;
        }
        return score(grid(view, view.nodes(), weights), mx, mz, view.enemyBuildings(), view.enemyUnits(), total);
    }

    private static long packed(long candidate) {
        return candidate & ((1L << 40) - 1);
    }

    private static long pack(int next, int best, int looks, long score) {
        long clamped = Math.max(-SCORE_ZERO, Math.min(SCORE_ZERO - 1, score)) + SCORE_ZERO;
        return ((long) next << (64 - INDEX_BITS))
                | ((long) (best + 1) << (64 - 2 * INDEX_BITS))
                | ((long) looks << SCORE_BITS)
                | clamped;
    }

    /** The weight of each of the match's resources: its share of the ratio, tripled while the stock is short of it. */
    private double[] weights(AiView view) {
        List<String> resources = view.resources();
        double[] w = new double[resources.size()];
        for (int r = 0; r < w.length; r++) {
            Integer share = ratio.get(resources.get(r));
            if (share != null && share > 0) {
                w[r] = view.stock(resources.get(r)) < SHORT ? 3.0 * share : share;
            }
        }
        return w;
    }

    private long score(
            Grid grid,
            double mx,
            double mz,
            List<BuildingView> enemies,
            List<ScoutKnowledge.Target> seen,
            double total) {
        double worth = grid.within(mx, mz);
        double home = nearestCentre(mx, mz);
        long threat = 0;
        for (BuildingView b : enemies) {
            Footprint f = b.footprint();
            if (DetMath.length(f.anchorX() + f.spanX() / 2.0 - mx, f.anchorZ() + f.spanZ() / 2.0 - mz) <= THREAT) {
                threat += PER_BUILDING;
            }
        }
        for (ScoutKnowledge.Target u : seen) {
            if (DetMath.length(u.x() - mx, u.z() - mz) <= THREAT) {
                threat += PER_UNIT;
            }
        }
        long value = total > 0 ? Math.round(worth / total) : 0;
        return value - Math.round(PER_BLOCK * home) - threat;
    }

    /**
     * The worth of the nodes the economy could use, binned in {@value #CELL}-block cells over the ground the search can
     * reach, with a running sum along each row of cells: the worth within {@link Base#REACH} of a place is then one
     * difference a row of cells ({@value #AREA_COST} units), however many nodes stand there. A cell counts when its
     * middle is within the reach (the circle is cut at cell edges), so the score is a heuristic to within a cell.
     */
    private final class Grid {
        private final int minX;
        private final int minZ;
        private final int cols;
        private final int rows;
        private final double[] sums; // rows x (cols + 1): the worth of the cells before each, along x

        Grid(AiView view, List<NodeView> nodes, double[] weights) {
            int reach = (int) Math.ceil(SiteFinder.CENTRE_REACH + Base.REACH);
            double lowX = Double.POSITIVE_INFINITY;
            double lowZ = Double.POSITIVE_INFINITY;
            double highX = Double.NEGATIVE_INFINITY;
            double highZ = Double.NEGATIVE_INFINITY;
            for (double[] c : centres) {
                lowX = Math.min(lowX, c[0]);
                lowZ = Math.min(lowZ, c[1]);
                highX = Math.max(highX, c[0]);
                highZ = Math.max(highZ, c[1]);
            }
            minX = Math.max(0, (int) Math.floor(lowX) - reach);
            minZ = Math.max(0, (int) Math.floor(lowZ) - reach);
            int maxX = Math.min(view.bounds().sizeX(), (int) Math.ceil(highX) + reach);
            int maxZ = Math.min(view.bounds().sizeZ(), (int) Math.ceil(highZ) + reach);
            cols = Math.max(1, (maxX - minX) / CELL + 1);
            rows = Math.max(1, (maxZ - minZ) / CELL + 1);
            double[] cells = new double[rows * cols];
            List<String> resources = view.resources();
            for (NodeView n : nodes) {
                int cx = (int) Math.floor((n.anchorX() - minX) / CELL);
                int cz = (int) Math.floor((n.anchorZ() - minZ) / CELL);
                if (n.amount() <= 0
                        || n.kind() == MaterialKind.CROP
                        || n.kind() == MaterialKind.CARCASS
                        || n.kind() == MaterialKind.FISH
                        || cx < 0
                        || cz < 0
                        || cx >= cols
                        || cz >= rows) {
                    continue;
                }
                int r = resources.indexOf(n.resource());
                if (r >= 0 && weights[r] > 0 && view.explored(n.anchorX(), n.anchorZ())) { // AI-18: the fog hides it
                    cells[cz * cols + cx] += weights[r] * Math.min(NODE_CAP, n.amount() / 1000.0);
                }
            }
            sums = new double[rows * (cols + 1)];
            for (int z = 0; z < rows; z++) {
                for (int x = 0; x < cols; x++) {
                    sums[z * (cols + 1) + x + 1] = sums[z * (cols + 1) + x] + cells[z * cols + x];
                }
            }
        }

        int cells() {
            return rows * cols;
        }

        /** The worth of the cells whose middles lie within the reach of ({@code mx}, {@code mz}). */
        double within(double mx, double mz) {
            double worth = 0;
            int lowRow = Math.max(0, (int) Math.floor((mz - Base.REACH - minZ) / CELL));
            int highRow = Math.min(rows - 1, (int) Math.floor((mz + Base.REACH - minZ) / CELL));
            for (int z = lowRow; z <= highRow; z++) {
                double dz = minZ + z * CELL + CELL / 2.0 - mz;
                if (Math.abs(dz) > Base.REACH) {
                    continue;
                }
                double half = Math.sqrt((double) Base.REACH * Base.REACH - dz * dz);
                int from = Math.max(0, (int) Math.ceil((mx - half - minX - CELL / 2.0) / CELL));
                int to = Math.min(cols - 1, (int) Math.floor((mx + half - minX - CELL / 2.0) / CELL));
                if (from <= to) {
                    worth += sums[z * (cols + 1) + to + 1] - sums[z * (cols + 1) + from];
                }
            }
            return worth;
        }
    }

    private Grid grid(AiView view, List<NodeView> nodes, double[] weights) {
        return new Grid(view, nodes, weights);
    }

    /**
     * The places, nearest an own centre first and then by corner (x, then z): the stride's grid round each own centre,
     * those at least the spacing from every one and within the reach of one, once each. At most 4,095 (the cursor's
     * index).
     */
    private long[] candidates(AiView view, Footprint probe) {
        int side = 2 * SiteFinder.CENTRE_REACH / SiteFinder.CENTRE_STRIDE + 1;
        long[] out = new long[centres.size() * side * side];
        int n = 0;
        for (double[] c : centres) {
            int cx = (int) Math.floor(c[0]);
            int cz = (int) Math.floor(c[1]);
            for (int dx = -SiteFinder.CENTRE_REACH; dx <= SiteFinder.CENTRE_REACH; dx += SiteFinder.CENTRE_STRIDE) {
                for (int dz = -SiteFinder.CENTRE_REACH; dz <= SiteFinder.CENTRE_REACH; dz += SiteFinder.CENTRE_STRIDE) {
                    int x = cx + dx - probe.spanX() / 2;
                    int z = cz + dz - probe.spanZ() / 2;
                    if (DetMath.length(dx, dz) > SiteFinder.CENTRE_REACH
                            || x < 0
                            || z < 0
                            || x + probe.spanX() > view.bounds().sizeX()
                            || z + probe.spanZ() > view.bounds().sizeZ()) {
                        continue;
                    }
                    double d = nearestCentre(x + probe.spanX() / 2.0, z + probe.spanZ() / 2.0);
                    if (d >= SiteFinder.CENTRE_SPACING) {
                        out[n++] = ((long) Math.round(d * 16) << 40) | ((long) x << 20) | z;
                    }
                }
            }
        }
        out = Arrays.copyOf(out, n);
        Arrays.sort(out);
        int unique = 0;
        for (int i = 0; i < out.length && unique < (1 << INDEX_BITS) - 1; i++) {
            if (i == 0 || out[i] != out[i - 1]) {
                out[unique++] = out[i];
            }
        }
        return Arrays.copyOf(out, unique);
    }

    private double nearestCentre(double mx, double mz) {
        double best = Double.POSITIVE_INFINITY;
        for (double[] c : centres) {
            best = Math.min(best, DetMath.length(c[0] - mx, c[1] - mz));
        }
        return best;
    }
}
