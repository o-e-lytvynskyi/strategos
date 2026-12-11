package dev.strategos.core.sim.ai.hq;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.CivRoles;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.Build;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiJob;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiModule;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.Base;
import dev.strategos.core.sim.ai.CommandSink;
import dev.strategos.core.sim.ai.Placement;
import dev.strategos.core.sim.ai.SiteJob;
import dev.strategos.core.sim.ai.Slots;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.base.BaseRoster;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.BaseRecord;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.BuildOrder;
import dev.strategos.core.sim.ai.board.JobCursor;
import dev.strategos.core.sim.ai.board.Request;
import dev.strategos.core.sim.ai.board.Treasury;
import dev.strategos.core.sim.ai.board.TreasuryTerms;
import dev.strategos.core.sim.ai.board.WorkerRecord;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.civ.AiHint;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.nav.MaterialKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * The faction-wide decisions of a computer player (M11 AI-11, 04 §14): the builders for an unfinished building, the
 * house when the free population falls to the margin, and the next civic centre. What a base owns (its gatherers, its
 * dropsite, its fields) is a base's. The build order's own steps stay with the build manager, which shares the
 * placement mechanics ({@link Placement}) and nothing else.
 */
public final class Headquarters implements AiModule {
    private final StrategyScript script;
    private final AiMemory memory;
    private final Blackboard board;
    private final Placement placement;
    private final int ordinal;

    /** Headquarters thinking as module number {@code ordinal} of its player (the treasury's requester). */
    public Headquarters(StrategyScript script, AiMemory memory, Blackboard board, int ordinal) {
        this.script = script;
        this.memory = memory;
        this.board = board;
        this.placement = new Placement(script, memory, board);
        this.ordinal = ordinal;
    }

    @Override
    public void think(AiView view, AiBudget budget, CommandSink sink) {
        Base base = Base.of(view);
        if (base == null || budget.exhausted()) {
            if (base == null) {
                board.treasury().cancel(ordinal, Treasury.CENTRE); // no centre to found another from
            }
            lapse(view); // a request past its patience is withdrawn whether or not the module has work
            board.treasury().keepAlive(ordinal);
            return;
        }
        syncBases(view, base);
        staff(view, budget, sink);
        transfer(view, budget, sink, base);
        lapse(view);
        long tick = view.tick();
        boolean waited = memory.get(Slots.PLACED) == 0 || tick - (memory.get(Slots.PLACED) - 1) >= BuildOrder.RETRY;
        TemplateId house = view.civRole(CivRoles.HOUSE); // a civilisation with no house role builds none (CIV-05)
        if (waited
                && house != null
                && view.needs(AiHint.NEEDS_HOUSING) // a fixed cap needs no house and no margin of free population
                && view.populationCap() - view.populationUsed() <= script.housingMargin()
                && !Placement.building(view, house)
                && board.treasury().affords(request(Treasury.HOUSE, house))) {
            board.takeThinkForHouse();
            placement.place(view, budget, sink, base, SiteJob.KIND_HOUSE, house, "", request(Treasury.HOUSE, house));
            return;
        }
        if (waited) {
            expandCentre(view, budget, sink);
        }
    }

    /**
     * The centre request's life: kept for {@link TreasuryTerms#CENTRE_PATIENCE}; past it, dropped (so the stock is
     * free) and a cooldown marker stands for {@link TreasuryTerms#CENTRE_COOLDOWN}, which nothing is bought for; then
     * the marker goes and the decision is taken afresh, strain re-checked. A request the owner does not withdraw past its
     * patience is what {@code TreasuryInvariantTest} watches for.
     */
    private void lapse(AiView view) {
        Treasury treasury = board.treasury();
        if (treasury.stands(Treasury.CENTRE) && !treasury.holds(Treasury.CENTRE)) {
            treasury.cancel(ordinal, Treasury.CENTRE);
            treasury.stand(cooldown(view));
        } else if (treasury.stands(Treasury.COOLDOWN)) {
            if (treasury.holds(Treasury.COOLDOWN)) {
                treasury.stand(cooldown(view));
            } else {
                treasury.cancel(ordinal, Treasury.COOLDOWN);
            }
        } else if (treasury.stands(Treasury.CENTRE)) {
            treasury.stand(
                    request(Treasury.CENTRE, Objects.requireNonNull(view.civRole(CivRoles.CENTRE)))); // still asked
        }
    }

