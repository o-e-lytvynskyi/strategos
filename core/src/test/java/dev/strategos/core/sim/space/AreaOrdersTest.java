package dev.strategos.core.sim.space;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.testkit.SimHarness;
import org.junit.jupiter.api.Test;

/** M13 T2: in an area, an order's target must lie in a chunk of the mask, the same refusal as outside an arena's box. */
final class AreaOrdersTest {
    private static final PlayerSlot PLAYER_0 = new PlayerSlot(0);

    /** 64 × 64 blocks, an L of chunks: the west column and the south row. */
    private final SimHarness h = SimHarness.builder()
            .bounds(new MatchBounds(64, 64, 0, 16, 1.0, ChunkMask.of(4, 4, (cx, cz) -> cx == 0 || cz == 3)))
            .build();

    private final int[] own = h.spawn(new FactionSlot(0), new Vec2d(8, 8), 2, 2.0);

    {
        h.step();
    }

    private CommandResult move(Vec2d target) {
        int seq = h.submit(PLAYER_0, Move.replace(UnitSet.of(own), target));
        h.step();
        return h.results().stream()
                .filter(r -> r.clientSeq() == seq)
                .findFirst()
                .orElseThrow();
    }

    @Test
    void aTargetInAChunkOutsideTheMaskIsRefused() {
        CommandResult result = move(new Vec2d(40, 20)); // in the box, in chunk (2, 1): not the area's
        assertThat(result.outcome()).isEqualTo(CommandOutcome.REJECTED);
        assertThat(result.firstReason()).isEqualTo(RejectReason.OUT_OF_BOUNDS);
    }

    @Test
    void aTargetInTheMaskIsAccepted() {
        CommandResult result = move(new Vec2d(8, 40)); // chunk (0, 2)
        assertThat(result.outcome()).isEqualTo(CommandOutcome.ACCEPTED);
    }
}
