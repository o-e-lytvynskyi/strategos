package dev.strategos.core.sim.prod;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.QueueEntry;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.Notice;
import dev.strategos.core.sim.OrderReceived;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.Construction;
import dev.strategos.core.sim.build.Placing;
import dev.strategos.core.sim.civ.MercenaryRule;
import dev.strategos.core.sim.civ.PopulationRule;
import dev.strategos.core.sim.econ.Dropsites;
import dev.strategos.core.sim.econ.Fields;
import dev.strategos.core.sim.econ.Livestock;
import dev.strategos.core.sim.econ.Shoals;
import dev.strategos.core.sim.garrison.Garrisons;
import dev.strategos.core.sim.order.OrderKind;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Training (PROD-01, ECO-06, PROD-03, 04 §11.5): a finished building's queue trains its head entry, which takes its
 * population when it starts, or waits with a "housing needed" notice, told once, keeping its progress; trained for its
 * {@code Cost/time}, the unit appears at the cell outside the footprint nearest the blueprint's door and takes the
 * building's rally orders. A batch (PROD-02) is one entry of up to five: their population taken together, trained for
 * the unit's time × count^e (e the building's {@code Trainer/batchExponent}, 0.8 by default), rounded to ticks once,
 * all of them appearing together. A building's housing counts while it stands finished.
 */
@CoreApi
public final class Production {
    /** The token path of what a building trains. */
    public static final String TRAINER = "Trainer/units";

    private Production() {}

    /**
     * Whether building {@code handle} trains template {@code template}: its {@code Trainer/units} names it, and its
     * owner's civilisation has the template in its roster (a captured building trains its new owner's, CIV-01).
     */
    public static boolean trains(MatchState s, int handle, int template) {
        BuildingStore b = s.buildings();
        return trains(s, b.faction(handle), b.template(handle), template);
    }

    /** The trainee list of a building template under its owner's rules. */
    public static boolean trains(MatchState s, int faction, int building, int template) {
        if (!s.civs().hasTemplate(faction, template)) {
            return false;
        }
        var unit = s.templates().byIndex(template).id();
        var hire = s.civs().rules(faction).mercenary().hire(unit);
        if (hire != null) {
            return hire.building().equals(s.templates().byIndex(building).id());
        }
        int path = s.stats().tokenPath(TRAINER);
        List<String> units = path < 0 ? null : s.stats().blockTokens(building, faction, path);
        return units != null && units.contains(unit.value());
    }

    /** The price of one trainee, in match resource order. The same contract is used on cancellation. */
    public static long[] cost(MatchState s, int faction, int template) {
        MercenaryRule rule = s.civs().rules(faction).mercenary();
        var hire = rule.hire(s.templates().byIndex(template).id());
        if (hire == null) {
            return s.costs().of(s.stats(), template, faction);
        }
        long[] cost = new long[s.treasury().resources()];
        cost[s.config().rules().economy().indexOf(rule.resource())] = hire.cost();
        return cost;
    }

    /** Mercenary orders at the cap are refused before payment. The queue still reserves population on start. */
    public static boolean hireFits(MatchState s, int faction, int template, int count) {
        var rules = s.civs().rules(faction);
        return rules.mercenary().hire(s.templates().byIndex(template).id()) == null
                || rules.population().fits(s.population(), faction, s.templatePopulation(template, faction) * count);
    }

    /** The path of a building's batch exponent (PROD-02). */
    public static final String BATCH_EXPONENT = "Trainer/batchExponent";

    /** The default batch exponent: five train in 5^0.8, about 3.6, units' time. */
    public static final double DEFAULT_BATCH_EXPONENT = 0.8;

    /** The ticks an entry of {@code template} trains for: its {@code Cost/time} seconds, at least one tick. */
    public static long ticks(MatchState s, int template, int faction) {
        int path = s.stats().path(Construction.TIME);
        double seconds = path < 0 ? Double.NaN : s.stats().blockValue(template, faction, path);
        return Double.isFinite(seconds) && seconds > 0 ? Math.max(1, Math.round(seconds * 20)) : 1;
    }