    private Request cooldown(AiView view) {
        return board.treasury()
                .request(
                        ordinal,
                        Treasury.COOLDOWN,
                        "strategos:cooldown",
                        new long[view.resources().size()]);
    }

    private Request request(int category, TemplateId building) {
        return board.treasury().request(ordinal, category, building.value(), board.price(building));
    }

    /**
     * AI-08 and AI-11: a civic centre goes up on neutral land when {@link #wantsAnother} says so. The centre is a
     * priority request of the treasury (category {@code CENTRE}): it stands, and the stock is kept for it, from the think
     * the decision holds; the search ({@link ExpansionJob}) starts when the stock covers it and, once started, goes on
     * over thinks whatever the stock does (the money is asked for placing, not for looking); the centre is placed when
     * the search found a site and the stock still covers it. A request that can never be bought, a search that finds no
     * site (or runs out of age), a centre with no blueprint or no crew to send, is withdrawn at once and the cooldown
     * stands ({@link #giveUp}): the stock and the build order are not held for it. The retry clock of the other
     * placements ({@code Slots.PLACED}) is set only by a centre actually placed.
     */
    private void expandCentre(AiView view, AiBudget budget, CommandSink sink) {
        Treasury treasury = board.treasury();
        TemplateId centre = view.civRole(CivRoles.CENTRE);
        if (centre == null
                || treasury.holds(Treasury.COOLDOWN)
                || !wantsAnother(view, centre, treasury.holds(Treasury.CENTRE))) {
            treasury.cancel(ordinal, Treasury.CENTRE);
            return;
        }
        if (!placement.permitted(view, centre)) {
            return;
        }
        Request request = request(Treasury.CENTRE, centre);
        treasury.stand(request); // outranks the build order's step and the dropsite; soldiers keep M10's rules
        if (!searching() && !treasury.affords(request)) {
            return;
        }
        if (!searching()) {
            // the stock covers it: the request's patience runs afresh from the search's start, since a search may
            // take several thinks and a request lapsing mid-search would orphan its cursor (M11 T20)
            treasury.cancel(ordinal, Treasury.CENTRE);
            treasury.stand(request);
        }
        AiJob.Step found = AiJob.drive(board.state(), ExpansionJob.of(view, centre, script.ratio()), view, budget);
        if (!found.done()) {
            return; // still searching: nothing is waited for, the next think takes the search up
        }
        UnitTemplate t = view.templates().byId(centre);
        Blueprint bp = t == null ? null : view.templates().blueprint(t.netIndex());
        if (!found.found() || bp == null) {
            giveUp(view);
            return;
        }
        if (!treasury.affords(request)) {
            return; // found, but the stock fell short meanwhile: the request stands and the search is asked again
        }
        Footprint f = Footprint.of(bp, found.x(), found.z(), 0);
        UnitSet crew = board.crew(f.anchorX() + f.spanX() / 2.0, f.anchorZ() + f.spanZ() / 2.0, 2);
        if (crew == null) {
            giveUp(view);
            return;
        }
        memory.set(Slots.PLACED, view.tick() + 1);
        budget.spend(20);
        treasury.cancel(ordinal, Treasury.CENTRE);
        treasury.ask(request);
        sink.send(new PlaceBuilding(centre, found.x(), found.z(), 0, crew, QueueMode.REPLACE));
    }

    /** Whether an expansion search holds a cursor: begun, it is taken up whatever the stock does. */
    private boolean searching() {
        for (JobCursor c : board.state().jobs()) {
            if (c.kind() == ExpansionJob.KIND) {
                return true;
            }
        }
        return false;
    }

