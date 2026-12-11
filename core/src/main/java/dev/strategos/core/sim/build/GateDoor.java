package dev.strategos.core.sim.build;

import dev.strategos.core.shared.CoreApi;
import java.util.List;

/**
 * A finished palisade gate as the mod draws it (BLD-13): the building, whether its door stands open now (an allied unit
 * within {@link dev.strategos.core.sim.nav.GateDoors#RANGE} blocks), the block its lowest layer stands at, its
 * footprint's rotation (the way its fence gates face) and its gate columns, {@code x << 16 | z} match-local, the middle
 * two along the run for each of the footprint's rows (BLD-14: a stone gate is two thick). {@code layers} is how many
 * of its lowest layers are door blocks and {@code block} the door block's id: empty for fence gates (palisades), else
 * a block that stands shut and is gone while the door is open (iron bars).
 */
@CoreApi
public record GateDoor(
        int building, boolean open, int baseY, int rotation, List<Integer> columns, int layers, String block) {
    /** How many layers a gate's door blocks are, unless its template says (palisade gates). */
    public static final int DEFAULT_LAYERS = 2;

    public GateDoor {
        columns = List.copyOf(columns);
    }
}
