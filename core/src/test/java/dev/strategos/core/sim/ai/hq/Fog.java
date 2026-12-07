package dev.strategos.core.sim.ai.hq;

import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.DepthScene;
import java.lang.reflect.Proxy;
import java.util.function.DoublePredicate;

/** The scene as a faction with fog sees it: only the ground {@code explored} (by x) is known; optionally no site is placeable. */
final class Fog {
    private Fog() {}

    /** A view of {@code s} for the own faction in which a column is explored when {@code explored} accepts its x. */
    static AiView view(DepthScene s, AiBudget budget, DoublePredicate explored, boolean refuseSites) {
        MatchQueries real = s.h.core().queries();
        MatchQueries q = (MatchQueries) Proxy.newProxyInstance(
                MatchQueries.class.getClassLoader(), new Class<?>[] {MatchQueries.class}, (proxy, m, args) -> {
                    if (m.getName().equals("explored") && args != null && args.length == 3) {
                        return explored.test((double) args[1]);
                    }
                    if (refuseSites && m.getName().equals("placementRefusal") && args != null && args.length == 4) {
                        return "TERRITORY";
                    }
                    return m.invoke(real, args);
                });
        return new AiView(q, DepthScene.OWN.value(), budget);
    }
}