    /**
     * The ticks building {@code handle}'s entry of {@code count} of {@code template} trains for (PROD-02): the unit's
     * seconds × 20 × count^e, rounded once; a single entry's are {@link #ticks}.
     */
    public static long ticks(MatchState s, int handle, int template, int count) {
        if (QueueEntry.isTech(template)) { // a tech entry (TECH-01): the tech's own time
            TechDef tech = Techs.of(s, template);
            return tech == null ? 1 : tech.ticks();
        }
        if (Upgrades.isUpgrade(s, template)) { // an upgrade entry (BLD-12): the building's own Upgrade/time
            return Upgrades.ticks(s, handle);
        }
        BuildingStore b = s.buildings();
        int faction = b.faction(handle);
        var hire = s.civs()
                .rules(faction)
                .mercenary()
                .hire(s.templates().byIndex(template).id());
        if (hire != null) {
            return (long) hire.ticks() * count;
        }
        if (count <= 1) {
            return ticks(s, template, faction);
        }
        int path = s.stats().path(Construction.TIME);
        double seconds = path < 0 ? Double.NaN : s.stats().blockValue(template, faction, path);
        if (!(Double.isFinite(seconds) && seconds > 0)) {
            return 1;
        }
        return Math.max(1, Math.round(seconds * 20 * DetMath.pow(count, exponent(s, handle))));
    }

    /** Building {@code handle}'s batch exponent: its {@code Trainer/batchExponent}, else {@value #DEFAULT_BATCH_EXPONENT}. */
    static double exponent(MatchState s, int handle) {
        BuildingStore b = s.buildings();
        int path = s.stats().path(BATCH_EXPONENT);
        double v = path < 0 ? Double.NaN : s.stats().blockValue(b.template(handle), b.faction(handle), path);
        return Double.isFinite(v) && v > 0 && v <= 1 ? v : DEFAULT_BATCH_EXPONENT;
    }

    /** What building {@code handle} houses: its {@code Housing/capacity}, 0 for none. */
    public static int housing(MatchState s, int handle) {
        BuildingStore b = s.buildings();
        int path = s.stats().path(Population.HOUSING);
        double v = path < 0 ? Double.NaN : s.stats().blockValue(b.template(handle), b.faction(handle), path);
        return Double.isFinite(v) && v > 0 ? (int) Math.round(v) : 0;
    }

    /** One tick of building {@code handle}'s queue. */
    public static void step(MatchState s, int handle) {
        BuildingStore b = s.buildings();
        if (b.state(handle) != BuildingStore.COMPLETE || b.queues().queueSize(handle) == 0) {
            return;
        }
        int faction = b.faction(handle);
        int template = b.queues().queue(handle)[0];
        if (QueueEntry.isTech(template)) {
            stepTech(s, handle, template);
            return;
        }
        if (Upgrades.isUpgrade(s, template)) {
            Upgrades.step(s, handle, template);
            return;
        }
        int count = b.queues().batch(handle, 0);
        Population pop = s.population();
        if (!b.queues().reserved(handle)) {
            int need = s.templatePopulation(template, faction) * count;
            PopulationRule rule = s.civs().rules(faction).population();
            boolean free = need == 0 && Livestock.isFauna(s.templates(), template); // an animal takes no room (ECO-12)
            if (!free && !rule.fits(pop, faction, need)) {
                if (!b.queues().waiting(handle)) {
                    b.queues().setWaiting(handle, true);
                    s.outputs().add(new Notice(new FactionSlot(faction), rule.refusal(), handle, ""));
                }
                return; // it keeps its progress
            }
            pop.add(faction, need);
            b.queues().setReserved(handle, true);
            b.queues().setWaiting(handle, false);
        }
        long done = b.queues().trained(handle) + 1;
        b.queues().setTrained(handle, done);
        if (done < ticks(s, handle, template, count)) {
            return;
        }
        var mobility = dev.strategos.core.sim.nav.MobilityClass.of(
                s.templates().byIndex(template).mobility());
        int[] door = door(s, handle, mobility);
        if (door == null) {
            return; // walled in: it waits at the door for ground to free
        }
        pop.remove(faction, s.templatePopulation(template, faction) * count); // the reservation becomes the units' own
        b.queues().dequeue(handle, 0);
        double floor = Placing.floor(s.surfaces(mobility), s.config().bounds(), door[0], door[1]);
        double y = Double.isNaN(floor) ? s.config().bounds().flatFloorY() : floor;
        boolean animal = Livestock.isFauna(s.templates(), template);
        for (int n = 0; n < count; n++) { // a batch steps out together, the crowd spreading it
            if (animal) {
                spawnAnimal(s, handle, template, door, y);
                continue;
            }
            int unit = s.spawnUnit(template, faction, door[0] + 0.5, y, door[1] + 0.5, 0f);
            rally(s, handle, unit);
        }
        s.outputs()
                .add(new Notice(
                        new FactionSlot(faction),
                        NoticeKind.TRAINED,
                        handle,
                        s.templates().byIndex(template).id().value()));
    }