    /** The centre cannot be bought now: its request goes, so nothing is held for it, and the cooldown stands. */
    private void giveUp(AiView view) {
        board.treasury().cancel(ordinal, Treasury.CENTRE);
        board.treasury().stand(cooldown(view));
    }

    /**
     * The decision (§2.5): all of these hold. The centre limit allows another (Town raises it, TERR-02) and none
     * stands unfinished; the expansion time ({@code expandFrom}, game minutes) has passed; and the bases are saturated
     * or depleting ({@link #strained}), or {@link #OVERDUE_MINUTES} have passed since the expansion time.
     */
    boolean wantsAnother(AiView view, TemplateId centre) {
        return wantsAnother(view, centre, false);
    }

    /**
     * As above; {@code standing}, the centre is already asked of the treasury: the bases that were strained a think ago
     * count as strained until it is placed or its patience ends, so a gatherer's slot freed by a harvest does not
     * withdraw the request the stock is kept for.
     */
    boolean wantsAnother(AiView view, TemplateId centre, boolean standing) {
        return Placement.count(view, centre) < view.buildingLimit(centre)
                && !Placement.building(view, centre)
                && view.tick() >= EXPAND_TICKS_PER_MINUTE * script.expandFrom()
                && (standing || strained(view) || overdue(view));
    }

    /** Ticks in a game minute. */
    static final long EXPAND_TICKS_PER_MINUTE = 1_200;

    /** Minutes past {@code expandFrom} after which a centre is wanted though no base is strained (§2.8). */
    static final int OVERDUE_MINUTES = 6;

    /**
     * A seat whose workers never fill the nodes in reach (a small economy under attack) is never {@link #strained}
     * and would never found a second centre: past {@code expandFrom} by {@link #OVERDUE_MINUTES} the decision holds
     * anyway, and the request's patience and cooldown bound its cost as for any other.
     */
    private boolean overdue(AiView view) {
        return view.tick() >= EXPAND_TICKS_PER_MINUTE * (script.expandFrom() + (long) OVERDUE_MINUTES);
    }

