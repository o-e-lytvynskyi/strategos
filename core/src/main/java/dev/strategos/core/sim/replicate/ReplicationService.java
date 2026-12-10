package dev.strategos.core.sim.replicate;

import dev.strategos.core.content.AbilityDef;
import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.PromotionDef;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.ValuePath;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.DepositState;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.protocol.RelicState;
import dev.strategos.core.protocol.UiQuery;
import dev.strategos.core.protocol.UnitDetail;
import dev.strategos.core.protocol.UnitHud;
import dev.strategos.core.protocol.UnitSummary;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Stance;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.econ.Deposits;
import dev.strategos.core.sim.econ.FactionTreasury;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.order.OrderQueues;
import dev.strategos.core.sim.stats.StatBreakdown;
import dev.strategos.core.sim.victory.Relics;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * Builds a faction's tier-2 frame (NET-08, 04 §12.4) from the core's queries after a step: its own units, and enemy
 * units only while {@link Visibility} says it sees them; a null viewer is an observer and gets every unit. Plain Java
 * over the queries, so a frame's fog properties are checked in L1, and nothing it does reaches the hashed state.
 */
@CoreApi
public final class ReplicationService {
    private ReplicationService() {}

    public static UnitSummary summary(
            MatchQueries q, int matchId, @Nullable FactionSlot viewer, Visibility visibility) {
        List<UnitSummary.Entry> entries = new ArrayList<>();
        for (int handle : q.unitHandles()) {
            UnitView unit = q.unit(handle);
            if (unit == null) {
                continue;
            }
            boolean own = viewer != null && unit.faction().equals(viewer);
            if (viewer == null || own || visibility.sees(viewer, unit)) {
                entries.add(UnitSummary.Entry.at(
                        Handle.index(handle),
                        unit.faction().value(),
                        unit.templateIndex(),
                        stateCode(unit.state()),
                        unit.x(),
                        unit.z(),
                        own ? q.formationOf(handle) : 0,
                        own && q.holdsStandingOrder(handle)));
                if (entries.size() == UnitSummary.MAX_UNITS) {
                    break;
                }
            }
        }
        return new UnitSummary(matchId, q.tick(), entries);
    }

    /**
     * The buildings {@code viewer} knows of (BLD-01): every building until fog (M6); its own with the owner's fields,
     * which stay empty until production (PROD-01) and rally points (PROD-03) fill them; null {@code viewer}, an
     * observer, sees every building as no one's own.
     */
    public static BuildingState buildingState(MatchQueries q, int matchId, @Nullable FactionSlot viewer) {
        return buildingState(q, matchId, viewer, ignored -> true);
    }

    /**
     * As {@link #buildingState(MatchQueries, int, FactionSlot)}, filtering buildings by {@code visible} before
     * enforcing {@link BuildingState#MAX_BUILDINGS} so hidden low-ID buildings cannot crowd out visible ones.
     */
    public static BuildingState buildingState(
            MatchQueries q, int matchId, @Nullable FactionSlot viewer, Predicate<BuildingView> visible) {
        List<BuildingState.Entry> out = new ArrayList<>();
        for (BuildingView b : q.buildings()) {
            if (!visible.test(b)) {
                continue;
            }
            if (out.size() == BuildingState.MAX_BUILDINGS) {
                break;
            }
            boolean own = viewer != null && viewer.value() == b.faction();
            int template = q.templates().byId(b.template()) == null
                    ? -1
                    : java.util.Objects.requireNonNull(q.templates().byId(b.template()))
                            .netIndex();
            out.add(new BuildingState.Entry(
                    b.handle(),
                    template,
                    b.faction(),
                    b.footprint().anchorX(),
                    b.footprint().anchorZ(),
                    b.footprint().rotation(),
                    b.baseY(),
                    b.state(),
                    (int) b.progress(),
                    UnitHud.Entry.health(b.hitPoints(), b.maxHitPoints()),
                    own,
                    own ? b.queue() : List.of(),
                    own && b.rallyKind() != BuildingStore.RALLY_NONE,
                    own ? (int) Math.floor(b.rallyX()) : 0,
                    own ? (int) Math.floor(b.rallyZ()) : 0,
                    own && !b.queue().isEmpty() ? (int) b.trained() : 0,
                    own && b.fieldAmount() >= 0 ? (int) Math.min(Integer.MAX_VALUE - 1, b.fieldAmount()) : -1,
                    own && b.fieldAmount() >= 0 ? (int) Math.min(Integer.MAX_VALUE, b.fieldRipening()) : 0,
                    own && b.autoReseed(),
                    own ? b.batches() : List.of(),
                    b.captureShares()));
        }
        return new BuildingState(matchId, q.tick(), out);
    }

