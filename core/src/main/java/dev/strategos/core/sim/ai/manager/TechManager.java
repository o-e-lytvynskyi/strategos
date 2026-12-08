package dev.strategos.core.sim.ai.manager;

import dev.strategos.core.content.TechDef;
import dev.strategos.core.protocol.Research;
import dev.strategos.core.shared.QueueEntry;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiModule;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.CommandSink;
import dev.strategos.core.sim.ai.Depth;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.Request;
import dev.strategos.core.sim.ai.board.Treasury;
import dev.strategos.core.sim.ai.board.TreasuryMode;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.civ.AiHint;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Researches along the tree (AI-09, M10 §2.12): from the script's {@code depth.techs.from} the first technology of its
 * priority list that the rules would take now (its building stands and holds it in its effective list, the roster has
 * it, its requirements are met, it is not moot or its pair's) is researched once the stock pays for it, one at a time.
 * With the script's {@code reserve} on, the stock is kept for that first technology for the treasury's {@code tech} and {@code phase} patience
 * ({@link dev.strategos.core.sim.ai.board.Treasury}), as for a build order's step; after that a cheaper one behind it may go first. The build
 * order's own due step comes before it.
 */
final class TechManager implements AiModule {

    private final StrategyScript script;
    private final Blackboard board;

    TechManager(StrategyScript script, AiMemory memory, Blackboard board) {
        this.script = script;
        this.board = board;
    }

    /** A technology the rules would take, and the building that researches it. */
    private record Option(TechDef tech, BuildingView building) {}

    @Override
    public void think(AiView view, AiBudget budget, CommandSink sink) {
        Depth.Techs techs = script.depth().techs();
        if (budget.exhausted()) {
            board.treasury().keepAlive(Managers.TECH);
            return;
        }
        if (techs.order().isEmpty() || view.tick() < 20L * techs.from()) {
            return;
        }
        Treasury treasury = board.treasury();
        if (researching(view)) {
            treasury.cancel(Managers.TECH, Treasury.PHASE, Treasury.TECH); // one at a time: nothing is waited for
            return;
        }
        List<Option> options = options(view, budget, techs);
        TechDef saved = pendingPhase(view, techs, options);
        if (options.isEmpty() && saved == null) {
            treasury.cancel(Managers.TECH, Treasury.PHASE, Treasury.TECH);
            return;
        }
        TechDef head = saved != null ? saved : options.get(0).tech();
        Request first = request(head);
        // the head stands (the old TECH_DUE) whether or not the script's reserve keeps stock for it: it holds the line
        treasury.cancelExcept(Managers.TECH, head.id().value());
        treasury.stand(first);
        long[] step = treasury.step();
        long[] savedPrice = saved == null ? null : board.price(saved);
        boolean late = script.depth().late(view.tick());
        for (Option o : options) {
            if (!o.tech().equals(head) && treasury.holds(first.category())) {
                break; // the stock is kept for the first
            }
            Request r = request(o.tech());
            if ((step == null || treasury.fits(r.cost(), late ? TreasuryMode.LACKING : TreasuryMode.WHOLE, step))
                    && (savedPrice == null || !late || treasury.fits(r.cost(), TreasuryMode.STRICT, savedPrice))
                    && treasury.affords(r)
                    && budget.spend(10)) {
                treasury.ask(r);
                treasury.cancel(Managers.TECH, Treasury.PHASE, Treasury.TECH); // the head's clock restarts (M10)
                sink.send(new Research(o.building().handle(), o.tech().id()));
                return;
            }
        }
    }

    private Request request(TechDef tech) {
        return board.treasury()
                .request(
                        Managers.TECH,
                        tech.isPhase() ? Treasury.PHASE : Treasury.TECH,
                        tech.id().value(),
                        board.price(tech));
    }

    /**
     * The phase the priority list saves for before its requirements stand: the first technology of {@code order} not yet
     * had or queued, when it is a phase that an own finished building holds in its effective list and would take but for its
     * requirements (its buildings; the roster is read the same way), and it stands before the first technology that is taken now.
     * Null for none.
     */
    private static @Nullable TechDef pendingPhase(AiView view, Depth.Techs techs, List<Option> options) {
        for (String id : techs.order()) {
            TechDef t = view.templates().tech(new TechId(id));
            if (t == null || view.hasOrQueues(t) || (t.isPhase() && view.needs(AiHint.LANDMARK_PHASE))) {
                continue;
            }
            if (!t.isPhase()) {
                return null; // the first not yet had is no phase to save for
            }
            for (Option o : options) {
                if (o.tech().equals(t)) {
                    return null;
                }
            }
            for (BuildingView b : view.buildings()) {
                if (view.blockedByRequirements(b, t)) {
                    return t; // an own building would research it but for its requirements (its buildings)
                }
            }
            return null; // not in the roster, or no building holds it yet: nothing to save for
        }
        return null;
    }

    /** Whether a technology is in any own queue. */
    private static boolean researching(AiView view) {
        for (BuildingView b : view.buildings()) {
            for (int entry : b.queue()) {
                if (QueueEntry.isTech(entry)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The list's technologies the rules would take now, in the list's order, each with its first building. */
    private static List<Option> options(AiView view, AiBudget budget, Depth.Techs techs) {
        List<Option> out = new ArrayList<>();
        List<BuildingView> own = new ArrayList<>();
        for (BuildingView b : view.buildings()) {
            if (b.state() == BuildingStore.COMPLETE && b.queue().size() < BuildingStore.QUEUE_MAX) {
                own.add(b);
            }
        }
        for (String id : techs.order()) {
            TechDef tech = view.templates().tech(new TechId(id));
            if (tech == null || !budget.spend(1)) {
                continue;
            }
            for (BuildingView b : own) {
                if (view.canResearch(b, tech)) {
                    out.add(new Option(tech, b));
                    break;
                }
            }
        }
        return out;
    }
}
