package dev.strategos.mod.server.area;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The pregeneration cursor that autosave persists moves only over pages whose region write has completed. */
class PregenerationCursorTest {
    @Test
    void aStagedButUnwrittenPageDoesNotMoveTheSavedCursor() {
        boolean[] completed = {true, true, true, true, false, false};

        assertThat(Pregeneration.durableCursor(0, completed, List.of(1, 2)))
                .as("chunk 1 is staged in memory only: the cursor stops before it")
                .isEqualTo(1);
        assertThat(Pregeneration.durableCursor(1, completed, List.of(1, 2)))
                .as("a cursor already persisted never moves back or forward over an unwritten page")
                .isEqualTo(1);
    }

    @Test
    void theCursorAdvancesOnceTheWritesComplete() {
        boolean[] completed = {true, true, true, true, false, false};

        assertThat(Pregeneration.durableCursor(1, completed, List.of(2))).isEqualTo(2);
        assertThat(Pregeneration.durableCursor(2, completed, List.of()))
                .as("up to the first chunk not captured yet")
                .isEqualTo(4);
    }
}
