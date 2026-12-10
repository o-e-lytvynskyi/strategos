package dev.strategos.core.sim.command;

import dev.strategos.core.protocol.CommandKind;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.Load;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.Unload;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.OrderReceived;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.nav.Landings;
import dev.strategos.core.sim.naval.Carriers;
import dev.strategos.core.sim.order.OrderKind;
import org.jspecify.annotations.Nullable;

/** The transport commands (UNIT-08): {@link Load} aboard and {@link Unload} ashore. */
final class CarrierRules {
    private CarrierRules() {}

    /** The refusal that stops a command naming hull {@code handle} for every unit, or null: an own, living transport. */
    private static @Nullable RejectReason hull(CommandEnvelope envelope, MatchState state, int handle) {
        if (BuildingStore.isBuilding(handle)) {
            return RejectReason.UNKNOWN_TARGET;
        }
        RejectReason reason = Ownership.check(envelope.issuer(), handle, state);
        if (reason != null) {
            return reason;
        }
        return Carriers.isCarrier(state, handle) ? null : RejectReason.UNSUPPORTED;
    }

    /** How many units are on their way to board hull {@code hull}: a first LOAD's, not yet aboard. */
    private static int boardingNow(MatchState state, int hull) {
        int n = 0;
        for (int i = 0; i < state.entities().highWater(); i++) {
            if (state.entities().aliveAt(i)
                    && state.orders().size(i) > 0
                    && state.orders().kind(i) == OrderKind.GARRISON
                    && state.orders().target(i) == hull
                    && !state.garrison().inside(i)) {
                n++;
            }
        }
        return n;
    }

    /**
     * Load: each owned land unit of the transport's faction and of a class it admits walks to the land cell of the
     * landing nearest the units and boards there; the transport sails to that landing. Room for the hull's capacity, less those aboard and those already on their way, is
     * given out in the order the units are named, and the rest are refused with {@code BLOCKED}; a unit already inside
     * a holder is refused.
     */
    static final class LoadRule implements CommandRule<Load> {
        @Override
        public CommandKind<Load> kind() {
            return CommandKinds.LOAD;
        }

        @Override
        public CommandResult apply(CommandEnvelope envelope, Load load, MatchState state) {
            UnitSet units = load.units();
            if (units.size() == 0) {
                return Tally.rejectAll(envelope, kind(), 0, RejectReason.INVALID_ARGUMENT);
            }
            int hull = load.transport();
            RejectReason refusal = hull(envelope, state, hull);
            if (refusal != null) {
                return Tally.rejectAll(envelope, kind(), units.size(), refusal);
            }
            Tally tally = new Tally();
            int[] boarding = new int[units.size()];
            int n = 0;
            int room = Carriers.capacity(state, hull) - state.garrison().count(hull) - boardingNow(state, hull);
            for (int k = 0; k < units.size(); k++) {
                int unit = units.get(k);
                RejectReason reason = Ownership.check(envelope.issuer(), unit, state);
                if (reason != null) {
                    tally.reject(reason);
                    continue;
                }
                int i = Handle.index(unit);
                if (state.identity().faction(i) != state.identity().faction(Handle.index(hull))) {
                    tally.reject(RejectReason.NOT_OWNER);
                } else if (state.garrison().inside(i)) {
                    tally.reject(RejectReason.INVALID_ARGUMENT);
                } else if (!Carriers.admits(state, i, hull)) {
                    tally.reject(RejectReason.NOT_PERMITTED);
                } else if (n >= room) {
                    tally.reject(RejectReason.BLOCKED);
                } else {
                    boarding[n++] = unit;
                }
            }
            if (n == 0) {
                return tally.result(envelope, kind());
            }
            int nearest = nearestToCentroid(state, boarding, n);
            int near = Handle.index(boarding[nearest]);
            Landings.Landing landing = Carriers.landing(
                    state, hull, (int) Math.floor(state.motion().x(near)), (int)
                            Math.floor(state.motion().z(near)));
            if (landing == null) {
                for (int k = 0; k < n; k++) {
                    tally.reject(RejectReason.BLOCKED);
                }
                return tally.result(envelope, kind());
            }
            Carriers.sailTo(state, hull, landing);
            for (int k = 0; k < n; k++) {
                int unit = boarding[k];
                state.orders()
                        .replace(
                                Handle.index(unit),
                                OrderKind.GARRISON,
                                landing.landX() + 0.5,
                                landing.landZ() + 0.5,
                                0,
                                0,
                                hull);
                state.bus().publish(new OrderReceived(unit));
                tally.accept();
            }
            return tally.result(envelope, kind());
        }

        /** The index in {@code units[0..n)} of the unit nearest their centroid, the earlier named on a tie. */
        private static int nearestToCentroid(MatchState state, int[] units, int n) {
            double cx = 0;
            double cz = 0;
            for (int k = 0; k < n; k++) {
                cx += state.motion().x(Handle.index(units[k]));
                cz += state.motion().z(Handle.index(units[k]));
            }
            cx /= n;
            cz /= n;
            int best = 0;
            double bestD = Double.POSITIVE_INFINITY;
            for (int k = 0; k < n; k++) {
                int i = Handle.index(units[k]);
                double dx = state.motion().x(i) - cx;
                double dz = state.motion().z(i) - cz;
                double d = dx * dx + dz * dz;
                if (d < bestD) {
                    bestD = d;
                    best = k;
                }
            }
            return best;
        }
    }

    /**
     * Unload: the transport sails to the landing nearest the land cell and everyone aboard steps out at its land cell,
     * each then walking on toward the cell. A hull with no one aboard, or no landing, is refused.
     */
    static final class UnloadRule implements CommandRule<Unload> {
        @Override
        public CommandKind<Unload> kind() {
            return CommandKinds.UNLOAD;
        }

        @Override
        public CommandResult apply(CommandEnvelope envelope, Unload unload, MatchState state) {
            int hull = unload.transport();
            RejectReason refusal = hull(envelope, state, hull);
            if (refusal != null) {
                return Tally.rejectAll(envelope, kind(), 1, refusal);
            }
            if (!state.config().bounds().contains(unload.x() + 0.5, unload.z() + 0.5)) {
                return Tally.rejectAll(envelope, kind(), 1, RejectReason.OUT_OF_BOUNDS);
            }
            if (state.garrison().count(hull) == 0) {
                return Tally.rejectAll(envelope, kind(), 1, RejectReason.INVALID_ARGUMENT);
            }
            Landings.Landing landing = Carriers.landing(state, hull, unload.x(), unload.z());
            if (landing == null) {
                return Tally.rejectAll(envelope, kind(), 1, RejectReason.BLOCKED);
            }
            Carriers.sailToUnload(state, hull, landing, unload.x(), unload.z());
            return Tally.acceptAll(envelope, kind(), 1);
        }
    }
}
