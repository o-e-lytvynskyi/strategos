package dev.strategos.core.sim.command;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.PlacementRules;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.CommandKind;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.build.BuildingLife;
import dev.strategos.core.sim.build.Placing;
import dev.strategos.core.sim.build.WallGates;
import dev.strategos.core.sim.econ.Deposits;

/**
 * PlaceBuilding (BLD-02): a seated player's faction places a building template where {@link PlacementRules} allow, as
 * the server's own world says; a refusal names the first rule that fails. The cost is paid and the foundation laid,
 * with its builder slots round it; the issuer's builders among {@code builders} get a build order on it, joined by the
 * command's mode, and a unit that does not build is refused as unsupported. A foundation is no obstruction: the first
 * builder's arrival commits it (BLD-03).
 */
final class PlaceBuildingRule implements CommandRule<PlaceBuilding> {
    @Override
    public CommandKind<PlaceBuilding> kind() {
        return CommandKinds.PLACE_BUILDING;
    }

    @Override
    public CommandResult apply(CommandEnvelope envelope, PlaceBuilding place, MatchState state) {
        int faction = state.diplomacy().primaryFaction(envelope.issuer());
        UnitSet builders = place.builders();
        if (faction < 0 || faction >= state.config().factions()) {
            return Tally.rejectAll(envelope, kind(), builders.size(), RejectReason.NOT_PERMITTED);
        }
        UnitTemplate template = state.templates().byId(place.template());
        if (template == null) {
            return Tally.rejectAll(envelope, kind(), builders.size(), RejectReason.UNKNOWN_TEMPLATE);
        }
        Blueprint b = state.templates().blueprint(template.netIndex());
        if (!template.isBuilding() || b == null || Deposits.isDeposit(state.templates(), template.netIndex())) {
            return Tally.rejectAll(envelope, kind(), builders.size(), RejectReason.UNSUPPORTED); // a deposit is spawned
        }
        if (place.rotation() < 0 || place.rotation() > 3) {
            return Tally.rejectAll(envelope, kind(), builders.size(), RejectReason.INVALID_ARGUMENT);
        }
        int limit = Placing.limit(state, template.netIndex(), faction);
        if (limit > 0 && Placing.owned(state, template.netIndex(), faction) >= limit) {
            return Tally.rejectAll(envelope, kind(), builders.size(), RejectReason.LIMIT);
        }
        if (!Placing.listed(state, template.netIndex(), faction)) {
            return Tally.rejectAll(envelope, kind(), builders.size(), RejectReason.REQUIREMENTS); // not yet on the list
        }
        Footprint at = Footprint.of(b, place.x(), place.z(), place.rotation());
        boolean legacy = state.legacyReplay();
        if (!legacy && !Placing.inside(state.config().bounds(), at, b)) {
            return Tally.rejectAll(envelope, kind(), builders.size(), RejectReason.OUT_OF_BOUNDS);
        }
        if (!legacy && !Placing.allExplored(state, faction, at, b)) {
            return Tally.rejectAll(envelope, kind(), builders.size(), RejectReason.NOT_EXPLORED);
        }
        PlacementRules.World world = Placing.world(state, faction);
        PlacementRules.Verdict verdict = PlacementRules.check(
                state.civs().rules(faction).placement(),
                world,
                b,
                at,
                faction,
                Placing.params(state, template.netIndex(), faction));
        PlacementRules.Rule failed = verdict.failed();
        long[] cost = state.costs().of(state.stats(), template.netIndex(), faction);
        if (failed == PlacementRules.Rule.AFFORDABLE) {
            long[] missing = state.treasury().missing(faction, cost);
            return Tally.unaffordable(
                    envelope, kind(), builders.size(), missing == null ? new long[0] : missing, state, faction);
        }
        if (failed != null) {
            return Tally.rejectAll(envelope, kind(), builders.size(), reason(failed));
        }
        if (!legacy
                && Placing.isGate(state, template.netIndex(), faction)
                && WallGates.remaining(state, faction) <= 0) {
            return Tally.rejectAll(envelope, kind(), builders.size(), RejectReason.LIMIT);
        }
        int baseY = legacy
                ? Placing.baseY(state, b, at)
                : Placing.baseY(world, state.config().bounds(), b, at);
        int handle = BuildingLife.placeFoundation(state, template.netIndex(), faction, at, baseY, cost);
        if (handle == Handle.NONE) {
            long[] missing = state.treasury().missing(faction, cost);
            return Tally.unaffordable(
                    envelope, kind(), builders.size(), missing == null ? new long[0] : missing, state, faction);
        }
        if (!state.buildings().alive(handle)) {
            // A self-building site that cancelled itself on arrival: its cost is refunded and no builder is sent.
            return Tally.acceptAll(envelope, kind(), 0);
        }
        Tally tally = Builders.assign(envelope, state, builders, handle, at, place.mode());
        if (builders.size() == 0) {
            return Tally.acceptAll(envelope, kind(), 0); // a foundation for later, with no builder yet
        }
        return tally.result(envelope, kind());
    }

    /** The refusal a failed rule gives. */
    static RejectReason reason(PlacementRules.Rule rule) {
        return switch (rule) {
            case INSIDE -> RejectReason.OUT_OF_BOUNDS;
            case FREE -> RejectReason.BLOCKED;
            case LAND -> RejectReason.NOT_ON_LAND;
            case EXPLORED -> RejectReason.NOT_EXPLORED;
            case TERRITORY -> RejectReason.OUTSIDE_TERRITORY;
            case FLAT -> RejectReason.NOT_FLAT;
            case SPACING -> RejectReason.TOO_CLOSE;
            case AFFORDABLE -> RejectReason.NOT_ENOUGH_RESOURCES;
        };
    }
}
