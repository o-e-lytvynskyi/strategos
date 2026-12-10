package dev.strategos.core.sim;

import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.econ.GatherSlots;
import dev.strategos.core.sim.econ.HerdStore;
import dev.strategos.core.sim.econ.NodeStore;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.econ.ResourceDef;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.sim.nav.SurfaceGrid;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The views of a match's resource nodes for {@link MatchQueries#nodes()}, kept between reads: a view is built again only
 * when its node changed ({@link NodeStore#stamp}) or when the work slots' standing marks were dropped (the ground, the
 * buildings' footprints or the node count moved). M13 T1: each of the AI's thinks built every node's view, which was its largest single
 * cost at full population (M11 §10.4 item 2). Not saved and not hashed; a read gives what a fresh build would.
 */
final class NodeViews {
    private final MatchState state;

    private boolean @Nullable [][] standable; // a node's slots a unit can stand on (M11 T18.2)
    private long standableBuildings;
    private @Nullable SurfaceGrid standableSurfaces;
    private boolean
            standableNaval; // whether a ship lived when the marks were made: a shoal's marks ask the water grid then

    private @Nullable NodeStore store; // the store the views below are of
    private @Nullable EconomyRules economy;
    private NodeView[] views = new NodeView[0];
    private long[] stamps = new long[0];
    private long builtFor = -1; // the standable marks' generation the views were built with
    private long marksGeneration;

    NodeViews(MatchState state) {
        this.state = state;
    }

    /** Every node's view, ids 1 to count in order. */
    @SuppressWarnings(
            "ReferenceEquality") // the store and the rules by identity on purpose: a new one is a new match state
    List<NodeView> all() {
        NodeStore n = state.nodes();
        EconomyRules rules = state.config().rules().economy();
        refreshMarks(n);
        int count = n.count();
        if (n != store || rules != economy || views.length != count || builtFor != marksGeneration) {
            store = n;
            economy = rules;
            views = new NodeView[count];
            stamps = new long[count];
            builtFor = marksGeneration;
            Arrays.fill(stamps, -1);
        }
        for (int id = 1; id <= count; id++) {
            long stamp = n.stamp(id);
            if (stamps[id - 1] != stamp) {
                views[id - 1] = build(n, rules, id);
                stamps[id - 1] = stamp;
            }
        }
        return List.of(views);
    }

    /**
     * Which of node {@code id}'s work slots a unit can stand on, kept while the ground, the buildings' footprints and the
     * node count hold: M11 T18.2's key, unchanged.
     */
    boolean[] standableSlots(NodeStore n, int id) {
        refreshMarks(n);
        boolean[][] cache = standable;
        if (cache == null) {
            throw new IllegalStateException("no marks after a refresh");
        }
        boolean[] marks = cache[id];
        if (marks == null) {
            // a shoal's slots are the naval cells a ship floats on (UNIT-08); while no ship lives the water grid is not
            // built for a view's sake, and nobody who could work a slot asks
            boolean unasked = n.kind(id) == MaterialKind.FISH && !state.hasLiveNavalUnits();
            marks = n.standableSlots(id, unasked ? cell -> true : GatherSlots.standable(state, id));
            cache[id] = marks;
        }
        return marks;
    }

    private void refreshMarks(NodeStore n) {
        long buildings = state.buildings().changes();
        if (standable == null
                || standableBuildings != buildings
                || standableSurfaces != state.surfaces()
                || standableNaval != state.hasLiveNavalUnits()
                || standable.length != n.count() + 1) {
            standable = new boolean[n.count() + 1][];
            standableBuildings = buildings;
            standableSurfaces = state.surfaces();
            standableNaval = state.hasLiveNavalUnits();
            marksGeneration++;
        }
    }

    private NodeView build(NodeStore n, EconomyRules rules, int id) {
        ResourceDef r = rules.resources().get(n.resource(id));
        long[] blocks = n.blocks(id);
        int gone = n.gone(id);
        boolean standing = gone < blocks.length;
        return new NodeView(
                id,
                n.kind(id),
                r.id(),
                r.subtypes().get(n.subtype(id)),
                n.amount(id),
                n.anchorX(id),
                n.anchorZ(id),
                blocks.length,
                gone,
                n.slotCount(id),
                n.freeSlots(id, standableSlots(n, id)),
                n.most(id),
                n.ripening(id),
                standing ? NodeStore.x(blocks[gone]) : -1,
                standing ? NodeStore.y(blocks[gone]) : -1,
                standing ? NodeStore.z(blocks[gone]) : -1,
                n.template(id),
                herdOf(n, id));
    }

    /** The herd owner of node {@code id}'s live animal, or none. */
    private int herdOf(NodeStore n, int id) {
        HerdStore herds = state.play().herds();
        int unit = herds.empty() ? 0 : n.unit(id);
        return unit != 0 && state.entities().isAlive(unit) ? herds.owner(unit) : HerdStore.NONE;
    }
}