    /**
     * The match's deposits (ECO-08), the same for every viewer: each one's corner, resource and what it has left of its
     * most, in whole units rounded up.
     */
    public static DepositState depositState(MatchQueries q, int matchId) {
        return depositState(q, matchId, ignored -> true);
    }

    /**
     * As {@link #depositState(MatchQueries, int)}, filtering deposits by {@code visible} before enforcing
     * {@link DepositState#MAX_DEPOSITS} so hidden low-ID deposits cannot crowd out visible ones.
     */
    public static DepositState depositState(MatchQueries q, int matchId, Predicate<Footprint> visible) {
        List<DepositState.Entry> out = new ArrayList<>();
        for (NodeView n : q.nodes()) {
            Blueprint b = n.template() < 0 ? null : q.templates().blueprint(n.template());
            if (n.kind() != MaterialKind.DEPOSIT || b == null) {
                continue;
            }
            Footprint at = Deposits.footprint(b, n.anchorX(), n.anchorZ());
            if (!visible.test(at)) {
                continue;
            }
            if (out.size() == DepositState.MAX_DEPOSITS) {
                break;
            }
            int most = (int) Math.min(Integer.MAX_VALUE, (n.most() + 999) / 1000);
            out.add(new DepositState.Entry(
                    n.id(),
                    n.template(),
                    at.anchorX(),
                    at.anchorZ(),
                    Math.max(0, q.config().rules().economy().indexOf(n.resource())),
                    (int) Math.min(most, (n.amount() + 999) / 1000),
                    most));
        }
        return new DepositState(matchId, q.tick(), out);
    }

    /**
     * The match's relics (MATCH-10, T12): every one, whatever the fog, at its position rounded to a quarter block so a
     * carrier's steady walk is a change every few ticks, not every one.
     */
    public static RelicState relicState(MatchQueries q, int matchId) {
        List<RelicState.Entry> out = new ArrayList<>();
        for (Relics.View v : q.relics()) {
            out.add(new RelicState.Entry(v.id(), v.kind(), v.holder(), quarter(v.x()), quarter(v.y()), quarter(v.z())));
        }
        return new RelicState(matchId, q.tick(), out);
    }

    private static float quarter(double v) {
        return Math.round(v * 4) / 4f;
    }

    /**
     * Faction {@code faction}'s {@code faction_state} (ECO-01): its treasury's stock, gathered and spent per resource,
     * its population and cap (ECO-06), its idle workers and its gatherers per resource (ECO-05), its researched techs and
     * its phase (UI-13).
     */
    public static FactionState factionState(MatchQueries q, int matchId, FactionSlot faction) {
        FactionTreasury t = q.treasury(faction);
        int n = t.stock().size();
        int[] counted = q.workers(faction);
        List<Integer> workers = new ArrayList<>(n);
        for (int r = 0; r < n; r++) {
            workers.add(r < counted.length - 1 ? counted[r] : 0);
        }
        List<Integer> researched = new ArrayList<>();
        int phase = q.phase(faction); // UI-13: the faction's phase, by its civilisation's rule
        for (TechId id : q.researched(faction)) { // and the techs by net index
            TechDef tech = q.templates().tech(id);
            if (tech != null) {
                researched.add(tech.netIndex());
            }
        }
        return new FactionState(
                matchId,
                faction.value(),
                q.tick(),
                t.stock(),
                t.gathered(),
                t.spent(),
                q.populationUsed(faction),
                q.populationCap(faction),
                counted[counted.length - 1],
                workers,
                researched,
                phase,
                t.prices());
    }

    /**
     * The details a {@code ui_query} asked for (NET-08.4): the viewer's own live units among {@code handles}, in their
     * order; another faction's unit, or a dead one, is left out. An observer (no viewer) gets any faction's.
     */
    public static UnitDetail detail(MatchQueries q, int matchId, @Nullable FactionSlot viewer, List<Integer> handles) {
        return detail(q, matchId, viewer, handles, Visibility.ALL);
    }

