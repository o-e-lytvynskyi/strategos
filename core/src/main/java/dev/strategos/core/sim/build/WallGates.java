package dev.strategos.core.sim.build;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayState;
import dev.strategos.core.sim.nav.GateDoors;
import dev.strategos.core.sim.nav.GateOverlay;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The gates of finished palisade gates (BLD-13, M9 spec §2.10): a building whose template has {@code Wall/gate} stands
 * as a gate of its owner's over its middle two columns once finished, in {@link GateOverlay}
 * as {@link PlayState#addGate} keeps it, and is gone from it when the building falls or changes hands. The overlay
 * is saved with the match on its own, so the building and its gate are tied only by their columns.
 */
public final class WallGates {
    public static final String GATE = "Wall/gate";

    /** The layers of a gate's door blocks (BLD-14); absent: {@link GateDoor#DEFAULT_LAYERS}. */
    public static final String GATE_LAYERS = "Wall/gateLayers";

    /** The gate's door block id, a token path (BLD-14); absent: fence gates. */
    public static final String GATE_BLOCK = "Wall/gateBlock";

    private WallGates() {}

    static double value(MatchState s, int handle, String path) {
        int p = s.stats().path(path);
        double v = p < 0
                ? Double.NaN
                : s.stats()
                        .blockValue(
                                s.buildings().template(handle), s.buildings().faction(handle), p);
        return Double.isFinite(v) ? v : 0;
    }

    /** Whether building {@code handle}'s template is a gate. */
    public static boolean isGate(MatchState s, int handle) {
        return value(s, handle, GATE) > 0;
    }

    /**
     * The columns of building {@code handle}'s gate: those of its footprint on the middle two lines across its run (a
     * wall of one row has two, a stone wall's two rows four), ascending.
     */
    public static int[] columns(MatchState s, int handle) {
        Blueprint b = s.blueprintOf(handle);
        int[] all = s.footprintOf(handle).columns(b);
        if (all.length < 2) {
            return all;
        }
        boolean alongX = s.footprintOf(handle).rotation() % 2 == 0;
        int low = Integer.MAX_VALUE;
        int high = Integer.MIN_VALUE;
        for (int c : all) {
            int along = alongX ? c >>> 16 : c & 0xFFFF;
            low = Math.min(low, along);
            high = Math.max(high, along);
        }
        int first = low + (high - low + 1) / 2 - 1; // the lower of the middle two lines
        int n = 0;
        int[] out = new int[all.length];
        for (int c : all) {
            int along = alongX ? c >>> 16 : c & 0xFFFF;
            if (along == first || along == first + 1) {
                out[n++] = c;
            }
        }
        return n == out.length ? out : Arrays.copyOf(out, n);
    }

    /** The id of the gate over {@code columns} (ascending), or -1. */
    public static int find(MatchState s, int[] columns) {
        for (int id : s.play().gates().ids()) {
            int[] have = s.play().gates().columns(id);
            Arrays.sort(have);
            if (Arrays.equals(have, columns)) {
                return id;
            }
        }
        return -1;
    }

    /** Admission counts foundations and completed gates using the current match rules. */
    public static int remaining(MatchState s, int faction) {
        var gates = s.play().gates();
        if (s.legacyReplay()) {
            return GateOverlay.MAX_GATES - gates.count() - foundations(s, -1);
        }
        if (s.config().rules().play().revealMap()) {
            return Math.min(GateOverlay.MAX_GATES - gates.count() - foundations(s, -1), completionSlots(s, faction));
        }
        return completionSlots(s, faction)
                - (GateOverlay.MAX_GATES - GateOverlay.MAX_GATES / s.config().factions());
    }

    static int completionSlots(MatchState s, int faction) {
        return s.play().gates().freeSlots(faction) - foundations(s, faction);
    }

    private static int foundations(MatchState s, int faction) {
        int count = 0;
        BuildingStore buildings = s.buildings();
        for (int handle : buildings.handles()) {
            if ((faction < 0 || buildings.faction(handle) == faction)
                    && buildings.state(handle) != BuildingStore.COMPLETE
                    && isGate(s, handle)) {
                count++;
            }
        }
        return count;
    }

    /** Building {@code handle} now stands finished or changed hands: a gate template becomes its owner's gate. */
    public static void finished(MatchState s, int handle) {
        if (!isGate(s, handle) || s.buildings().state(handle) != BuildingStore.COMPLETE) {
            return;
        }
        int[] columns = columns(s, handle);
        int faction = s.buildings().faction(handle);
        if (find(s, columns) < 0 && (!s.legacyReplay() || s.play().gates().count() < GateOverlay.MAX_GATES)) {
            s.play().addGate(faction, columns);
        }
    }

    /** Building {@code handle} falls or changes hands: its gate goes. */
    public static void lost(MatchState s, int handle) {
        if (!isGate(s, handle) || s.play().gates().empty()) {
            return;
        }
        int id = find(s, columns(s, handle));
        if (id >= 0) {
            s.play().removeGate(id);
        }
    }

    private static int layers(MatchState s, int handle) {
        int v = (int) Math.round(value(s, handle, GATE_LAYERS));
        return v > 0 ? v : GateDoor.DEFAULT_LAYERS;
    }

    private static String doorBlock(MatchState s, int handle) {
        int p = s.stats().tokenPath(GATE_BLOCK);
        List<String> tokens = p < 0
                ? null
                : s.stats()
                        .blockTokens(
                                s.buildings().template(handle), s.buildings().faction(handle), p);
        return tokens == null || tokens.size() != 1 ? "" : tokens.get(0);
    }

    /** The finished gates and whether their doors stand open now, in handle order; none while no gate stands. */
    public static List<GateDoor> doors(MatchState s) {
        if (s.play().gates().empty()) {
            return List.of();
        }
        int[] ids = s.play().gates().ids();
        long[] byFirst = new long[ids.length]; // first column << 32 | id, sorted: columns of gates never overlap
        for (int g = 0; g < ids.length; g++) {
            int[] have = s.play().gates().columns(ids[g]);
            Arrays.sort(have);
            byFirst[g] = (long) have[0] << 32 | ids[g];
        }
        Arrays.sort(byFirst);
        List<GateDoor> out = new ArrayList<>(ids.length);
        BuildingStore b = s.buildings();
        for (int handle : b.handles()) {
            if (b.state(handle) != BuildingStore.COMPLETE || !isGate(s, handle)) {
                continue;
            }
            int[] columns = columns(s, handle);
            Arrays.sort(columns);
            int at = Arrays.binarySearch(byFirst, (long) columns[0] << 32);
            at = at < 0 ? -at - 1 : at;
            if (at >= byFirst.length || (int) (byFirst[at] >>> 32) != columns[0]) {
                continue;
            }
            int id = (int) byFirst[at];
            int[] have = s.play().gates().columns(id);
            Arrays.sort(have);
            if (!Arrays.equals(have, columns)) {
                continue;
            }
            List<Integer> boxed = new ArrayList<>(columns.length);
            for (int c : columns) {
                boxed.add(c);
            }
            out.add(new GateDoor(
                    handle,
                    GateDoors.open(s, id),
                    b.baseY(handle),
                    s.footprintOf(handle).rotation(),
                    boxed,
                    layers(s, handle),
                    doorBlock(s, handle)));
        }
        return out;
    }
}