    /**
     * A trained animal (ECO-12) steps out as Gaia's, kept inside the match, with its meat node; a domestic one is
     * recorded in its trainer's owner's herd. It ignores every rally kind: it stays at the door, where its meat node is.
     */
    private static void spawnAnimal(MatchState s, int building, int template, int[] door, double y) {
        MatchBounds bounds = s.config().bounds();
        Vec2d at = bounds.clamp(new Vec2d(door[0] + 0.5, door[1] + 0.5), 0.5);
        int animal = s.spawnUnit(template, s.gaia(), at.x(), y, at.z(), 0f);
        if (Livestock.spawn(s, animal) != 0) {
            s.play().herds().set(animal, s.buildings().faction(building));
        }
    }

    /** A tech at the head (TECH-01) needs no population and no door: it takes its time, then the faction has it. */
    private static void stepTech(MatchState s, int handle, int entry) {
        BuildingStore b = s.buildings();
        TechDef tech = Techs.of(s, entry);
        if (tech == null) { // a content change retired it: the entry goes, the cost is unknown
            b.queues().dequeue(handle, 0);
            return;
        }
        long done = b.queues().trained(handle) + 1;
        b.queues().setTrained(handle, done);
        if (done < tech.ticks()) {
            return;
        }
        b.queues().dequeue(handle, 0);
        Techs.complete(s, b.faction(handle), tech);
    }

    /** The free cell outside the footprint nearest the blueprint's door, or its middle without one; null for none. */
    public static int @Nullable [] door(MatchState s, int handle) {
        return door(s, handle, dev.strategos.core.sim.nav.MobilityClass.INFANTRY);
    }

    private static int @Nullable [] door(MatchState s, int handle, dev.strategos.core.sim.nav.MobilityClass mobility) {
        Blueprint bp = s.blueprintOf(handle);
        Footprint at = s.footprintOf(handle);
        Blueprint.Marker m = bp.marker("door");
        if (m == null) {
            m = bp.marker("spawn");
        }
        int cx = m == null ? at.anchorX() + at.spanX() / 2 : at.worldX(m.x(), m.z());
        int cz = m == null ? at.anchorZ() + at.spanZ() / 2 : at.worldZ(m.x(), m.z());
        return Construction.nearestFree(s, at, cx, cz, mobility);
    }

    /** New unit {@code unit} takes building {@code handle}'s rally orders: walk there, gather there, go to it, or garrison in it. */
    static void rally(MatchState s, int handle, int unit) {
        BuildingStore b = s.buildings();
        int i = Handle.index(unit);
        double x = b.queues().rallyX(handle);
        double z = b.queues().rallyZ(handle);
        int target = b.queues().rallyTarget(handle);
        switch (b.queues().rallyKind(handle)) {
            case BuildingStore.RALLY_POINT -> s.orders().replace(i, OrderKind.MOVE, x, z, 0, 0);
            case BuildingStore.RALLY_NODE -> {
                if (target >= 1
                        && target <= s.nodes().count()
                        && s.canGather(i, s.nodes().resource(target), s.nodes().subtype(target))
                        && Shoals.mayWork(s, i, target)
                        && Livestock.mayWork(s, target, s.identity().faction(i))) { // not a rival's live herd (ECO-12)
                    s.orders().replace(i, OrderKind.GATHER, x, z, 0, 0, target);
                } else {
                    s.orders().replace(i, OrderKind.MOVE, x, z, 0, 0);
                }
            }
            case BuildingStore.RALLY_BUILDING -> {
                if (!b.alive(target)) {
                    return;
                }
                int[] door = Garrisons.door(s, target);
                if (door != null && Garrisons.admits(s, i, target) && !Garrisons.full(s, target)) {
                    // an own or allied holder with room: walk to its door and go in (BLD-10)
                    s.orders().replace(i, OrderKind.GARRISON, door[0] + 0.5, door[1] + 0.5, 0, 0, target);
                    break;
                }
                double[] edge = Dropsites.dropPoint(
                        s, target, s.motion().x(i), s.motion().z(i), s.mobility(i));
                MatchBounds bounds = s.config().bounds();
                s.orders()
                        .replace(
                                i,
                                OrderKind.MOVE,
                                Math.max(0.5, Math.min(bounds.sizeX() - 0.5, edge[0])),
                                Math.max(0.5, Math.min(bounds.sizeZ() - 0.5, edge[1])),
                                0,
                                0);
            }
            default -> {
                return; // no rally point: it stands at the door
            }
        }
        s.bus().publish(new OrderReceived(unit));
    }

