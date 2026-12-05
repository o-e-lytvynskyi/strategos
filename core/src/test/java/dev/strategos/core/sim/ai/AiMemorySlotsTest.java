package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** M11 T12: the memory grew by the rung centre's slot; a save from before it pads with zero. */
class AiMemorySlotsTest {
    @Test
    void theBellCentreIsTheLastSlotAndTheMemoryHoldsIt() {
        assertThat(Slots.BELL_CENTRE).isEqualTo(AiMemory.SIZE - 1).isEqualTo(41);
        AiMemory memory = new AiMemory();
        memory.set(Slots.BELL_CENTRE, 7);
        assertThat(memory.save()).hasSize(AiMemory.SIZE);
        assertThat(memory.save().get(Slots.BELL_CENTRE)).isEqualTo(7L);
    }

    @Test
    void aSaveOfFortyOneSlotsRestoresWithTheNewOneZero() {
        List<Long> old = new ArrayList<>();
        for (int k = 0; k < 41; k++) {
            old.add(100L + k);
        }
        AiMemory memory = new AiMemory();
        memory.restore(old);
        assertThat(memory.get(Slots.LAST_SORTIE)).isEqualTo(140L);
        assertThat(memory.get(Slots.BELL_CENTRE))
                .as("padded: no bell centre known")
                .isZero();
    }
}
