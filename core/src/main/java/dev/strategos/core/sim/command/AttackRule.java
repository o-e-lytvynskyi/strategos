package dev.strategos.core.sim.command;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.CommandKind;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.OrderReceived;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.combat.Engagement;
import dev.strategos.core.sim.combat.Siege;
import dev.strategos.core.sim.econ.HerdStore;
import dev.strategos.core.sim.econ.Livestock;
import dev.strategos.core.sim.econ.NodeStore;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.order.OrderQueues;

/**
 * Attack (ORD-04): each owned unit with a melee attack gets the player's attack on the target, joined to its queue by
 * the command's mode, and chases it until it dies or the order ends. A target that is not a live unit is refused as
 * unknown, as a hidden one will be (04 §7.3); one of the issuer's own faction as an invalid argument; a unit with no
 * melee attack as unsupported, unless the target is an animal and it gathers meat: then it gets a gather order on the
 * animal's meat, which slaughters it first (ECO-16). A building as the target is burned by the units with a torch
 * (CMB-03), or a log (CMB-09), unless the unit's restricted classes name the building's. A unit whose melee attack
 * restricts a class refuses a target of it. A forced attack (ORD-05) may also target the issuer's own units and buildings, never Gaia's animals, which
 * are gathered. Locked teams refuse all allied targets.
 */
final class AttackRule implements CommandRule<Attack> {
    @Override
    public CommandKind<Attack> kind() {
        return CommandKinds.ATTACK;
    }

    @Override
    public CommandResult apply(CommandEnvelope envelope, Attack attack, MatchState state) {
        UnitSet units = attack.units();
        if (units.size() == 0) {
            return Tally.rejectAll(envelope, kind(), 0, RejectReason.INVALID_ARGUMENT);
        }
        int target = attack.target();
        if (BuildingStore.isBuilding(target)) {
            return building(envelope, attack, state);
        }
        if (Engagement.gone(state, target)
                || (Ownership.enforcesTargetVisibility(state)
                        && !Ownership.unitVisible(envelope.issuer(), target, state))) {
            return Tally.rejectAll(envelope, kind(), units.size(), RejectReason.UNKNOWN_TARGET);
        }
        int t = Handle.index(target);
        if (attack.force() && state.identity().faction(t) == state.gaia()) {
            return Tally.rejectAll(envelope, kind(), units.size(), RejectReason.INVALID_ARGUMENT);
        }
        double x = state.motion().x(t);
        double z = state.motion().z(t);
        int targetFaction = state.identity().faction(t);
        int meat = targetFaction == state.gaia() ? Livestock.nodeOf(state, target) : 0; // an animal (ECO-16)
        NodeStore nodes = state.nodes();
        OrderQueues orders = state.orders();
        Tally tally = new Tally();
        for (int k = 0; k < units.size(); k++) {
            int handle = units.get(k);
            RejectReason reason = Ownership.check(envelope.issuer(), handle, state);
            if (reason != null) {
                tally.reject(reason);
                continue;
            }
            int i = Handle.index(handle);
            if (i == t || friendlyTarget(state, i, targetFaction, attack.force())) {
                tally.reject(RejectReason.INVALID_ARGUMENT);
                continue;
            }
            if (state.diplomacy().neutral(state.identity().faction(i), targetFaction)) {
                tally.reject(RejectReason.NOT_HOSTILE); // a neutral is never fired on without war, force or not
                continue;
            }
            if (state.stats().restricts(i, state.stats().classes(t))) {
                tally.reject(RejectReason.UNSUPPORTED); // a ram's blows are for buildings (CMB-09)
                continue;
            }
            // a domestic animal (ECO-12) is its herd owner's to slaughter: a fighter of the owner's that gathers meat
            // slaughters it too, and nobody else's gatherer may
            int herd = meat == 0 ? HerdStore.NONE : state.play().herds().owner(target);
            boolean foreign = herd != HerdStore.NONE && herd != state.identity().faction(i);
            boolean slaughter = meat != 0
                    && !foreign
                    && (!state.stats().canAttack(i) || herd != HerdStore.NONE)
                    && state.canGather(i, nodes.resource(meat), nodes.subtype(meat));
            if (!state.stats().canAttack(i) && !slaughter) {
                tally.reject(RejectReason.UNSUPPORTED);
                continue;
            }
            if (!slaughter && !state.stats().canMelee(i) && state.stats().canRanged(i)) {
                double minRange = state.stats().deploy().minRange(i);
                if (minRange > 0 && Engagement.gap(state, i, t) < minRange - 1e-9) {
                    tally.reject(RejectReason.BELOW_MIN_RANGE);
                    continue;
                }
            }
            // a gatherer that cannot fight is sent to the animal's meat: it slaughters it, then gathers it
            int kind = slaughter ? OrderKind.GATHER : OrderKind.ATTACK;
            int to = slaughter ? meat : target;
            double ox = slaughter ? nodes.anchorX(meat) : x;
            double oz = slaughter ? nodes.anchorZ(meat) : z;
            int before = orders.size(i);
            boolean joined = switch (attack.mode()) {
                case REPLACE -> {
                    orders.replace(i, kind, ox, oz, 0, 0, to);
                    yield true;
                }
                case QUEUE -> orders.queue(i, kind, ox, oz, 0, 0, to);
                case PUSH_FRONT -> orders.pushFront(i, kind, ox, oz, 0, 0, to);
            };
            if (!joined) {
                tally.reject(RejectReason.QUEUE_FULL);
                continue;
            }
            if (attack.mode() != QueueMode.QUEUE || before == 0) {
                state.bus().publish(new OrderReceived(handle));
            }
            tally.accept();
        }
        return tally.result(envelope, kind());
    }

