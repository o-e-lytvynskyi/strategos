package dev.strategos.core.sim.persist;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.ai.board.WorkerRecord;
import org.junit.jupiter.api.Test;

/** M11 T9: the owners of workers, at their cap of {@value AiState#MAX_WORKERS}, survive the codec; one past it fails. */
final class WorkerOwnerCodecTest {
    @Test
    void aFullTableRoundTripsAndHashesAlike() {
        AiState live = new AiState();
        for (int k = 1; k <= AiState.MAX_WORKERS; k++) {
            live.putWorker(new WorkerRecord(1000 + k, k % 3));
        }
        JsonElement json =
                AiStateCodec.SAVED.encodeStart(JsonOps.INSTANCE, live.save()).getOrThrow();
        AiState restored = new AiState();
        restored.restore(AiStateCodec.SAVED.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertThat(restored.workers()).isEqualTo(live.workers());
        assertThat(restored.mix(17)).isEqualTo(live.mix(17));
    }

    @Test
    void anEmptyTableLeavesTheSavedFormAsItWas() {
        JsonElement json = AiStateCodec.SAVED
                .encodeStart(JsonOps.INSTANCE, new AiState().save())
                .getOrThrow();
        assertThat(((JsonObject) json).has("workers")).isFalse();
    }

    @Test
    void oneOwnerPastTheCapIsRefused() {
        AiState live = new AiState();
        for (int k = 1; k <= AiState.MAX_WORKERS; k++) {
            live.putWorker(new WorkerRecord(k, 0));
        }
        JsonObject json = AiStateCodec.SAVED
                .encodeStart(JsonOps.INSTANCE, live.save())
                .getOrThrow()
                .getAsJsonObject();
        json.getAsJsonArray("workers").add(json.getAsJsonArray("workers").get(0));
        assertThat(AiStateCodec.SAVED.parse(JsonOps.INSTANCE, json).result()).isEmpty();
    }
}
