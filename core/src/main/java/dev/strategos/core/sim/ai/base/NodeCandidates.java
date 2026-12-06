package dev.strategos.core.sim.ai.base;

import dev.strategos.core.sim.ai.Base;
import dev.strategos.core.sim.econ.NodeView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * The nodes a base manager's worker may be sent to, before this think's sends take their slots (M13 T1). The tests
 * {@link BaseManager}'s {@code usable} runs, other than the free slots, read only the node list, the resource, the
 * base and the centres; so the list that passes them is kept for one think's node list (by identity) and the other
 * three by value, in the node list's order. Before, {@code nearest} ran every test on every node for every idle worker,
 * and {@code adopt} for every other base too. Never saved, never hashed: a read gives what a fresh filter would.
 */
final class NodeCandidates {
    private final List<Entry> entries = new ArrayList<>();
    private @Nullable List<NodeView> of; // the node list the entries are for

    /** The nodes of {@code nodes} with a free slot that {@code usable} passes, for this resource, base and centres. */
    @SuppressWarnings("ReferenceEquality") // one think's node list, by identity on purpose
    List<NodeView> of(
            List<NodeView> nodes, String resource, @Nullable Base base, double[] centres, Predicate<NodeView> usable) {
        if (nodes != of) {
            entries.clear();
            of = nodes;
        }
        for (Entry e : entries) {
            if (e.resource.equals(resource) && Objects.equals(e.base, base) && Arrays.equals(e.centres, centres)) {
                return e.nodes;
            }
        }
        List<NodeView> list = new ArrayList<>();
        for (NodeView n : nodes) {
            if (n.freeSlots() > 0 && usable.test(n)) {
                list.add(n);
            }
        }
        entries.add(new Entry(resource, base, centres.clone(), list));
        return list;
    }

    private static final class Entry {
        final String resource;
        final @Nullable Base base;
        final double[] centres;
        final List<NodeView> nodes;

        Entry(String resource, @Nullable Base base, double[] centres, List<NodeView> nodes) {
            this.resource = resource;
            this.base = base;
            this.centres = centres;
            this.nodes = nodes;
        }
    }
}
