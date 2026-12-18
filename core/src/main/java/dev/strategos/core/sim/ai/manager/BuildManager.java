package dev.strategos.core.sim.ai.manager;

import dev.strategos.core.content.CivRoles;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.protocol.Research;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiModule;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.Base;
import dev.strategos.core.sim.ai.CommandSink;
import dev.strategos.core.sim.ai.Placement;
import dev.strategos.core.sim.ai.SiteFinder;
import dev.strategos.core.sim.ai.SiteJob;
import dev.strategos.core.sim.ai.Slots;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.BuildOrder;
import dev.strategos.core.sim.ai.board.Request;
import dev.strategos.core.sim.ai.board.Treasury;
import dev.strategos.core.sim.ai.board.TreasuryMode;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.civ.AiHint;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.nav.MaterialKind;

/**
 * Builds the script's build order and houses (04 §14's BuildManager). A step starts once the population reaches its
 * number; its building is placed with the two workers nearest the site, at the next of the script's sites round the
 * civic centre (mirrored for the second start slot); a placement the server refused leaves no new building, so after
 * {@value BuildOrder#RETRY} ticks the next site is tried. The step is done once one more of its building stands, in any state.
 * A research step (AI-05) sends {@code Research} from an own building that holds the tech once the population is reached
 * and the stock covers its cost, and is done once the tech is researched or queued. Before that, a house goes up whenever the free population falls to the margin and none is being built: no room to
 * grow comes first. An own building left unfinished with nobody on it gets the nearest free worker back (M4 T2). Then,
 * before the build order, the script's {@code dropsite} goes up by a resource running out near its dropsites (AI-02).
 */
final class BuildManager implements AiModule {
    /** How far from an own dropsite a node is near it. */
    static final double FAR = 24;

    /**
     * How far from the centre a dropsite may go up by a far grove (QA-12); its stone is Town's too (50 of it each).
     */
    static final double REMOTE_REACH = 120;

    /** A resource is running out near its dropsites below this much in their nodes, in thousandths. */
    static final long RUNNING_OUT = 600_000;

    private final StrategyScript script;
    private final AiMemory memory;
    private final Blackboard board;
    private final Placement placement;

    BuildManager(StrategyScript script, AiMemory memory, Blackboard board) {
        this.script = script;
        this.memory = memory;
        this.board = board;
        this.placement = new Placement(script, memory, board);
    }

    @Override
    public void think(AiView view, AiBudget budget, CommandSink sink) {
        Base base = Base.of(view);
        if (base == null || budget.exhausted()) {
            board.treasury().keepAlive(Managers.BUILD);
            return;
        }
        long tick = view.tick();
        keepDue(view);
        boolean waited = memory.get(Slots.PLACED) == 0 || tick - (memory.get(Slots.PLACED) - 1) >= BuildOrder.RETRY;
        if (board.houseTookThink()) {
            return; // Headquarters is placing or searching for a house: no room to grow comes first
        }
        if (waited
                && !script.dropsite().isEmpty()
                && view.needs(AiHint.NEEDS_DROPSITES)
                && expand(view, budget, sink, base)) {
            return; // a dropsite by a far node before the build order: placed now, or the stock kept for it
        }
        int step = (int) memory.get(Slots.STEP);
        if (step < script.build().size()) {
            StrategyScript.Step s = script.build().get(step);
            if (s.researches()) {
                research(view, budget, sink, base, s, step, waited);
                return;
            }
            if (script.depth().late(tick) && !placement.permitted(view, s.building())) {
                // AI-09 (T25b): the saved phase keeps what this step costs: the order moves on (its Town buildings are
                // what the phase asks for); the step is taken up again at the order's end ({@link #catchUp})
                skip(step, Placement.count(view, s.building()));
                base(0);
                memory.set(Slots.STEP, step + 1L);
                clearDue();
                return;
            }
            if (superfluous(view, s.building())) {
                memory.set(Slots.STEP, step + 1L); // a building the rules make useless is not worth its price: skipped
                base(0);
                clearDue();
                return;
            }
            int count = Placement.count(view, s.building());
            if (base() == 0) {
                base(count + 1);
            }
            if (count > base() - 1) {
                memory.set(Slots.STEP, step + 1L);
                base(0);
                clearDue();
            } else if (script.reserve()
                    && view.populationUsed() >= s.population()
                    && memory.get(Slots.DUE_SINCE) == 0
                    && placement.permitted(view, s.building())) {
                memory.set(Slots.DUE_SINCE, tick + 1); // due: the stock is kept for it a while (AI-02)
                keepDue(view); // and it stands from this think: the modules after this one see it (M10)
            }
            Request due = stepRequest(view, s.building(), step);
            if (count <= base() - 1
                    && waited
                    && view.populationUsed() >= s.population()
                    && affordsBesideCentre(due)
                    && placement.permitted(view, s.building())) {
                placement.place(view, budget, sink, base, SiteJob.KIND_STEP, s.building(), s.near(), due);
            }
        } else {
            if (view.needs(AiHint.LANDMARK_PHASE) && landmark(view, budget, sink, base, waited)) {
                return;
            }
            if (waited && script.depth().late(tick) && catchUp(view, budget, sink, base)) {
                return;
            }
        }
    }

