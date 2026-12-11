package dev.strategos.core.sim.ai.base;

import dev.strategos.core.shared.DetMath;
import dev.strategos.core.sim.ai.Base;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.nav.MaterialKind;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Which nodes a worker of the economy may be sent to (AI-02, AI-08, ECO-12): {@link BaseManager}'s one predicate. */
final class NodeEligibility {
    private NodeEligibility() {}

    /**
     * Whether node {@code n} is one a worker of {@code script} and {@code faction} may gather {@code resource} at,
     * reaching from {@code centres} ((x, z) pairs) and {@code base}, with {@code free} slots already promised.
     */
    static boolean usable(
            StrategyScript script,
            BaseRoster.Rules rules,
            int faction,
            double[] centres,
            NodeView n,
            String resource,
            @Nullable Base base,
            Map<Integer, Integer> free) {
        if (!n.resource().equals(resource)
                || !BaseRoster.workable(n, script.livestock()) // M3's bot leaves the animals
                || !n.mayWork(faction) // and a rival's live herd (ECO-12)
                || n.freeSlots() + free.getOrDefault(n.id(), 0) <= 0) {
            return false;
        }
        if (centres.length > 0
                && farFromEveryCentre(centres, n.anchorX(), n.anchorZ())) { // AI-08: a second centre reaches too
            return false;
        }
        if (n.kind() == MaterialKind.CROP
                && (base == null
                        || DetMath.length(n.anchorX() - base.x(), n.anchorZ() - base.z()) > BaseManager.OWN_FIELD)) {
            return false;
        }
        return !BaseRoster.enemyHome(rules, base, n); // AI-02 leaves it
    }

    private static boolean farFromEveryCentre(double[] centres, double x, double z) {
        for (int i = 0; i < centres.length; i += 2) {
            if (DetMath.length(x - centres[i], z - centres[i + 1]) <= BaseManager.FAR_NODE) {
                return false;
            }
        }
        return true;
    }
}