    /**
     * Whether the existing bases are saturated or depleting. Over the live nodes of the script's ratio (never a crop
     * or a carcass: a field does not run out) within {@link Base#REACH} of a finished own centre: saturated when the
     * gatherers (idle workers too) outnumber the free work slots; depleting when a resource's nodes hold under a quarter of what they
     * began with.
     */
    boolean strained(AiView view) {
        List<BuildingView> centres = new ArrayList<>();
        for (BuildingView b : view.buildings()) {
            if (b.state() == BuildingStore.COMPLETE && view.isCentre(b)) {
                centres.add(b);
            }
        }
        if (centres.isEmpty()) {
            return false;
        }
        Map<String, long[]> held = new TreeMap<>(); // per resource: what is left, what it began with
        long freeSlots = 0;
        for (NodeView n : view.nodes()) {
            if (!script.ratio().containsKey(n.resource())
                    || !view.explored(n.anchorX(), n.anchorZ()) // AI-18: a deposit in the fog is not known
                    || n.kind() == MaterialKind.CROP
                    || n.kind() == MaterialKind.CARCASS
                    || n.kind() == MaterialKind.FISH
                    || !inReach(centres, n.anchorX(), n.anchorZ())) {
                continue;
            }
            long[] sums = held.computeIfAbsent(n.resource(), r -> new long[2]);
            sums[0] += Math.max(0, n.amount());
            sums[1] += n.most();
            if (n.amount() > 0) {
                freeSlots += n.freeSlots();
            }
        }
        long working = 0; // the gatherers, and last the idle workers who have no slot to go to
        for (int n : view.gatherers()) {
            working += n;
        }
        if (working > freeSlots) {
            return true;
        }
        for (long[] sums : held.values()) {
            if (depleted(sums[0], sums[1])) {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code left} of the {@code began} a resource's nodes held is under a quarter. */
    static boolean depleted(long left, long began) {
        return began > 0 && 4 * left < began;
    }

    private static boolean inReach(List<BuildingView> centres, double x, double z) {
        for (BuildingView b : centres) {
            Footprint f = b.footprint();
            if (DetMath.length(f.anchorX() + f.spanX() / 2.0 - x, f.anchorZ() + f.spanZ() / 2.0 - z) <= Base.REACH) {
                return true;
            }
        }
        return false;
    }

    /**
     * The bases table: empty while one centre stands (a hash of nothing), and from the second centre placed on a row
     * for each, the home first as base 0. A centre lost (or taken: it is no longer an own building) drops its row, and
     * a table left with one row is empty again. A row's {@code founded} is the tick the row was made: the view does not
     * say when a building was founded, so the home's row (made when the second centre is placed) carries that tick as a
     * placeholder, not the start centre's real founding.
     */
    private void syncBases(AiView view, Base home) {
        AiState state = board.state();
        List<BuildingView> centres = new ArrayList<>();
        for (BuildingView b : view.buildings()) {
            if (view.isCentre(b)) {
                centres.add(b);
            }
        }
        if (state.bases().isEmpty() && centres.size() < 2) {
            return;
        }
        for (BaseRecord r : List.copyOf(state.bases())) {
            boolean stands = false;
            for (BuildingView b : centres) {
                stands |= b.handle() == r.centre();
            }
            if (!stands) {
                state.removeBase(r.id());
            }
        }
        if (state.bases().isEmpty()) {
            state.putBase(record(0, home.centre(), view.tick()));
        }
        for (BuildingView b : centres) {
            boolean known = false;
            for (BaseRecord r : state.bases()) {
                known |= r.centre() == b.handle();
            }
            if (!known && state.bases().size() < AiState.MAX_BASES) {
                int id = 1;
                for (BaseRecord r : state.bases()) {
                    id = r.id() == id ? id + 1 : id;
                }
                state.putBase(record(id, b, view.tick()));
            }
        }
        if (state.bases().size() == 1) {
            state.removeBase(state.bases().get(0).id());
        }
    }

    private static BaseRecord record(int id, BuildingView centre, long tick) {
        Footprint f = centre.footprint();
        return new BaseRecord(id, centre.handle(), f.anchorX() + f.spanX() / 2, f.anchorZ() + f.spanZ() / 2, tick);
    }

    /** The most workers moved between bases in a think. */
    static final int TRANSFER = 4;

    /**
     * Moves workers from the base with the most over its floor to the one furthest under it (§2.5), while it has a free
     * slot to put them in: at most {@value #TRANSFER} a think, the idle ones first, then the nearest to the receiving
     * centre, then the lowest handle. A base is starving when {@link BaseRoster#starving}; what it owes and what a base
     * may spare both come from {@link BaseRoster#floor}, so no base is left under its own floor by giving. The workers
     * change owner at once and walk to the receiving centre, where its base manager puts them to work.
     */
    private void transfer(AiView view, AiBudget budget, CommandSink sink, Base home) {
        List<BaseRoster.Active> bases = BaseRoster.finished(view, board.state());
        if (bases.isEmpty() || budget.exhausted()) {
            return;
        }
        BaseRoster.Rules rules = BaseRoster.Rules.of(script);
        Map<Integer, Integer> unitBase = new TreeMap<>();
        Map<Integer, Integer> owned = new TreeMap<>();
        for (WorkerRecord w : board.state().workers()) {
            unitBase.put(w.unit(), w.base());
            owned.merge(w.base(), 1, Integer::sum);
        }
        Map<Integer, Integer> free = new TreeMap<>();
        for (UnitView u : view.units()) {
            int b = unitBase.getOrDefault(u.handle(), -1);
            if (b >= 0 && movable(u, view)) {
                free.merge(b, 1, Integer::sum);
            }
        }
        BaseRoster.Active to = null;
        BaseRoster.Active from = null;
        int deficit = 0;
        int spare = 0;
        for (BaseRoster.Active a : bases) {
            BaseRoster.Reach reach = BaseRoster.reach(view, rules, home, a);
            int have = owned.getOrDefault(a.id(), 0);
            int floor = BaseRoster.floor(
                    reach,
                    unitBase.size(),
                    bases.size(),
                    script.active().expand().share());
            if (BaseRoster.starving(reach, have, floor) && floor - have > deficit) {
                deficit = floor - have;
                to = a;
            }
            int give = spare(have, floor, free.getOrDefault(a.id(), 0));
            if (give > spare) {
                spare = give;
                from = a;
            }
        }
        if (to == null || from == null || to.id() == from.id()) {
            return;
        }
        BaseRoster.Active target = to;
        int donor = from.id();
        List<UnitView> movable = new ArrayList<>();
        for (UnitView u : view.units()) {
            if (unitBase.getOrDefault(u.handle(), -1) == donor && movable(u, view)) {
                movable.add(u);
            }
        }
        movable.sort(java.util.Comparator.<UnitView>comparingInt(u -> u.state() == UnitState.IDLE ? 0 : 1)
                .thenComparingDouble(u -> DetMath.length(u.x() - target.x(), u.z() - target.z()))
                .thenComparingInt(UnitView::handle));
        int n = Math.min(Math.min(deficit, spare), Math.min(TRANSFER, movable.size()));
        if (n == 0 || !budget.spend(10)) {
            return;
        }
        int[] moved = new int[n];
        for (int k = 0; k < n; k++) {
            moved[k] = movable.get(k).handle();
            board.commanded(moved[k]);
        }
        Footprint f = target.centre().footprint();
        sink.send(Move.replace(UnitSet.of(moved), new Vec2d(target.x(), f.anchorZ() + f.spanZ() + 2)));
        // the owners change with the order. Were the sink to drop it, the worker keeps its job and its new owner: its
        // base manager sends it to a node of its new base when it next goes idle, so the move is late, never wrong
        for (int unit : moved) {
            board.state().putWorker(new WorkerRecord(unit, target.id()));
        }
    }

    /**
     * What a base may give: its workers over its floor, but no more than {@code movable} can be moved. A donor whose
     * workers are all garrisoned (sheltering from an attack) has none to spare, whatever it owns.
     */
    static int spare(int owned, int floor, int movable) {
        return Math.max(0, Math.min(owned - floor, movable));
    }

    /** Whether {@code transfer} could move {@code u}: out of a garrison, no scout, not ordered this think, not building. */
    private boolean movable(UnitView u, AiView view) {
        return u.state() != UnitState.GARRISONED
                && u.handle() != board.scoutHandle()
                && !board.isCommanded(u.handle()) // already ordered this think: a builder, a crew, a gatherer sent
                && !view.building(u);
    }

    /** Every own unfinished building with no worker on its site gets the nearest one not building elsewhere. */
    private void staff(AiView view, AiBudget budget, CommandSink sink) {
        if (!view.needs(AiHint.NEEDS_BUILDERS)) {
            return; // a foundation builds itself: nobody is sent to it
        }
        for (BuildingView b : view.buildings()) {
            if (b.state() == BuildingStore.COMPLETE || budget.exhausted()) {
                continue;
            }
            boolean staffed = false;
            for (UnitView u : view.units()) {
                staffed |= view.buildingSite(u) == b.handle();
            }
            if (staffed) {
                continue;
            }
            Footprint f = b.footprint();
            List<Integer> builders =
                    board.nearestWorkers(f.anchorX() + f.spanX() / 2.0, f.anchorZ() + f.spanZ() / 2.0, 1);
            if (!builders.isEmpty()) {
                budget.spend(10);
                sink.send(Build.replace(UnitSet.of(builders.get(0)), b.handle()));
            }
        }
    }
}