    /** The skip record: the step's building count, plus one, when each skipped step was passed over (a nibble per step). */
    private long skips() {
        return memory.get(Slots.SKIPPED);
    }

    /** The current step's base: one more than its building's count when the step began. */
    private int base() {
        return (int) memory.get(Slots.STEP_BASE);
    }

    private void base(int value) {
        memory.set(Slots.STEP_BASE, value);
    }

    /**
     * AI-09 (T25b): notes that step {@code step}, passed over while a phase is saved, began with {@code count} of its
     * building standing (the start kit's included, as the order counts: a step is done when more stand).
     */
    private void skip(int step, int count) {
        long nibble = Math.min(count, 14) + 1L;
        memory.set(Slots.SKIPPED, (skips() & ~(0xFL << (4 * step))) | (nibble << (4 * step)));
    }

    /**
     * AI-09 (T25b): at the order's end, the first step passed over while a phase was saved whose building has not been
     * raised since (more stand than when it was passed over) that may be placed now; whether a placement went out. A
     * step done is forgotten, so a building lost later is the rebuilder's.
     */
    private boolean catchUp(AiView view, AiBudget budget, CommandSink sink, Base base) {
        for (int i = 0; i < BuildOrder.SKIPPABLE && i < script.build().size(); i++) {
            long nibble = (skips() >>> (4 * i)) & 0xF;
            StrategyScript.Step s = script.build().get(i);
            if (nibble == 0 || s.researches()) {
                continue;
            }
            int count = Placement.count(view, s.building());
            if (count > nibble - 1) {
                memory.set(Slots.SKIPPED, skips() & ~(0xFL << (4 * i)));
            } else if (!superfluous(view, s.building())
                    && !Placement.building(view, s.building())
                    && view.populationUsed() >= s.population()
                    && affordsBesideCentre(stepRequest(view, s.building(), i))
                    && placement.permitted(view, s.building())) {
                placement.place(
                        view,
                        budget,
                        sink,
                        base,
                        SiteJob.KIND_CATCH_UP,
                        s.building(),
                        s.near(),
                        stepRequest(view, s.building(), i));
                return true;
            }
        }
        return false;
    }

    /** The build order's request for step {@code step}'s {@code building}: held longer after a research step in the late game. */
    private Request stepRequest(AiView view, TemplateId building, int step) {
        boolean held = view.tick() >= 20L * script.depth().techs().from()
                && script.depth().hold() > 0
                && researchBefore(step);
        return request(held ? Treasury.STEP_HELD : Treasury.STEP, building);
    }

