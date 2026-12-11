package dev.strategos.core.sim.aura;

import dev.strategos.core.content.AuraDef;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.sim.EntityStore;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.MatchSystem;
import dev.strategos.core.sim.Phase;
import java.util.List;

/**
 * Evaluates auras in the {@code UNIT_AI} phase (CMB-14, M14 §2.5): each living emitter evaluates an aura on ticks
 * where {@code handleIndex % period == tick % period}, querying {@code SpatialQueries} for units in range filtered by
 * faction relation and target classes (including the emitter itself if its own classes match). Diffs against the
 * emitter's last covered set and updates personal modifiers through {@link AuraStore}. Allocation-free in steady state.
 */
public final class AuraSystem implements MatchSystem {
    @Override
    public Phase phase() {
        return Phase.UNIT_AI;
    }

    @Override
    public void run(MatchState s) {
        TemplateSet templates = s.templates();
        AuraStore store = s.play().auras();
        if (!templates.hasAuras() || store.livingEmitterUnits() == 0) {
            return;
        }
        EntityStore entities = s.entities();
        List<AuraDef> all = templates.auras();
        long tick = s.tick();
        boolean gridChecked = false;
        int highWater = entities.highWater();
        for (int i = 0; i < highWater; i++) {
            if (!entities.aliveAt(i)) {
                continue;
            }
            int[] auraIndices = templates.auraIndicesOf(s.identity().templateIndex(i));
            if (auraIndices.length == 0) {
                continue;
            }
            int emitterHandle = entities.handleAt(i);
            for (int k = 0; k < auraIndices.length; k++) {
                int auraIdx = auraIndices[k];
                AuraDef def = all.get(auraIdx);
                int period = def.period();
                if (i % period != tick % period) {
                    continue;
                }
                if (!gridChecked) {
                    gridChecked = true;
                    if (!s.spatial().gridMatches(s.motion())) {
                        s.spatial().rebuild(s);
                    }
                }
                store.evaluate(s, emitterHandle, i, def, auraIdx);
            }
        }
    }
}
