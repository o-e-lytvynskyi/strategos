package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** M11 T12 and T15: the memory grew by the rung centre's slot and the personality's; a save from before pads with zero. */
class AiMemorySlotsTest {
    @Test
    void thePersonalityIsTheLastSlotAndTheMemoryHoldsIt() {
        assertThat(Slots.PERSONALITY).isEqualTo(AiMemory.SIZE - 1).isEqualTo(42);
        assertThat(Slots.BELL_CENTRE).isEqualTo(41);
        AiMemory memory = new AiMemory();
        memory.set(Slots.PERSONALITY, 3);
        assertThat(memory.save()).hasSize(AiMemory.SIZE);
        assertThat(memory.save().get(Slots.PERSONALITY)).isEqualTo(3L);
    }

    @Test
    void aSaveOfFortyTwoSlotsRestoresWithTheNewOneZero() {
        List<Long> old = new ArrayList<>();
        for (int k = 0; k < 42; k++) {
            old.add(100L + k);
        }
        AiMemory memory = new AiMemory();
        memory.restore(old);
        assertThat(memory.get(Slots.LAST_SORTIE)).isEqualTo(140L);
        assertThat(memory.get(Slots.BELL_CENTRE)).as("kept").isEqualTo(141L);
        assertThat(memory.get(Slots.PERSONALITY)).as("padded: none drawn yet").isZero();
    }
}