    private static boolean friendlyTarget(MatchState state, int attacker, int targetFaction, boolean force) {
        int attackerFaction = state.identity().faction(attacker);
        return (state.diplomacy().teamPlay() && state.diplomacy().alliedFactions(attackerFaction, targetFaction))
                || (attackerFaction == targetFaction && !force);
    }

    /**
     * An attack on a building (CMB-03, CMB-09, CMB-15): ranged {@code Siege} units (catapults) fire at range
     * ({@link OrderKind#ATTACK}); other units with a torch or log burn it ({@link OrderKind#BURN}).
     */
    private CommandResult building(CommandEnvelope envelope, Attack attack, MatchState state) {
        UnitSet units = attack.units();
        int target = attack.target();
        BuildingStore buildings = state.buildings();
        if (!buildings.alive(target)
                || (Ownership.enforcesTargetVisibility(state)
                        && !Ownership.buildingVisible(envelope.issuer(), target, state))) {
            return Tally.rejectAll(envelope, kind(), units.size(), RejectReason.UNKNOWN_TARGET);
        }
        Footprint at = state.footprintOf(target);
        double x = at.anchorX() + at.spanX() / 2.0;
        double z = at.anchorZ() + at.spanZ() / 2.0;
        OrderQueues orders = state.orders();
        Tally tally = new Tally();
        for (int k = 0; k < units.size(); k++) {
            int handle = units.get(k);
            RejectReason reason = Ownership.check(envelope.issuer(), handle, state);
            if (reason != null) {
                tally.reject(reason);
                continue;
            }
            int i = Handle.index(handle);
            if (friendlyTarget(state, i, buildings.faction(target), attack.force())) {
                tally.reject(RejectReason.INVALID_ARGUMENT);
                continue;
            }
            if (state.diplomacy().neutral(state.identity().faction(i), buildings.faction(target))) {
                tally.reject(RejectReason.NOT_HOSTILE);
                continue;
            }
            boolean rangedSiege =
                    state.stats().canRanged(i) && state.stats().classes(i).contains("Siege");
            int orderKind;
            int slot;
            if (rangedSiege) {
                double minRange = state.stats().deploy().minRange(i);
                if (minRange > 0 && Engagement.buildingGap(state, i, target) < minRange - 1e-9) {
                    tally.reject(RejectReason.BELOW_MIN_RANGE);
                    continue;
                }
                orderKind = OrderKind.ATTACK;
                slot = -1;
            } else {
                if (!Siege.canStrike(state, i, target)) {
                    tally.reject(RejectReason.UNSUPPORTED);
                    continue;
                }
                orderKind = OrderKind.BURN;
                slot = 0;
            }
            int before = orders.size(i);
            boolean joined = switch (attack.mode()) {
                case REPLACE -> {
                    orders.replace(i, orderKind, x, z, 0, slot, target);
                    yield true;
                }
                case QUEUE -> orders.queue(i, orderKind, x, z, 0, slot, target);
                case PUSH_FRONT -> orders.pushFront(i, orderKind, x, z, 0, slot, target);
            };
            if (!joined) {
                tally.reject(RejectReason.QUEUE_FULL);
                continue;
            }
            if (attack.mode() != QueueMode.QUEUE || before == 0) {
                state.bus().publish(new OrderReceived(handle));
            }
            tally.accept();
        }
        return tally.result(envelope, kind());
    }
}
