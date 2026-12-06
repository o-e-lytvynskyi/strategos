package dev.strategos.core.sim.ai.board;

import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.civ.AiHint;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The builders a placement sends (04 §14), for the managers that put a foundation down. */
public final class Crews {
    private Crews() {}

    /**
     * The builders a placement at ({@code x}, {@code z}) sends: the {@code n} nearest workers, none when the rules need
     * none (the foundation is placed and left); null when builders are needed and no worker is free.
     */
    public static @Nullable UnitSet crew(AiView view, double x, double z, int n) {
        if (!view.needs(AiHint.NEEDS_BUILDERS)) {
            return UnitSet.of();
        }
        List<Integer> builders = nearestWorkers(view, x, z, n);
        return builders.isEmpty()
                ? null
                : UnitSet.of(builders.stream().mapToInt(Integer::intValue).toArray());
    }

    public static List<Integer> nearestWorkers(AiView view, double x, double z, int n) {
        List<UnitView> workers = new ArrayList<>();
        for (UnitView u : view.units()) {
            if (view.is(u.template(), "Builder") && !view.building(u)) { // a REPLACE would abandon its site
                workers.add(u);
            }
        }
        workers.sort((a, b) -> {
            int c = Double.compare(DetMath.length(a.x() - x, a.z() - z), DetMath.length(b.x() - x, b.z() - z));
            return c != 0 ? c : Integer.compare(a.handle(), b.handle());
        });
        List<Integer> out = new ArrayList<>();
        for (int k = 0; k < n && k < workers.size(); k++) {
            out.add(workers.get(k).handle());
        }
        return out;
    }
}
