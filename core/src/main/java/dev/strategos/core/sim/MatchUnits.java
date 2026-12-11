package dev.strategos.core.sim;

import dev.strategos.core.sim.combat.HealthStore;
import dev.strategos.core.sim.garrison.GarrisonStore;
import dev.strategos.core.sim.nav.AbstractTravel;
import dev.strategos.core.sim.nav.PathStore;
import dev.strategos.core.sim.order.OrderQueues;
import dev.strategos.core.sim.order.StanceStore;

/** Per-unit struct-of-arrays stores owned by a {@link MatchState}. */
final class MatchUnits {
    private final IdentityStore identity = new IdentityStore();
    private final MotionStore motion = new MotionStore();
    private final OrderQueues orders = new OrderQueues();
    private final StanceStore stances;
    private final GarrisonStore garrison = new GarrisonStore();
    private final AiStateStore ai = new AiStateStore();
    private final PathStore paths = new PathStore();
    private final AbstractTravel abstractTravel = new AbstractTravel();
    private final HealthStore health = new HealthStore();

    MatchUnits(EntityStore entities) {
        this.stances = new StanceStore(entities::handleAt);
    }

    IdentityStore identity() {
        return identity;
    }

    MotionStore motion() {
        return motion;
    }

    OrderQueues orders() {
        return orders;
    }

    StanceStore stances() {
        return stances;
    }

    GarrisonStore garrison() {
        return garrison;
    }

    AiStateStore ai() {
        return ai;
    }

    PathStore paths() {
        return paths;
    }

    AbstractTravel abstractTravel() {
        return abstractTravel;
    }

    HealthStore health() {
        return health;
    }
}
