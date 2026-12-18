package dev.strategos.core.sim;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.PlacementRules;
import dev.strategos.core.sim.build.Placing;
import dev.strategos.core.sim.nav.SurfaceGrid;
import java.util.function.IntConsumer;
import org.jspecify.annotations.Nullable;

/** Cached placement-rule world and probe hook used by {@link QueriesImpl#placementRefusal}. */
final class PlacementQueries {
    private final MatchState state;
    private PlacementRules.@Nullable World world;
    private int faction;
    private @Nullable IntConsumer probe;
    private long tick;
    private long buildings;
    private long nodes;
    private @Nullable SurfaceGrid surfaces;

    PlacementQueries(MatchState state) {
        this.state = state;
    }

    @Nullable String refusal(int template, int x, int z, int faction) {
        Blueprint b = state.templates().blueprint(template);
        if (b == null) {
            return "UNSUPPORTED";
        }
        Footprint at = Footprint.of(b, x, z, 0);
        PlacementRules.Rule failed;
        if (!Placing.inside(state.config().bounds(), at, b)) {
            failed = PlacementRules.Rule.INSIDE;
        } else if (!Placing.allExplored(state, faction, at, b)) {
            failed = PlacementRules.Rule.EXPLORED;
        } else {
            failed = PlacementRules.check(
                            state.civs().rules(faction).placement(),
                            world(faction),
                            b,
                            at,
                            faction,
                            Placing.params(state, template, faction))
                    .failed();
        }
        IntConsumer watcher = probe;
        if (watcher != null) {
            watcher.accept(template << 8 | faction << 4 | (failed == null ? 15 : failed.rank()));
        }
        return failed == null || failed == PlacementRules.Rule.AFFORDABLE ? null : failed.name();
    }

    void watchProbes(@Nullable IntConsumer watcher) {
        probe = watcher;
    }

    /**
     * The match as the placement rules read it, kept while nothing it is made of moves: a search asks the rules of
     * thousands of corners in one tick, and the read (every footprint, every standing node block) is the same for all.
     */
    private PlacementRules.World world(int faction) {
        PlacementRules.World cached = world;
        if (cached == null
                || this.faction != faction
                || tick != state.tick()
                || buildings != state.buildings().changes()
                || nodes != state.nodes().blockChanges()
                || surfaces != state.surfaces()) {
            cached = Placing.world(state, faction);
            world = cached;
            this.faction = faction;
            tick = state.tick();
            buildings = state.buildings().changes();
            nodes = state.nodes().blockChanges();
            surfaces = state.surfaces();
        }
        return cached;
    }
}