    /**
     * Building {@code handle} now stands finished: its housing counts, a field starts to ripen, and a farmstead sows its
     * reach by itself until its owner turns that off (ECO-17).
     */
    public static void finished(MatchState s, int handle) {
        s.population().house(s.buildings().faction(handle), housing(s, handle));
        if (Fields.reach(s, handle) > 0) {
            s.buildings().setAutoReseed(handle, true);
        }
        if (Fields.isField(s, s.buildings().template(handle), s.buildings().faction(handle))) {
            Fields.create(s, handle); // a field's crop starts to ripen (ECO-09)
        }
    }

    /**
     * Building {@code handle} goes: its housing no longer counts, its queue is refunded and its head's reservation
     * given back.
     */
    public static void lost(MatchState s, int handle) {
        BuildingStore b = s.buildings();
        int faction = b.faction(handle);
        if (b.state(handle) == BuildingStore.COMPLETE && faction < s.gaia()) { // Gaia houses nobody (TERR-04)
            s.population().unhouse(faction, housing(s, handle));
        }
        Fields.lost(s, handle);
        while (b.queues().queueSize(handle) > 0) {
            cancel(s, handle, b.queues().queueSize(handle) - 1); // a building turned Gaia has none (TERR-04)
        }
    }

    /** Entry {@code index} of building {@code handle}'s queue is cancelled: its cost refunded, its reservation freed. */
    public static void cancel(MatchState s, int handle, int index) {
        BuildingStore b = s.buildings();
        int faction = b.faction(handle);
        int count = b.queues().batch(handle, index);
        if (QueueEntry.isTech(
                b.queues().queue(handle)[index])) { // a tech entry (TECH-01): its cost back, no population
            TechDef tech = Techs.of(s, b.queues().dequeue(handle, index));
            if (tech != null) {
                s.treasury().refund(faction, s.costs().ofTech(tech));
            }
            return;
        }
        if (Upgrades.isUpgrade(s, b.queues().queue(handle)[index])) { // an upgrade entry (BLD-12): its cost back
            long[] upgrade = Upgrades.cost(s, handle);
            b.queues().dequeue(handle, index);
            s.treasury().refund(faction, upgrade);
            return;
        }
        if (index == 0 && b.queues().reserved(handle)) {
            s.population().remove(faction, s.templatePopulation(b.queues().queue(handle)[0], faction) * count);
        }
        int template = b.queues().dequeue(handle, index);
        long[] cost = cost(s, faction, template);
        for (int r = 0; r < cost.length; r++) {
            cost[r] = Math.multiplyExact(cost[r], count);
        }
        s.treasury().refund(faction, cost);
    }

    /** Counts every faction's population afresh from the state: a restored match's counters. */
    public static void recount(MatchState s) {
        Population pop = s.population();
        pop.reset();
        for (int i = 0; i < s.entities().highWater(); i++) {
            if (s.entities().aliveAt(i) && s.identity().faction(i) != s.gaia()) { // Gaia has no population (ECO-16)
                pop.add(s.identity().faction(i), s.unitPopulation(i));
            }
        }
        BuildingStore b = s.buildings();
        for (int handle : b.handles()) {
            int faction = b.faction(handle);
            if (faction >= s.gaia()) {
                continue; // Gaia has no population and no queue (ECO-16, TERR-04), whatever it holds
            }
            if (b.state(handle) == BuildingStore.COMPLETE) {
                pop.house(faction, housing(s, handle));
            }
            if (b.queues().queueSize(handle) > 0
                    && b.queues().reserved(handle)
                    && !QueueEntry.isTech(b.queues().queue(handle)[0])) {
                pop.add(
                        faction,
                        s.templatePopulation(b.queues().queue(handle)[0], faction)
                                * b.queues().batch(handle, 0));
            }
        }
    }
}
