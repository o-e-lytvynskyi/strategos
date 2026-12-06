package dev.strategos.core.sim.persist;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.JobCursor;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** M11 T7: the planner's job cursors, at their cap of {@value AiState#MAX_JOBS}, survive the codec and hash alike. */
final class JobCursorCodecTest {
    @Test
    void aFullSetOfCursorsRoundTripsAndHashesAlike() {
        AiState live = new AiState();
        List<JobCursor> all = new ArrayList<>();
        for (int k = 1; k <= AiState.MAX_JOBS; k++) {
            JobCursor c = new JobCursor(k, (long) k << 16 | 3, 100L * k, Long.MIN_VALUE + k);
            live.putJob(c);
            all.add(c);
        }
        JsonElement json =
                AiStateCodec.SAVED.encodeStart(JsonOps.INSTANCE, live.save()).getOrThrow();
        AiState.Saved decoded = AiStateCodec.SAVED.parse(JsonOps.INSTANCE, json).getOrThrow();
        AiState restored = new AiState();
        restored.restore(decoded);
        assertThat(restored.jobs()).isEqualTo(all);
        assertThat(restored.mix(17)).isEqualTo(live.mix(17));
    }
}
