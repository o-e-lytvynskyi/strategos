package dev.strategos.core.sim.ai.manager;

import dev.strategos.core.content.CivRoles;
import dev.strategos.core.protocol.Reseed;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiModule;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.CommandSink;
import dev.strategos.core.sim.ai.Composition;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.Request;
import dev.strategos.core.sim.ai.board.Treasury;
import dev.strategos.core.sim.ai.board.TreasuryMarket;
import dev.strategos.core.sim.ai.board.TreasuryMode;
import dev.strategos.core.sim.ai.board.Veterans;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.civ.AiHint;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * Keeps the queues full within the stock (04 §14's ProductionManager): its civic centre trains workers until the
 * script's number, counting those queued; every building that trains its soldiers keeps a few queued, and under AI-02's
 * {@code reserve} only while the stock also covers the building the build order waits on; a field reaped empty is
 * sown again. A temple trains the script's few healers ({@code depth.healers}, AI-09).
 */
final class ProductionManager implements AiModule {
    private final StrategyScript script;
    private final AiMemory memory;
    private final Blackboard board;

    ProductionManager(StrategyScript script, AiMemory memory, Blackboard board) {
        this.script = script;
        this.memory = memory;
        this.board = board;
    }

    @Override
    public void think(AiView view, AiBudget budget, CommandSink sink) {
        TemplateId worker = script.worker().isEmpty() ? view.civRole(CivRoles.WORKER) : new TemplateId(script.worker());
        TemplateId soldier =
                script.soldier().isEmpty() ? view.civRole(CivRoles.INFANTRY) : new TemplateId(script.soldier());
        TemplateId ram = view.civRole(CivRoles.SIEGE); // the siege unit (QA-12); none: no rams are wanted
        TemplateId healer = view.civRole(Veterans.HEALER); // AI-09: a temple trains a few, none without the role
        int healersWanted = script.depth().healers();
        int healers = 0;
        StrategyScript.Battle battle = script.battle();
        boolean compose = battle.replan() > 0;
        int[] have = new int[4]; // own soldiers by role, queued ones too (AI-03)
        int workers = 0;
        int rams = 0;
        for (UnitView u : view.units()) {
            if (u.template().equals(worker)) {
                workers++;
            }
            if (u.template().equals(ram)) {
                rams++;
            }
            if (u.template().equals(healer)) {
                healers++;
            }
            have[view.role(u)]++;
        }
        int workerCap =
                script.maxWorkers() + script.depth().extraWorkers(view::researched); // AI-09: grows with the phase
        if (compose) {
            if (script.plans().counter() > 0) {
                Composition.observe(view, memory);
            }
            Composition.replan(view, battle, script.plans().counter(), memory);
        }
        for (BuildingView b : view.buildings()) {
            if (b.state() != 2) {
                continue;
            }
            for (int t : b.queue()) {
                if (view.templates().has(t) && view.templates().byIndex(t).id().equals(worker)) {
                    workers++;
                }
                if (view.templates().has(t) && view.templates().byIndex(t).id().equals(ram)) {
                    rams++;
                }
                if (view.templates().has(t) && view.templates().byIndex(t).id().equals(healer)) {
                    healers++;
                }
                have[view.roleOf(t)]++;
            }
        }
        // a fixed cap is refused with POPULATION_CAP and no house lifts it: at the cap nothing more is queued (CIV-05)
        boolean capped = !view.needs(AiHint.NEEDS_HOUSING) && view.populationUsed() >= view.populationCap();
        Treasury treasury = board.treasury();
        long[] due = treasury.due();
        // AI-09 (T25b): in the depth path's late game no reserve holds a soldier back below the wave's size
        boolean late = script.depth().late(view.tick());
        int floorSize = late ? script.attack().min() : 0;
        long[] phase = late ? treasury.phase() : null; // the saved phase, whatever is due
        boolean phaseSaved = phase != null; // a phase's price outranks the ram's
        boolean ramWanted = false; // a ram is wanted and an arsenal stands: soldiers leave its price in the stock
        if (ram != null && battle.rams() > 0 && rams < battle.rams() && !phaseSaved) {
            for (BuildingView b : view.buildings()) {
                ramWanted |= b.state() == 2 && view.trains(b.template(), ram);
            }
        }
        Request reseed = treasury.request(
                Managers.PRODUCTION, Treasury.FIELD, "reseed", board.price("wood", TreasuryMarket.RESEED_WOOD));
        Request workerRequest = worker == null ? null : request(Treasury.WORKER, worker);
        Predicate<TemplateId> affordable = u -> treasury.affordable(board.price(u)); // the ledger's, not the view's
        String premium = view.needs(AiHint.MERCENARIES) ? view.premiumResource() : null;
        int free = view.populationCap() - view.populationUsed();
        for (BuildingView b : view.buildings()) {
            if (budget.exhausted()) {
                return;
            }
            if (b.state() != 2) {
                continue;
            }
            if (b.fieldAmount() == 0 && b.fieldRipening() == 0 && treasury.affords(reseed)) {
                budget.spend(10);
                treasury.ask(reseed);
                sink.send(new Reseed(b.handle())); // a field reaped empty is sown again (ECO-09, manual in M3)
                continue;
            }
            if (premium != null && b.queue().isEmpty()) {
                int hired = hire(view, budget, sink, b, premium, free);
                if (hired >= 0) {
                    free -= hired;
                    continue;
                }
            }
            if (ram != null
                    && battle.rams() > 0
                    && view.trains(b.template(), ram)) { // an arsenal trains rams, one at a time
                Request r = request(Treasury.RAM, ram);
                if (!capped
                        && b.queue().isEmpty()
                        && rams < battle.rams()
                        && (due == null || kept(late, r.cost(), due, phase))
                        && treasury.affords(r)) {
                    budget.spend(10);
                    rams++;
                    treasury.ask(r);
                    sink.send(new Train(b.handle(), ram));
                }
                continue;
            }
            if (capped) {
                continue; // the cap is refused whatever is queued: back off until a unit dies
            }
            if (healer != null && healers < healersWanted && view.trains(b.template(), healer)) {
                Request r = request(Treasury.HEALER, healer);
                if (b.queue().isEmpty() && (due == null || kept(late, r.cost(), due, phase)) && treasury.affords(r)) {
                    budget.spend(10);
                    healers++;
                    treasury.ask(r);
                    sink.send(new Train(b.handle(), healer)); // a temple's healers, a few, once it stands (AI-09)
                }
                continue;
            }
            if (worker != null
                    && workerRequest != null
                    && view.trains(b.template(), worker)
                    && b.queue().isEmpty()
                    && workers < workerCap
                    && treasury.affords(workerRequest)) {
                budget.spend(10);
                workers++;
                treasury.ask(workerRequest);
                sink.send(new Train(b.handle(), worker));
            } else if (b.queue().size() < script.soldierQueue()) {
                TemplateId unit =
                        compose ? Composition.pick(view, script, memory, b.template(), have, affordable) : soldier;
                boolean floor = early(floorSize, have);
                // AI-09 (T25b): below half the wave's size the cheapest soldier the stock pays passes any reserve: an
                // army never sinks to nothing while a phase is saved
                boolean critical = late && early(floorSize / 2, have);
                TemplateId cheap = critical ? cheapest(view, b.template(), soldier, affordable) : null;
                unit = cheap != null ? cheap : unit;
                if (unit != null && view.trains(b.template(), unit)) {
                    Request r = request(Treasury.SOLDIER, unit);
                    if ((due == null
                                    || (cheap != null && unit.equals(cheap))
                                    || (early(script.attack().min(), have)
                                            && treasury.outranksDue(
                                                    Treasury.SOLDIER)) // a personality prizes soldiers (AI-14)
                                    || (late
                                            ? treasury.fits(r.cost(), TreasuryMode.LACKING, due)
                                                    && (phase == null
                                                            || treasury.fits(
                                                                    r.cost(),
                                                                    floor ? TreasuryMode.LACKING : TreasuryMode.STRICT,
                                                                    phase)) // the reserve keeps only what the stock
                                            // lacks
                                            : treasury.fits(
                                                            r.cost(),
                                                            TreasuryMode.WHOLE,
                                                            due) // AI-02: the build order first
                                                    || early(script.early(), have)))
                            && (!ramWanted
                                    || floor
                                    || ram == null
                                    || treasury.fits(r.cost(), TreasuryMode.WHOLE, board.price(ram))) // QA-12
                            && treasury.affords(r)) {
                        budget.spend(10);
                        have[
                                view.roleOf(java.util.Objects.requireNonNull(
                                                view.templates().byId(unit))
                                        .netIndex())]++;
                        treasury.ask(r);
                        sink.send(new Train(b.handle(), unit));
                    }
                }
            }
        }
    }

    /** Sends the first eligible hire and returns the population it needs, or -1 if none was sent. */
    private int hire(AiView view, AiBudget budget, CommandSink sink, BuildingView building, String resource, int free) {
        Treasury treasury = board.treasury();
        for (var hire : view.mercenaries()) {
            if (!hire.building().equals(building.template())) {
                continue;
            }
            int population = view.trainingPopulation(hire.unit());
            Request request = treasury.request(
                    Managers.PRODUCTION, Treasury.SOLDIER, hire.unit().value(), board.price(resource, hire.cost()));
            if (population <= free && treasury.affords(request) && budget.spend(10)) {
                treasury.ask(request);
                sink.send(new Train(building.handle(), hire.unit()));
                return population;
            }
        }
        return -1;
    }

    private Request request(int category, TemplateId unit) {
        return board.treasury().request(Managers.PRODUCTION, category, unit.value(), board.price(unit));
    }

    /** Whether {@code cost} may be spent while {@code due} is kept: the late game's rule, else the whole price kept. */
    private boolean kept(boolean late, long[] cost, long[] due, long @Nullable [] phase) {
        Treasury t = board.treasury();
        return late
                ? t.fits(cost, TreasuryMode.LACKING, due) && (phase == null || t.fits(cost, TreasuryMode.STRICT, phase))
                : t.fits(cost, TreasuryMode.WHOLE, due);
    }

    /** The cheapest of the foot soldier, the ranged and the cavalry that {@code building} trains and the stock pays; null for none. */
    private static @Nullable TemplateId cheapest(
            AiView view, TemplateId building, @Nullable TemplateId foot, Predicate<TemplateId> affordable) {
        TemplateId best = null;
        long cheapest = Long.MAX_VALUE;
        for (TemplateId t : new TemplateId[] {foot, view.civRole(CivRoles.RANGED), view.civRole(CivRoles.CAVALRY)}) {
            if (t == null || !view.trains(building, t) || !affordable.test(t)) {
                continue;
            }
            long price = 0;
            for (String r : view.resources()) {
                price += view.cost(t, r);
            }
            if (price < cheapest) {
                cheapest = price;
                best = t;
            }
        }
        return best;
    }

    /** QA-12: whether fewer than the script's {@code early} soldiers stand or queue: they pass the reserve. */
    private static boolean early(int guard, int[] have) {
        return early(guard, have[AiView.ROLE_SPEAR] + have[AiView.ROLE_ARCHER] + have[AiView.ROLE_HORSE]);
    }

    /** The guard's rule: fewer than {@code guard} soldiers, standing or queued; none when it is 0. */
    static boolean early(int guard, int soldiers) {
        return soldiers < guard;
    }
}
