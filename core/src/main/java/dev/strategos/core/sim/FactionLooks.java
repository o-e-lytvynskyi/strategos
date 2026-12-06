package dev.strategos.core.sim;

import dev.strategos.core.content.CorePaths;
import dev.strategos.core.protocol.FactionLook;
import dev.strategos.core.sim.stats.StatService;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The factions' gear tiers, cached while the stats' versions hold: the look queries of {@link QueriesImpl}, moved out of it. */
final class FactionLooks {
    private final MatchState state;
    private @Nullable List<FactionLook> looks; // get's last answer, valid while the stats' versions hold
    private long looksVersion;

    FactionLooks(MatchState state) {
        this.state = state;
    }

    List<FactionLook> get() {
        StatService stats = state.stats();
        long version = 0;
        for (int f = 0; f < state.config().factions(); f++) {
            version += stats.version(f);
        }
        if (looks != null && version == looksVersion) {
            return looks; // no faction's modifiers moved since
        }
        looksVersion = version;
        looks = computeLooks(stats);
        return looks;
    }

    private List<FactionLook> computeLooks(StatService stats) {
        int weapon = stats.path(CorePaths.LOOK_WEAPON);
        int armour = stats.path(CorePaths.LOOK_ARMOUR);
        if (weapon < 0 && armour < 0) {
            return List.of();
        }
        int factions = state.config().factions();
        int[][] tiers = new int[factions][2];
        for (int t = 0; t < state.templates().indexCount(); t++) {
            if (!state.templates().has(t)) {
                continue;
            }
            for (int f = 0; f < factions; f++) {
                tiers[f][0] = Math.max(tiers[f][0], tier(stats, t, f, weapon));
                tiers[f][1] = Math.max(tiers[f][1], tier(stats, t, f, armour));
            }
        }
        var out = new ArrayList<FactionLook>(factions);
        for (int[] pair : tiers) {
            out.add(new FactionLook(pair[0], pair[1]));
        }
        return List.copyOf(out);
    }

    /** A faction's tier of a template at a value path: its block's value, 0 for no path or a template without it. */
    private static int tier(StatService stats, int template, int faction, int path) {
        if (path < 0) {
            return 0;
        }
        double v = stats.blockValue(template, faction, path);
        return v > 0 ? (int) Math.min(v, CorePaths.MAX_LOOK) : 0;
    }
}
