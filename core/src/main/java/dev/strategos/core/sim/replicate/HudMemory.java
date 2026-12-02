package dev.strategos.core.sim.replicate;

import dev.strategos.core.protocol.UnitHud;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.UnitView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One player's {@code unit_hud} memory (NET-08, CMB-06): the hit points it was last sent for each unit index, whole for
 * an index never sent. {@link #changes} lists the units it sees whose hit points differ from that, and remembers them;
 * a unit that left the frame keeps its value, so it is resent only once it changes. An observer (no viewer) sees every
 * unit.
 */
@CoreApi
public final class HudMemory {
    private int[] sent = new int[0];
    private boolean[] visible = new boolean[0];

    public UnitHud changes(MatchQueries q, int matchId, @Nullable FactionSlot viewer, Visibility visibility) {
        Arrays.fill(visible, false);
        List<UnitHud.Entry> changed = new ArrayList<>();
        for (int handle : q.unitHandles()) {
            UnitView unit = q.unit(handle);
            if (unit == null || (viewer != null && !unit.faction().equals(viewer) && !visibility.sees(viewer, unit))) {
                continue;
            }
            int index = Handle.index(handle);
            int health = UnitHud.Entry.health(q.hitPoints(handle), q.maxHitPoints(handle));
            if (index >= sent.length) {
                int old = sent.length;
                int next = Math.max(index + 1, old * 2);
                sent = Arrays.copyOf(sent, next);
                Arrays.fill(sent, old, sent.length, UnitHud.WHOLE);
                visible = Arrays.copyOf(visible, next);
            }
            visible[index] = true;
            if (sent[index] != health && changed.size() < UnitHud.MAX_UNITS) {
                sent[index] = health;
                changed.add(new UnitHud.Entry(index, health));
            }
        }
        // Revoke cached HP for units that left sight so re-entry delivers fresh health and never reuses stale cache.
        for (int i = 0; i < sent.length; i++) {
            if (!visible[i]) {
                sent[i] = UnitHud.WHOLE;
            }
        }
        return new UnitHud(matchId, q.tick(), changed);
    }
}
