package dev.strategos.core.sim.ai.base;

import dev.strategos.core.content.CivRoles;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.protocol.Gather;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SetAutoReseed;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiModule;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.Base;
import dev.strategos.core.sim.ai.CommandSink;
import dev.strategos.core.sim.ai.Placement;
import dev.strategos.core.sim.ai.SiteJob;
import dev.strategos.core.sim.ai.Slots;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.BuildOrder;
import dev.strategos.core.sim.ai.board.Request;
import dev.strategos.core.sim.ai.board.Treasury;
import dev.strategos.core.sim.ai.board.WorkerRecord;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.civ.AiHint;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.nav.MaterialKind;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * Sends idle workers to gather (04 §14's EconomyManager): each to the resource furthest under its share of the
 * script's ratio (weighed by the stock: doubled while it runs low, halved while it piles up) that has a node left, at
 * the nearest node of it with a free slot, from one central count, so no queue overshoots. A field
 * is gathered only near its own base; animals only under AI-02's {@code livestock}, and AI-02's {@code balance} keeps the
 * shares of the ratio, leaves the nodes of the enemy's home ({@link Base#enemyHome}) and holds the fields' auto-reseed
 * while the reserve keeps the stock for the build order.
 */
public final class BaseManager implements AiModule {
    /** How far from its centre a field is its own. */
    public static final double OWN_FIELD = BaseRoster.OWN_FIELD;

    /**
     * Farther than this from its centre no node is gathered at: a load carried that far home is minutes of walking, and
     * the gatherer's slot at a near node stays claimed meanwhile (QA-12, a fourth stone worker sent 300 blocks across the
     * map). It is the economy's reach: a remote dropsite goes up at most {@code BuildManager.REMOTE_REACH} from the
     * centre, and a node a few blocks beyond it.
     */
    static final double FAR_NODE = Base.REACH;

    /** A stock under this is low, over that piled up, in thousandths. */
    public static final long LOW = 100_000;

    public static final long HIGH = 400_000;

    /** The most gatherers moved a think. */
    static final int MOVED = 2;

    private final StrategyScript script;
    private final AiMemory memory;
    private final Blackboard board;
    private final int ordinal;
    private final BaseRoster.Rules rules;
    private final Placement placement;
    private final Map<String, Long> stocks = new TreeMap<>(); // this think's, by resource
    private final java.util.Set<String> lacking =
            new java.util.TreeSet<>(); // this think's: short for what is saved for
    private double[] centres = new double[0]; // the finished own centres the work reaches from, (x, z) pairs

    private final NodeCandidates candidates = new NodeCandidates(); // nearest's, one think's (M13 T1)
    private Map<Integer, Integer> owners =
            new TreeMap<>(); // this think's: worker handle to base id, none with one base
    private int mine = -1; // the base being worked, or -1 for the only base
    private @Nullable List<UnitView> stuck; // idle workers with nothing in reach, while the bases are being worked

    /** The base manager thinking as module number {@code ordinal} of its player (the treasury's requester). */
    public BaseManager(StrategyScript script, AiMemory memory, Blackboard board, int ordinal) {
        this.script = script;
        this.memory = memory;
        this.board = board;
        this.ordinal = ordinal;
        this.rules = BaseRoster.Rules.of(script);
        this.placement = new Placement(script, memory, board);
    }

    @Override
    public void think(AiView view, AiBudget budget, CommandSink sink) {
        Base base = Base.of(view);
        List<BaseRoster.Active> bases = BaseRoster.finished(view, board.state());
        owners = BaseRoster.sync(view, board.state(), bases);
        mine = -1;
        centres = BaseRoster.ownCentres(view);
        List<String> resources = view.resources();
        stocks.clear();
        for (String r : resources) {
            stocks.put(r, view.stock(r));
        }
        lacks(view);
        int[] gatherers = view.gatherers();
        List<NodeView> everyNode = new java.util.ArrayList<>();
        for (NodeView n : view.nodes()) {
            if (view.uses(
                    n.resource())) { // the AI plays the rules it is given: no node of a resource its faction lacks
                everyNode.add(n);
            }
        }
        int walker = scout(
                view, budget, sink, everyNode, base,
                gatherers); // AI-18: nodes in the dark are explored first, by the worker it returns
        List<NodeView> nodes = new java.util.ArrayList<>(); // a gather on ground never explored is rejected
        for (NodeView n : everyNode) {
            if (view.explored(n.anchorX(), n.anchorZ())) {
                nodes.add(n);
            }
        }
        if (bases.isEmpty()) { // one base: it owns every worker, and works as it always did
            Map<Integer, Integer> free = new TreeMap<>(); // a node's free slots, less this think's sends
            if (!sendIdle(view, budget, sink, nodes, base, gatherers, free, walker)) {
                return;
            }
            if (script.balance()) {
                balance(view, budget, sink, nodes, base, gatherers);
                reseeding(view, budget, sink);
            } else {
                rebalance(view, budget, sink, nodes, base);
            }
            return;
        }
        Map<Integer, Integer> free = new TreeMap<>(); // shared: two bases never send into one slot
        List<UnitView> stranded = new java.util.ArrayList<>(); // idle, with nothing in their own base's reach
        int count = bases.size();
        int first = (int) ((view.tick() / 20) % count); // the budget running out must not always starve the same bases
        for (int k = 0; k < count; k++) { // each base works its own workers from its own nodes
            BaseRoster.Active a = bases.get((first + k) % count);
            mine = a.id();
            centres = new double[] {a.x(), a.z()};
            Base at = base == null ? null : atBase(base, a);
            int[] owned = ownedGatherers(view);
            stuck = stranded;
            if (!sendIdle(view, budget, sink, nodes, at, owned, free, walker)) {
                return;
            }
            if (script.balance()) {
                balance(view, budget, sink, nodes, at, owned);
            } else {
                rebalance(view, budget, sink, nodes, at);
            }
            if (base != null
                    && at != null
                    && a.centre().handle() != base.centre().handle()
                    && !budget.exhausted()) {
                develop(view, budget, sink, a, at, nodes);
            }
        }
        stuck = null;
        adopt(view, budget, sink, bases, base, nodes, free, stranded);
        mine = -1;
        if (script.balance()) {
            reseeding(view, budget, sink);
        }
    }

    /**
     * An idle worker with no usable node in its own base's reach goes to the nearest other base that has one and
     * changes owner (the floors never leave a worker idle while a slot is free anywhere).
     */
    private void adopt(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            List<BaseRoster.Active> bases,
            @Nullable Base home,
            List<NodeView> nodes,
            Map<Integer, Integer> free,
            List<UnitView> stranded) {
        List<String> resources = view.resources();
        // each base's gatherers, which change only when a worker changes owner (M13 T1: once a worker and base before)
        Map<Integer, int[]> ownedBy = new TreeMap<>();
        for (UnitView u : stranded) {
            if (budget.exhausted()) {
                return;
            }
            List<BaseRoster.Active> byDistance = new java.util.ArrayList<>(bases);
            byDistance.removeIf(a -> a.id() == owners.getOrDefault(u.handle(), -1));
            byDistance.sort(java.util.Comparator.<BaseRoster.Active>comparingDouble(
                            a -> DetMath.length(a.x() - u.x(), a.z() - u.z()))
                    .thenComparingInt(BaseRoster.Active::id));
            for (BaseRoster.Active a : byDistance) {
                mine = a.id();
                centres = new double[] {a.x(), a.z()};
                Base at = home == null ? null : atBase(home, a);
                int[] owned = ownedBy.computeIfAbsent(a.id(), id -> ownedGatherers(view));
                NodeView target = null;
                for (int choice : byNeed(resources, owned)) {
                    target = nearest(nodes, resources.get(choice), u, at, free);
                    if (target != null) {
                        break;
                    }
                }
                if (target != null) {
                    free.merge(target.id(), -1, Integer::sum);
                    owners.put(u.handle(), a.id());
                    ownedBy.clear();
                    board.state().putWorker(new WorkerRecord(u.handle(), a.id()));
                    budget.spend(10);
                    board.commanded(u.handle());
                    sink.send(Gather.replace(UnitSet.of(u.handle()), target.topX(), target.topY(), target.topZ()));
                    break;
                }
            }
        }
    }

    /** A base's own dropsite is raised for a cluster of at least this much, thousandths: a few groves' worth. */
    static final long CLUSTER = 300_000;

    /** How far from the centre a base's dropsite may go up: the sites' remote reach. */
    static final double DROPSITE_REACH = 120;

    /** Blocks on a side of the cells a cluster is summed over. */
    static final int CELL = 16;

    /** The fields a base sows besides its farmstead. */
    static final int FIELDS = 2;

    /**
     * What a finished base other than the home builds for itself (§2.5), one building a placement wait, through the
     * treasury like the home's: a dropsite by its largest explored cluster of nodes that no dropsite of its own covers
     * (the build manager's remote dropsite serves the home); then, where the ratio asks for food, a farmstead by the
     * centre and {@value #FIELDS} fields by the farmstead, the fields it sows and re-sows ({@link #reseeding} holds every
     * farmstead's auto-reseed).
     */
    private void develop(
            AiView view, AiBudget budget, CommandSink sink, BaseRoster.Active a, Base at, List<NodeView> nodes) {
        long tick = view.tick();
        boolean waited = memory.get(Slots.PLACED) == 0 || tick - (memory.get(Slots.PLACED) - 1) >= BuildOrder.RETRY;
        if (!waited || board.houseTookThink()) {
            return;
        }
        if (!script.dropsite().isEmpty() && view.needs(AiHint.NEEDS_DROPSITES)) {
            TemplateId store = new TemplateId(script.dropsite());
            if (!Placement.building(view, store) && dropsite(view, budget, sink, a, at, nodes, store)) {
                return;
            }
        }
        if (script.ratio().getOrDefault("food", 0) <= 0) {
            return;
        }
        TemplateId farm = null;
        TemplateId field = null;
        for (StrategyScript.Step step : script.build()) {
            if (step.researches()) {
                continue;
            }
            farm = farm == null && view.is(step.building(), "Farmstead") ? step.building() : farm;
            field = field == null && view.is(step.building(), "Field") ? step.building() : field;
        }
        if (farm == null || field == null) {
            return;
        }
        double[] farmAt = null;
        int fields = 0;
        for (BuildingView b : view.buildings()) {
            Footprint f = b.footprint();
            double x = f.anchorX() + f.spanX() / 2.0;
            double z = f.anchorZ() + f.spanZ() / 2.0;
            if (DetMath.length(x - a.x(), z - a.z()) > OWN_FIELD) {
                continue;
            }
            if (b.template().equals(farm)) {
                farmAt = new double[] {x, z};
            } else if (b.template().equals(field)) {
                fields++;
            }
        }
        TemplateId want = farmAt == null ? farm : fields < FIELDS ? field : null;
        if (want == null || Placement.building(view, want)) {
            return;
        }
        Request request = board.treasury().request(ordinal, Treasury.FIELD, want.value(), board.price(want));
        if (!board.treasury().affords(request) || !placement.permitted(view, want)) {
            return;
        }
        double[] at2 = farmAt == null ? new double[] {a.x(), a.z()} : farmAt;
        placement.placeAt(view, budget, sink, at, SiteJob.KIND_BASE_BUILD, want, at2[0], at2[1], false, request);
    }

    /** Places the dropsite for the base's largest uncovered cluster; whether it went out or a search for its site goes on. */
    private boolean dropsite(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            BaseRoster.Active a,
            Base at,
            List<NodeView> nodes,
            TemplateId store) {
        java.util.Set<String> takes = new java.util.TreeSet<>();
        for (BuildingView b : view.buildings()) {
            if (b.template().equals(store) && b.state() == BuildingStore.COMPLETE) {
                takes.addAll(b.dropsite());
            }
        }
        Map<Long, long[]> cells = new TreeMap<>(); // cell -> {total, heaviest node's amount, its id}
        Map<Integer, NodeView> byId = new TreeMap<>();
        for (NodeView n : nodes) {
            if (script.ratio().getOrDefault(n.resource(), 0) <= 0
                    || !takes.contains(n.resource())
                    || n.amount() <= 0
                    || n.kind() == MaterialKind.CROP
                    || n.kind() == MaterialKind.CARCASS
                    || DetMath.length(n.anchorX() - a.x(), n.anchorZ() - a.z()) > DROPSITE_REACH
                    || BaseRoster.toDropsite(view, n.resource(), n.anchorX(), n.anchorZ()) <= COVERED) {
                continue;
            }
            long key = ((long) Math.floor(n.anchorX() / CELL) << 32)
                    | ((long) Math.floor(n.anchorZ() / CELL) & 0xFFFFFFFFL);
            long[] cell = cells.computeIfAbsent(key, k -> new long[3]);
            cell[0] += n.amount();
            if (n.amount() > cell[1] || (n.amount() == cell[1] && n.id() < cell[2])) {
                cell[1] = n.amount();
                cell[2] = n.id();
            }
            byId.put(n.id(), n);
        }
        long best = CLUSTER - 1;
        NodeView heart = null;
        for (long[] cell : cells.values()) {
            if (cell[0] > best) {
                best = cell[0];
                heart = byId.get((int) cell[2]);
            }
        }
        if (heart == null) {
            return false;
        }
        Request request = board.treasury().request(ordinal, Treasury.DROPSITE, store.value(), board.price(store));
        if (!board.treasury().affords(request) || !placement.permitted(view, store, heart.resource())) {
            return false;
        }
        boolean placed = placement.placeAt(
                view,
                budget,
                sink,
                at,
                SiteJob.KIND_BASE_DROPSITE,
                store,
                heart.anchorX(),
                heart.anchorZ(),
                true,
                request);
        return placed || placement.searching(SiteJob.KIND_BASE_DROPSITE);
    }

    /** How far from an own dropsite a node is covered by it, blocks: the home's own rule. */
    static final double COVERED = 24;

    /** {@code home} with its middle at base {@code a}'s centre: the enemy and the aim are the faction's. */
    private static Base atBase(Base home, BaseRoster.Active a) {
        return new Base(a.centre(), a.x(), a.z(), home.enemy(), home.mirror(), home.aimX(), home.aimZ(), home.fallen());
    }

    /** Whether the base being worked owns {@code u}: always with one base. */
    private boolean owns(UnitView u) {
        return mine < 0 || owners.getOrDefault(u.handle(), -1) == mine;
    }

    /** The gatherers of the base being worked per resource, and last its idle workers: its own workers' orders. */
    private int[] ownedGatherers(AiView view) {
        List<String> resources = view.resources();
        int[] out = new int[resources.size() + 1];
        for (UnitView u : view.units()) {
            if (!owns(u) || !view.is(u.template(), "Gatherer")) {
                continue;
            }
            String resource = view.gathering(u);
            int r = resource == null ? -1 : resources.indexOf(resource);
            if (r >= 0) {
                out[r]++;
            } else if (u.state() == UnitState.IDLE) {
                out[resources.size()]++;
            }
        }
        return out;
    }

    /**
     * Each idle worker of the base goes to the resource furthest under its share that has a node left (see the class
     * comment). False when the budget ran out: the think ends.
     */
    private boolean sendIdle(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            List<NodeView> nodes,
            @Nullable Base base,
            int[] gatherers,
            Map<Integer, Integer> free,
            int walker) {
        List<String> resources = view.resources();
        int startScout = board.scoutHandle();
        for (UnitView u : view.units()) {
            if (budget.exhausted()) {
                return false;
            }
            if (u.handle() == walker
                    || u.handle() == startScout
                    || u.state() != UnitState.IDLE
                    || !view.is(u.template(), "Gatherer")
                    || !owns(u)) {
                continue;
            }
            NodeView target = null;
            int r = -1;
            for (int choice : byNeed(resources, gatherers)) { // the most lacking resource that has a node
                target = nearest(nodes, resources.get(choice), u, base, free);
                if (target != null) {
                    r = choice;
                    break;
                }
            }
            if (target == null) {
                if (stuck != null) {
                    stuck.add(u);
                }
                continue;
            }
            free.merge(target.id(), -1, Integer::sum);
            gatherers[r]++;
            budget.spend(10);
            board.commanded(u.handle());
            sink.send(Gather.replace(UnitSet.of(u.handle()), target.topX(), target.topY(), target.topZ()));
        }
        return true;
    }

    /** How long one explorer is left to walk before another may be sent: ticks. */
    static final long SCOUTING = 600;

    /** How far short of a node the explorer stops: within the worker's sight of it. */
    static final double SHORT_OF = 6;

    /**
     * AI-18: a resource of the ratio with no usable node explored, but one in the dark, gets one worker sent to the
     * nearest such node to explore it; the gathering follows once its cell is explored. One explorer at a time.
     */
    private int scout(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            List<NodeView> nodes,
            @Nullable Base base,
            int[] gatherers) {
        long tick = view.tick();
        long sent = memory.get(Slots.SCOUT);
        if (base == null || budget.exhausted() || (sent > 0 && tick - (sent - 1) < SCOUTING)) {
            return 0;
        }
        Map<Integer, Integer> none = new TreeMap<>();
        for (int r : byNeed(view.resources(), gatherers)) {
            String resource = view.resources().get(r);
            NodeView dark = null;
            double darkest = Double.POSITIVE_INFINITY;
            boolean known = false;
            for (NodeView n : nodes) {
                if (!usable(n, resource, base, none)) {
                    continue;
                }
                if (view.explored(n.anchorX(), n.anchorZ())) {
                    known = true;
                    break;
                }
                double d = DetMath.length(n.anchorX() - base.x(), n.anchorZ() - base.z());
                if (d < darkest) {
                    darkest = d;
                    dark = n;
                }
            }
            if (known || dark == null) {
                continue;
            }
            UnitView walker = null;
            double nearest = Double.POSITIVE_INFINITY;
            int startScout = board.scoutHandle();
            for (UnitView u : view.units()) {
                if (u.handle() == startScout
                        || !view.is(u.template(), "Gatherer")
                        || u.state() == UnitState.GARRISONED
                        || view.building(u)) {
                    continue;
                }
                double d = DetMath.length(dark.anchorX() - u.x(), dark.anchorZ() - u.z())
                        + (u.state() == UnitState.IDLE ? 0 : 1_000);
                if (d < nearest) {
                    nearest = d;
                    walker = u;
                }
            }
            if (walker == null) {
                return 0;
            }
            double dx = base.x() - dark.anchorX();
            double dz = base.z() - dark.anchorZ();
            double len = Math.max(1, DetMath.length(dx, dz));
            double back = Math.min(SHORT_OF, len);
            budget.spend(10);
            board.commanded(walker.handle());
            sink.send(Move.replace(
                    UnitSet.of(walker.handle()),
                    new Vec2d(dark.anchorX() + dx / len * back, dark.anchorZ() + dz / len * back)));
            memory.set(Slots.SCOUT, tick + 1);
            return walker.handle();
        }
        return 0;
    }

    /**
     * AI-02's balance: while one resource has a gatherer more than its share of the ratio and another one fewer, up to
     * {@value #MOVED} of the first's gatherers are sent to the second each think, so the shares hold.
     */
    private void balance(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            List<NodeView> nodes,
            @Nullable Base base,
            int[] gatherers) {
        List<String> resources = view.resources();
        double weights = 0;
        int all = 0;
        for (int r = 0; r < resources.size(); r++) {
            double w = shaped(resources.get(r));
            if (w > 0) {
                weights += w;
                all += gatherers[r];
            }
        }
        if (weights == 0 || all == 0) {
            return;
        }
        int over = -1;
        int under = -1;
        double most = 0;
        double least = 0;
        for (int r = 0; r < resources.size(); r++) {
            double w = shaped(resources.get(r));
            if (w <= 0) {
                continue;
            }
            double off = gatherers[r] - all * w / weights;
            if (off >= 1 && off > most) {
                most = off;
                over = r;
            }
            if (off <= -1 && off < least) {
                least = off;
                under = r;
            }
        }
        if (over < 0 || under < 0) {
            return;
        }
        String rich = resources.get(over);
        String poor = resources.get(under);
        int moved = 0;
        int startScout = board.scoutHandle();
        Map<Integer, Integer> free = new TreeMap<>();
        for (UnitView u : view.units()) {
            if (moved == MOVED || moved >= most || budget.exhausted()) {
                return;
            }
            if (u.handle() != startScout
                    && owns(u)
                    && u.state() == UnitState.GATHERING
                    && rich.equals(view.gathering(u))) {
                NodeView target = nearest(nodes, poor, u, base, free);
                if (target == null) {
                    return;
                }
                free.merge(target.id(), -1, Integer::sum);
                moved++;
                budget.spend(10);
                board.commanded(u.handle());
                sink.send(Gather.replace(UnitSet.of(u.handle()), target.topX(), target.topY(), target.topZ()));
            }
        }
    }

    /**
     * The ratio's weight of {@code resource} for the balance: the ratio's own, and with the skirmish's {@code finish}
     * knob doubled while its stock runs low and halved while it piles up, so a hoard of food that nothing spends
     * sends its gatherers to the wood the soldiers lack (QA-12).
     */
    private double shaped(String resource) {
        return shape(
                script.ratio().getOrDefault(resource, 0),
                stocks.getOrDefault(resource, 0L),
                script.battle().finish(),
                lacking.contains(resource));
    }

    /**
     * AI-09 (T25b), in the depth path's late game only: the resources the stock is short of for what the AI saves for
     * (the active reserve's building or technology) or queues (the ram, while rams are wanted). Gatherers go to these.
     */
    private void lacks(AiView view) {
        lacking.clear();
        if (!script.depth().late(view.tick())) {
            return;
        }
        Treasury treasury = board.treasury();
        boolean phaseSaved = treasury.phase() != null; // the same source as the production's
        TemplateId ram = view.civRole(CivRoles.SIEGE);
        boolean rams = false;
        if (ram != null && script.battle().rams() > 0 && !phaseSaved) {
            int have = 0;
            for (UnitView u : view.units()) {
                have += u.template().equals(ram) ? 1 : 0;
            }
            rams = have < script.battle().rams();
        }
        for (String r : view.resources()) {
            long stock = stocks.getOrDefault(r, 0L);
            if (treasury.lacksDue(r) || (ram != null && rams && stock < view.cost(ram, r))) {
                lacking.add(r);
            }
        }
    }

    /** {@code weight} shaped by {@code stock} (thousandths) when {@code finish} is on; unchanged otherwise. */
    public static double shape(double weight, long stock, boolean finish) {
        return shape(weight, stock, finish, false);
    }

    /**
     * As above, and {@code lacking}: the resource is short for what the reserve or the queue wants, so its weight grows
     * (tripled while the stock is also low).
     */
    public static double shape(double weight, long stock, boolean finish, boolean lacking) {
        if (weight <= 0 || !finish) {
            return weight;
        }
        if (lacking) {
            return stock < LOW ? weight * 3 : weight * 2;
        }
        return stock < LOW ? weight * 2 : stock > HIGH ? weight / 2 : weight;
    }

    /**
     * AI-02's fields: a reseeder's auto-reseed (ECO-17) is off while the reserve keeps the stock for the build order's
     * next building ((the treasury's standing step, a minute at most), so the fields do not spend the wood meant for it,
     * and on otherwise: held longer, they would run out and send their gatherers off the ratio.
     */
    private void reseeding(AiView view, AiBudget budget, CommandSink sink) {
        boolean keep = board.treasury().step() != null;
        for (BuildingView b : view.buildings()) {
            if (budget.exhausted()) {
                return;
            }
            if (b.state() != BuildingStore.COMPLETE || !view.is(b.template(), "Farmstead")) {
                continue;
            }
            if (b.autoReseed() == keep) {
                budget.spend(10);
                sink.send(new SetAutoReseed(b.handle(), !b.autoReseed()));
            }
        }
    }

    /** The resources the script gathers, the furthest under its share of the ratio first. */
    private List<Integer> byNeed(List<String> resources, int[] gatherers) {
        List<Integer> out = new java.util.ArrayList<>();
        for (int r = 0; r < resources.size(); r++) {
            Integer weight = script.ratio().get(resources.get(r));
            if (weight != null && weight > 0) {
                out.add(r);
            }
        }
        out.sort((a, b) -> {
            double sa = gatherers[a] / weight(resources.get(a));
            double sb = gatherers[b] / weight(resources.get(b));
            return sa != sb ? Double.compare(sa, sb) : Integer.compare(a, b);
        });
        return out;
    }

    /**
     * The ratio's weight of {@code resource}, doubled while its stock runs low and halved while it piles up; under
     * AI-02's balance the ratio's own, so the shares hold.
     */
    private double weight(String resource) {
        double w = script.ratio().getOrDefault(resource, 1);
        if (script.balance()) {
            return w;
        }
        long stock = stocks.getOrDefault(resource, 0L);
        return stock < LOW ? w * 2 : stock > HIGH ? w / 2 : w;
    }

    /**
     * While one resource piles up past {@value #HIGH} thousandths and another runs under {@value #LOW}, up to
     * {@value #MOVED} gatherers of the first are sent to the second each think.
     */
    private void rebalance(AiView view, AiBudget budget, CommandSink sink, List<NodeView> nodes, @Nullable Base base) {
        String rich = null;
        String poor = null;
        for (String r : script.ratio().keySet()) {
            long stock = stocks.getOrDefault(r, 0L);
            if (stock > HIGH && (rich == null || stock > stocks.getOrDefault(rich, 0L))) {
                rich = r;
            }
            if (stock < LOW && (poor == null || stock < stocks.getOrDefault(poor, 0L))) {
                poor = r;
            }
        }
        if (rich == null || poor == null) {
            return;
        }
        int moved = 0;
        int startScout = board.scoutHandle();
        Map<Integer, Integer> free = new TreeMap<>();
        for (UnitView u : view.units()) {
            if (moved == MOVED || budget.exhausted()) {
                return;
            }
            if (u.handle() != startScout
                    && owns(u)
                    && u.state() == UnitState.GATHERING
                    && rich.equals(view.gathering(u))) {
                NodeView target = nearest(nodes, poor, u, base, free);
                if (target == null) {
                    return;
                }
                free.merge(target.id(), -1, Integer::sum);
                moved++;
                budget.spend(10);
                board.commanded(u.handle());
                sink.send(Gather.replace(UnitSet.of(u.handle()), target.topX(), target.topY(), target.topZ()));
            }
        }
    }

    private @Nullable NodeView nearest(
            List<NodeView> nodes, String resource, UnitView u, @Nullable Base base, Map<Integer, Integer> free) {
        NodeView best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (NodeView n : candidates(nodes, resource, base)) {
            if (n.freeSlots() + free.getOrDefault(n.id(), 0) <= 0) {
                continue;
            }
            double d = DetMath.length(n.anchorX() - u.x(), n.anchorZ() - u.z());
            if (d < bestD) {
                bestD = d;
                best = n;
            }
        }
        return best;
    }

    /** {@link NodeCandidates}: the nodes {@link #usable} may pass for this think's resource, base and centres. */
    private List<NodeView> candidates(List<NodeView> nodes, String resource, @Nullable Base base) {
        Map<Integer, Integer> none = java.util.Collections.emptyMap();
        return candidates.of(nodes, resource, base, centres, n -> usable(n, resource, base, none));
    }

    /** Whether node {@code n} is one a worker of the script may gather {@code resource} at. */
    private boolean usable(NodeView n, String resource, @Nullable Base base, Map<Integer, Integer> free) {
        if (!n.resource().equals(resource)
                || !BaseRoster.workable(n, script.livestock()) // M3's bot leaves the animals
                || n.freeSlots() + free.getOrDefault(n.id(), 0) <= 0) {
            return false;
        }
        if (centres.length > 0 && farFromEveryCentre(n.anchorX(), n.anchorZ())) { // AI-08: a second centre reaches too
            return false;
        }
        if (n.kind() == MaterialKind.CROP
                && (base == null || DetMath.length(n.anchorX() - base.x(), n.anchorZ() - base.z()) > OWN_FIELD)) {
            return false;
        }
        return !BaseRoster.enemyHome(rules, base, n); // AI-02 leaves it
    }

    private boolean farFromEveryCentre(double x, double z) {
        for (int i = 0; i < centres.length; i += 2) {
            if (DetMath.length(x - centres[i], z - centres[i + 1]) <= FAR_NODE) {
                return false;
            }
        }
        return true;
    }
}