    /** Whether a research step comes before step {@code step} of the build order: its building is a later one. */
    private boolean researchBefore(int step) {
        for (int k = 0; k < step; k++) {
            if (script.build().get(k).researches()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the stock pays the build order's step {@code r} without spending a resource the civic centre being saved
     * for still lacks (M11 T8: the centre's request outranks the step; {@link TreasuryMode#LACKING}, so a step that
     * costs only what the centre already has in full, or nothing of what it lacks, goes ahead); plainly {@link
     * Treasury#affords} while no centre is saved for.
     */
    private boolean affordsBesideCentre(Request r) {
        Treasury treasury = board.treasury();
        return treasury.affords(r) && treasury.fits(r.cost(), TreasuryMode.LACKING, treasury.centre());
    }

    private Request request(int category, TemplateId building) {
        return board.treasury().request(Managers.BUILD, category, building.value(), board.price(building));
    }

    /**
     * Keeps what the stock is kept for standing while its owner is not asked to place it: the far dropsite (until it is
     * placed) and the build order's due step, each as of the tick it became due.
     */
    private void keepDue(AiView view) {
        if (!script.reserve()) {
            return;
        }
        Treasury treasury = board.treasury();
        if (memory.get(Slots.EXPAND_SINCE) != 0 && !script.dropsite().isEmpty()) {
            treasury.stand(
                    request(Treasury.DROPSITE, new TemplateId(script.dropsite())), memory.get(Slots.EXPAND_SINCE) - 1);
        }
        int step = (int) memory.get(Slots.STEP);
        long since = memory.get(Slots.DUE_SINCE);
        if (step >= script.build().size() || since == 0) {
            return;
        }
        StrategyScript.Step s = script.build().get(step);
        if (s.researches()) {
            TechDef tech = view.templates().tech(new TechId(s.research()));
            if (tech != null && (!tech.isPhase() || !view.needs(AiHint.LANDMARK_PHASE))) {
                treasury.stand(
                        treasury.request(
                                Managers.BUILD, Treasury.RESEARCH, tech.id().value(), board.price(tech)),
                        since - 1);
            }
        } else {
            treasury.stand(stepRequest(view, s.building(), step), since - 1);
        }
    }

    /** The build order's step is not due: nothing is kept for it. */
    private void clearDue() {
        memory.set(Slots.DUE_SINCE, 0);
        board.treasury().cancel(Managers.BUILD, Treasury.STEP, Treasury.STEP_HELD, Treasury.RESEARCH, Treasury.PHASE);
    }

    /**
     * Whether the rules its faction plays make {@code building} useless to it: a house under a fixed population, a
     * dropsite under direct delivery (the farmstead stays: it reseeds the fields).
     */
    private static boolean superfluous(AiView view, TemplateId building) {
        if (!view.needs(AiHint.NEEDS_HOUSING) && building.equals(view.civRole(CivRoles.HOUSE))) {
            return true;
        }
        return !view.needs(AiHint.NEEDS_DROPSITES) && view.isDropsite(building) && !view.is(building, "Farmstead");
    }

    /**
     * A research step (AI-05): done once the tech is researched or queued (or the set lacks it); due once the population
     * is reached, when {@code Research} goes out from a finished own building that holds it, as soon as the stock covers
     * the cost, again after {@value BuildOrder#RETRY} ticks if the server refused it (a requirement not yet met).
     */
    private void research(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            Base home,
            StrategyScript.Step s,
            int step,
            boolean waited) {
        TechDef tech = view.templates().tech(new TechId(s.research()));
        boolean landmarkPhase = tech != null && tech.isPhase() && view.needs(AiHint.LANDMARK_PHASE);
        if (tech == null || (landmarkPhase ? view.phase() >= tech.ordinal() : view.hasOrQueues(tech))) {
            memory.set(Slots.STEP, step + 1L);
            base(0);
            clearDue();
            return;
        }
        if (view.populationUsed() < s.population()) {
            return;
        }
        if (landmarkPhase) {
            landmark(view, budget, sink, home, waited);
            return;
        }
        if (memory.get(Slots.DUE_SINCE) == 0) {
            memory.set(Slots.DUE_SINCE, view.tick() + 1);
            keepDue(view);
        }
        Request request = board.treasury()
                .request(Managers.BUILD, Treasury.RESEARCH, tech.id().value(), board.price(tech));
        if (!waited || !board.treasury().affords(request)) {
            return;
        }
        for (BuildingView b : view.buildings()) {
            if (b.state() == BuildingStore.COMPLETE
                    && b.queue().size() < BuildingStore.QUEUE_MAX
                    && view.researches(b.template(), tech)
                    && budget.spend(10)) {
                memory.set(Slots.PLACED, view.tick() + 1);
                board.treasury().ask(request);
                sink.send(new Research(b.handle(), tech.id()));
                return;
            }
        }
    }

    /** Keeps the next landmark's price and uses the ordinary placement and crew selection path. */
    private boolean landmark(AiView view, AiBudget budget, CommandSink sink, Base home, boolean waited) {
        var next = view.nextLandmark();
        Treasury treasury = board.treasury();
        if (next == null || Placement.building(view, next.building())) {
            treasury.cancel(Managers.BUILD, Treasury.PHASE);
            return false;
        }
        Request request =
                treasury.request(Managers.BUILD, Treasury.PHASE, next.tech().value(), board.price(next.building()));
        treasury.stand(request);
        if (waited && affordsBesideCentre(request)) {
            placement.place(view, budget, sink, home, SiteJob.KIND_STEP, next.building(), "", request);
        }
        return true;
    }

    /**
     * AI-02's dropsites near resources: once the script's {@code dropsite} stands finished, for the first resource of
     * the ratio it takes that is running out near the own dropsites of it (under {@value #RUNNING_OUT} thousandths in
     * the nodes within {@value #FAR} blocks of them), one by the nearest node beyond within the sites' reach; with no
     * stock for it, the stock is kept for it (a standing {@link Treasury} request). One at a time. Whether it was placed or is waited for.
     */
    private boolean expand(AiView view, AiBudget budget, CommandSink sink, Base base) {
        TemplateId template = new TemplateId(script.dropsite());
        if (Placement.building(view, template)) {
            return false;
        }
        java.util.Set<String> takes = new java.util.TreeSet<>();
        for (BuildingView b : view.buildings()) {
            if (b.template().equals(template) && b.state() == BuildingStore.COMPLETE) {
                takes.addAll(b.dropsite());
            }
        }
        for (String resource : script.ratio().keySet()) {
            boolean town = townQueued();
            // before Town: one storehouse beyond the usual reach at most, and never into Town's price (QA-12)
            boolean remote = town || remoteDropsites(view, base, template) == 0;
            NodeView far = takes.contains(resource) ? farNode(view, base, resource, remote) : null;
            if (far == null
                    || (!town && !affordsWithTown(view, template))
                    || !placement.permitted(view, template, resource)) {
                continue;
            }
            Request request = request(Treasury.DROPSITE, template);
            if (!board.treasury().affords(request)) { // a dropsite is no step: the centre is not kept for beside it
                if (memory.get(Slots.EXPAND_SINCE) == 0) {
                    memory.set(Slots.EXPAND_SINCE, view.tick() + 1); // kept standing by keepDue: nothing else pays more
                }
                return true;
            }
            long since = memory.get(Slots.EXPAND_SINCE);
            memory.set(Slots.EXPAND_SINCE, 0);
            board.treasury().cancel(Managers.BUILD, Treasury.DROPSITE);
            boolean placed = placement.placeAt(
                    view,
                    budget,
                    sink,
                    base,
                    SiteJob.KIND_REMOTE,
                    template,
                    far.anchorX(),
                    far.anchorZ(),
                    true,
                    request);
            if (!placed && placement.searching(SiteJob.KIND_REMOTE)) {
                // the search goes on next think: what is kept for the dropsite stays kept meanwhile
                memory.set(Slots.EXPAND_SINCE, since == 0 ? view.tick() + 1 : since);
                if (script.reserve()) {
                    board.treasury().stand(request, memory.get(Slots.EXPAND_SINCE) - 1);
                }
            }
            return placed;
        }
        memory.set(Slots.EXPAND_SINCE, 0);
        board.treasury().cancel(Managers.BUILD, Treasury.DROPSITE);
        return false;
    }

    /** How many own buildings of {@code template} stand beyond the usual reach of the centre. */
    private static int remoteDropsites(AiView view, Base base, TemplateId template) {
        int n = 0;
        for (BuildingView b : view.buildings()) {
            Footprint f = b.footprint();
            if (b.template().equals(template)
                    && DetMath.length(f.anchorX() - base.x(), f.anchorZ() - base.z()) > SiteFinder.REACH) {
                n++;
            }
        }
        return n;
    }

    /** Whether the stock covers {@code template} and the build order's research step (Town) together. */
    private boolean affordsWithTown(AiView view, TemplateId template) {
        for (StrategyScript.Step s : script.build()) {
            if (s.researches()) {
                TechDef tech = view.templates().tech(new TechId(s.research()));
                if (tech == null) {
                    return true;
                }
                var landmark = tech.isPhase() && view.needs(AiHint.LANDMARK_PHASE) ? view.nextLandmark() : null;
                for (String r : view.resources()) {
                    long price = landmark == null ? view.cost(tech, r) : view.cost(landmark.building(), r);
                    if (view.stock(r) < view.cost(template, r) + price) {
                        return false;
                    }
                }
                return true;
            }
        }
        return true;
    }

    /** Whether the build order's research step (Town) is done: its stone is spent, and remote storehouses may go up (QA-12). */
    private boolean townQueued() {
        for (int k = 0; k < script.build().size(); k++) {
            if (script.build().get(k).researches()) {
                return memory.get(Slots.STEP) > k;
            }
        }
        return true;
    }

    /**
     * With {@code resource} running out near its own dropsites, its live node nearest the centre among those farther
     * from them and within {@link SiteFinder#REACH} of the centre, where a site may go; null otherwise.
     */
    private static @org.jspecify.annotations.Nullable NodeView farNode(
            AiView view, Base base, String resource, boolean remote) {
        NodeView best = null;
        double bestD = Double.POSITIVE_INFINITY;
        long near = 0;
        for (NodeView n : view.nodes()) {
            if (!n.resource().equals(resource)
                    || n.amount() <= 0
                    || n.kind() == MaterialKind.CROP
                    || n.kind() == MaterialKind.CARCASS
                    || n.kind() == MaterialKind.FISH) {
                continue;
            }
            if (toDropsite(view, resource, n.anchorX(), n.anchorZ()) <= FAR) {
                near += n.amount();
                continue;
            }
            double d = DetMath.length(n.anchorX() - base.x(), n.anchorZ() - base.z());
            if (d < bestD
                    && d <= (remote ? REMOTE_REACH : SiteFinder.REACH)
                    && view.explored(n.anchorX(), n.anchorZ())) {
                bestD = d;
                best = n;
            }
        }
        return near < RUNNING_OUT ? best : null;
    }

    /** How far (x, z) lies from the nearest own building, in any state, that takes {@code resource}: to its edge. */
    private static double toDropsite(AiView view, String resource, double x, double z) {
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
}