    /**
     * As {@link #detail(MatchQueries, int, FactionSlot, List)}, with each unit's current attack target (CMB-17): the
     * index of the unit its current order attacks, left out when that unit is dead or {@code visibility} hides it from
     * {@code viewer}.
     */
    public static UnitDetail detail(
            MatchQueries q, int matchId, @Nullable FactionSlot viewer, List<Integer> handles, Visibility visibility) {
        List<UnitDetail.Unit> units = new ArrayList<>();
        ValuePath room = q.templates().valuePaths().byPath(CorePaths.GARRISON_CAPACITY);
        for (int handle : handles) {
            UnitView unit = q.unit(handle);
            if (unit == null
                    || (viewer != null && !unit.faction().equals(viewer))
                    || units.size() == UiQuery.MAX_HANDLES) {
                continue;
            }
            List<UnitDetail.Order> orders = new ArrayList<>();
            int target = UnitDetail.NO_TARGET;
            for (OrderQueues.Order o : q.orders(handle)) {
                if (orders.isEmpty() && o.target() != 0 && OrderKind.attacks(o.kind())) {
                    UnitView attacked = q.unit(o.target());
                    if (attacked != null
                            && (viewer == null
                                    || attacked.faction().equals(viewer)
                                    || visibility.sees(viewer, attacked))) {
                        target = Handle.index(o.target());
                    }
                }
                orders.add(new UnitDetail.Order(o.kind(), (float) o.x(), (float) o.z()));
            }
            StatBreakdown speed = q.stats(handle, CorePaths.WALK_SPEED);
            Stance stance = q.explicitStance(handle);
            List<UnitDetail.Cooldown> resting = new ArrayList<>();
            for (AbilityDef def : q.templates().abilitiesOf(unit.templateIndex())) {
                int left = q.abilityCooldown(handle, def.id());
                if (left > 0) {
                    resting.add(new UnitDetail.Cooldown(q.templates().abilityIndex(def.id()), left));
                }
            }
            units.add(new UnitDetail.Unit(
                    handle,
                    unit.templateIndex(),
                    stateCode(unit.state()),
                    (float) q.hitPoints(handle),
                    (float) q.maxHitPoints(handle),
                    speed == null ? 0 : (float) speed.result(),
                    orders,
                    q.carriedResource(handle),
                    q.carriedAmount(handle),
                    target,
                    stance == null ? UnitDetail.NO_STANCE : stance.code(),
                    resting,
                    standing(q, handle, unit.templateIndex()),
                    holds(q.templates(), room, unit.templateIndex())
                            ? q.garrisonOccupants(handle).length
                            : UnitDetail.NO_CARGO));
        }
        return new UnitDetail(matchId, q.tick(), units);
    }

    /**
     * Whether a unit of {@code template} is a hull that holds units (UNIT-08): its template's own capacity is above 0. A
     * cheap table read, no allocation, for the units that are not (every one of the frame but a transport).
     */
    private static boolean holds(TemplateSet templates, @Nullable ValuePath capacity, int template) {
        return capacity != null && templates.value(template, capacity.id()) > 0;
    }

    /** A unit's rank and what the next needs (CMB-11), none for a unit that has earned nothing. */
    private static UnitDetail.Standing standing(MatchQueries q, int handle, int template) {
        int rank = q.rank(handle);
        long earned = q.experience(handle);
        if (rank == 0 && earned == 0) {
            return UnitDetail.Standing.NONE;
        }
        PromotionDef def = q.templates().promotion(template);
        long next = def == null || rank >= def.count() ? 0 : def.thresholds().get(rank);
        return new UnitDetail.Standing(rank, earned, next);
    }

    /** A state's code in a summary entry: IDLE 0, WALKING 1, COMBAT 2, GATHERING 3, BUILDING 4, GARRISONED 5. */
    public static int stateCode(UnitState state) {
        return switch (state) {
            case IDLE -> 0;
            case WALKING -> 1;
            case COMBAT -> 2;
            case GATHERING -> 3;
            case BUILDING -> 4;
            case GARRISONED -> 5;
        };
    }
}
