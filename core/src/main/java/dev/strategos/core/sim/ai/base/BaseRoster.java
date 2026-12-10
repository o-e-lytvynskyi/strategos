package dev.strategos.core.sim.ai.base;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.Base;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.BaseRecord;
import dev.strategos.core.sim.ai.board.WorkerRecord;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.nav.MaterialKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * Who works for which base (M11 AI-11, §2.5): the finished bases, the table of worker owners kept in {@link AiState},
 * a base's reach and its floor. A helper over the board, not a manager: the base manager keeps the table, and
 * Headquarters reads it to move workers, so neither calls the other.
 *
 * <p>The table exists only while the faction holds two or more finished bases: with one, that base owns everyone
 * implicitly, nothing is stored and nothing is hashed, so a single-base player is as it was before bases.
 */
public final class BaseRoster {
    private BaseRoster() {}

    /** How far from its centre a field is a base's own. */
    public static final double OWN_FIELD = 32;

    /** The personality's share of the fair split a base is owed (§2.5), (a personality's scale replaces it, AI-14). */
    public static final double SHARE = 1.0;

    /** A finished base: its row's id, its centre and the middle of it. */
    public record Active(int id, BuildingView centre, double x, double z) {}

    /** The live work slots a base reaches: all of them and the free ones. */
    public record Reach(int slots, int free) {}

    /**
     * The finished bases, in id order, when there are two or more with rows; empty otherwise (a single base, or a second
     * centre not yet finished: the player works as one base).
     */
    public static List<Active> finished(AiView view, AiState state) {
        if (state.bases().size() < 2) {
            return List.of();
        }
        List<Active> out = new ArrayList<>();
        for (BaseRecord r : state.bases()) {
            for (BuildingView b : view.buildings()) {
                if (b.handle() == r.centre() && b.state() == BuildingStore.COMPLETE && view.isCentre(b)) {
                    Footprint f = b.footprint();
                    out.add(new Active(r.id(), b, f.anchorX() + f.spanX() / 2.0, f.anchorZ() + f.spanZ() / 2.0));
                    break;
                }
            }
        }
        return out.size() < 2 ? List.of() : List.copyOf(out);
    }

    /** Whether {@code u} is a worker: a unit of the faction that gathers. */
    public static boolean worker(AiView view, UnitView u) {
        return view.is(u.template(), "Gatherer");
    }

    /**
     * Brings the table up to date and returns each worker's owner (unit handle to base id). The dead are forgotten; a
     * worker whose base is gone (its centre was lost) goes to the base nearest it; a worker seen for the first time joins
     * the base nearest it, which is the base whose centre trained it. With fewer than two finished bases ({@code
     * bases} empty) the table is cleared.
     */
    public static Map<Integer, Integer> sync(AiView view, AiState state, List<Active> bases) {
        Map<Integer, Integer> owners = new TreeMap<>();
        if (bases.isEmpty()) {
            if (!state.workers().isEmpty()) {
                state.clearWorkers();
            }
            return owners;
        }
        Map<Integer, UnitView> alive = new TreeMap<>();
        for (UnitView u : view.units()) {
            if (worker(view, u)) {
                alive.put(u.handle(), u);
            }
        }
        Map<Integer, Integer> known = new TreeMap<>();
        for (WorkerRecord w : List.copyOf(state.workers())) {
            UnitView u = alive.get(w.unit());
            if (u == null) {
                state.removeWorker(w.unit());
            } else if (find(bases, w.base()) != null) {
                known.put(w.unit(), w.base());
            } else {
                int home = nearest(bases, u).id();
                state.putWorker(new WorkerRecord(w.unit(), home));
                known.put(w.unit(), home);
            }
        }
        for (UnitView u : alive.values()) {
            Integer owner = known.get(u.handle());
            if (owner == null) {
                owner = nearest(bases, u).id();
                if (state.workers().size() < AiState.MAX_WORKERS) {
                    state.putWorker(new WorkerRecord(u.handle(), owner));
                }
            }
            owners.put(u.handle(), owner);
        }
        return owners;
    }

    /** The finished base nearest {@code u}; the lower id on a tie. */
    public static Active nearest(List<Active> bases, UnitView u) {
        Active best = bases.get(0);
        double bestD = Double.POSITIVE_INFINITY;
        for (Active a : bases) {
            double d = DetMath.length(a.x() - u.x(), a.z() - u.z());
            if (d < bestD) {
                bestD = d;
                best = a;
            }
        }
        return best;
    }

    public static @Nullable Active find(List<Active> bases, int id) {
        for (Active a : bases) {
            if (a.id() == id) {
                return a;
            }
        }
        return null;
    }

