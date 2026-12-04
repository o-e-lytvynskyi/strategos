package dev.strategos.core.sim.ai.base;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.Base;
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

    /** The personality's share of the fair split a base is owed (§2.5), until personalities are data (T15). */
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

    /**
     * The work slots {@code base} reaches: the live nodes of the ratio the player has explored (AI-18) within {@link
     * Base#REACH} of its centre, a field's only within {@link #OWN_FIELD}; animals are not counted, they
     * move.
     */
    public static Reach reach(AiView view, Map<String, Integer> ratio, Active base) {
        int slots = 0;
        int free = 0;
        for (NodeView n : view.nodes()) {
            if (n.amount() <= 0
                    || n.kind() == MaterialKind.CARCASS
                    || !ratio.containsKey(n.resource())
                    || !view.explored(n.anchorX(), n.anchorZ())) {
                continue;
            }
            double d = DetMath.length(n.anchorX() - base.x(), n.anchorZ() - base.z());
            if (d > (n.kind() == MaterialKind.CROP ? OWN_FIELD : Base.REACH)) {
                continue;
            }
            slots += n.slots();
            free += n.freeSlots();
        }
        return new Reach(slots, free);
    }

    /**
     * The workers a base is owed (§2.5): the slots it reaches, capped by its share of an even split of the {@code
     * workers} among the {@code bases}. The floors of all the bases never add to more than the workers there are.
     */
    public static int floor(Reach reach, int workers, int bases) {
        return Math.min(reach.slots(), (int) (SHARE * workers / bases));
    }

    /** Whether a base owning {@code owned} workers is starving: below its floor with a free slot to put one in. */
    public static boolean starving(Reach reach, int owned, int floor) {
        return reach.free() > 0 && owned < floor;
    }
}