    /** What the script lets a worker gather: the ratio's resources, the animals only under {@code livestock}, the enemy's home only without {@code balance}. */
    public record Rules(Map<String, Integer> ratio, boolean livestock, boolean balance) {
        public static Rules of(StrategyScript script) {
            return new Rules(script.ratio(), script.livestock(), script.balance());
        }
    }

    /**
     * Whether node {@code n} is one a worker of the player may gather at all, wherever it stands: the faction uses its
     * resource, the player has explored it, it has something left, is ripe and has a block, and it is no animal unless
     * {@code livestock}. The one predicate a base's slots ({@link #reach}) and a worker's pick (the base manager) share.
     */
    public static boolean live(AiView view, Rules rules, NodeView n) {
        return view.uses(n.resource())
                && workable(n, rules.livestock())
                && n.mayWork(view.faction()) // never a rival's live herd (ECO-12)
                && view.explored(n.anchorX(), n.anchorZ());
    }

    /** Whether there is work at {@code n} now: something left, ripe, a block to stand at, and no animal unless {@code livestock}. */
    public static boolean workable(NodeView n, boolean livestock) {
        return n.amount() > 0
                && n.ripening() <= 0
                && n.hasBlock()
                && n.kind() != MaterialKind.FISH // a shoal is a ship's (UNIT-08)
                && (n.kind() != MaterialKind.CARCASS || livestock);
    }

    /** Whether {@code n} is the enemy's, to be left alone (AI-02's balance): within the enemy's home of {@code home}. */
    public static boolean enemyHome(Rules rules, @Nullable Base home, NodeView n) {
        return rules.balance() && home != null && home.enemyHome(n.anchorX(), n.anchorZ());
    }

    /** Whether {@code n} lies in the reach of a base centred at ({@code x}, {@code z}): a field only close, else {@link Base#REACH}. */
    public static boolean reaches(NodeView n, double x, double z) {
        return DetMath.length(n.anchorX() - x, n.anchorZ() - z)
                <= (n.kind() == MaterialKind.CROP ? OWN_FIELD : Base.REACH);
    }

    /**
     * The work slots {@code base} reaches: the nodes {@link #live} for the ratio's resources (animals as the rules
     * allow, never the enemy's home) within its reach; a base's free slots are those among them that are free now.
     */
    public static Reach reach(AiView view, Rules rules, @Nullable Base home, Active base) {
        int slots = 0;
        int free = 0;
        for (NodeView n : view.nodes()) {
            if (rules.ratio().getOrDefault(n.resource(), 0) <= 0
                    || !live(view, rules, n)
                    || enemyHome(rules, home, n)
                    || !reaches(n, base.x(), base.z())) {
                continue;
            }
            slots += n.slots();
            free += n.freeSlots();
        }
        return new Reach(slots, free);
    }

    /** How far (x, z) lies from the nearest own building, in any state, that takes {@code resource}: to its edge. */
    public static double toDropsite(AiView view, String resource, double x, double z) {
        double best = Double.POSITIVE_INFINITY;
        for (BuildingView b : view.buildings()) {
            if (b.dropsite().contains(resource)) {
                Footprint f = b.footprint();
                double dx = Math.max(0, Math.max(f.anchorX() - x, x - (f.anchorX() + f.spanX())));
                double dz = Math.max(0, Math.max(f.anchorZ() - z, z - (f.anchorZ() + f.spanZ())));
                best = Math.min(best, DetMath.length(dx, dz));
            }
        }
        return best;
    }

    /**
     * The workers a base is owed (§2.5): the slots it reaches, capped by its share of an even split of the {@code
     * workers} among the {@code bases}. The floors of all the bases never add to more than the workers there are.
     */
    public static int floor(Reach reach, int workers, int bases) {
        return floor(reach, workers, bases, SHARE);
    }

    /** As above under a personality's {@code share} of the fair split (AI-14; 1.0 is the even split). */
    public static int floor(Reach reach, int workers, int bases, double share) {
        return Math.min(reach.slots(), (int) (share * workers / bases));
    }

    /** Whether a base owning {@code owned} workers is starving: below its floor with a free slot to put one in. */
    public static boolean starving(Reach reach, int owned, int floor) {
        return reach.free() > 0 && owned < floor;
    }

    /** The faction's finished civic centres' middles, (x, z) pairs: where its work reaches from (AI-08). */
    static double[] ownCentres(AiView view) {
        int count = 0;
        for (BuildingView b : view.buildings()) {
            if (b.state() == 2 && view.isCentre(b)) {
                count++;
            }
        }
        double[] out = new double[count * 2];
        int i = 0;
        for (BuildingView b : view.buildings()) {
            if (b.state() == 2 && view.isCentre(b)) {
                Footprint f = b.footprint();
                out[i++] = f.anchorX() + f.spanX() / 2.0;
                out[i++] = f.anchorZ() + f.spanZ() / 2.0;
            }
        }
        return out;
    }
}
